package com.example.HonBam.upload;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.upload.dto.UploadCompleteRequest;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 업로드 완료 · 회원가입 요청이 S3 응답(HeadObject)을 기다리는 동안 DB 커넥션을 점유하지 않는지 확인한다.
 *
 * <p>S3 응답을 래치로 멈춰 두므로 지연 시간이나 스레드 타이밍과 상관없이 같은 상황이 재현된다.
 * 서비스 메서드가 아니라 컨트롤러를 호출하는 이유는 OSIV(spring.jpa.open-in-view) 설정의 영향까지 포함하기 위해서다.
 * OSIV가 켜져 있으면 트랜잭션을 분리해도 요청이 끝날 때까지 커넥션이 반환되지 않는다.
 *
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*UploadCompleteConnectionTest'}
 */
@ActiveProfiles("test")
@TestPropertySource(properties = {
        // application.yml에 설정이 없는 운영 환경과 같은 값 (HikariCP 기본값)
        "spring.datasource.hikari.maximum-pool-size=" + UploadCompleteConnectionTest.POOL_SIZE,
        // 기본값은 30초. 커넥션을 얻지 못하는 상황을 빨리 확인하려고 줄인다
        "spring.datasource.hikari.connection-timeout=" + UploadCompleteConnectionTest.CONNECTION_TIMEOUT_MS
})
class UploadCompleteConnectionTest extends TestContainerConfig {

    static final int POOL_SIZE = 10;
    static final int CONNECTION_TIMEOUT_MS = 2000;

    @MockBean
    S3Client s3Client;
    @Autowired
    MediaRepository mediaRepository;
    @Autowired
    UserRepository userRepository;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    DataSource dataSource;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    WebApplicationContext context;

    private final CountDownLatch s3Response = new CountDownLatch(1);
    private ExecutorService executor;
    private MockMvc mockMvc;
    private String userId;

    @BeforeEach
    void setUp() {
        executor = Executors.newFixedThreadPool(POOL_SIZE);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        userId = fixture.createUsers(1).get(0).getId();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        s3Response.countDown();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("S3 응답을 기다리는 업로드 완료 요청은 DB 커넥션을 점유하지 않는다")
    void doesNotHoldConnectionWhileWaitingForS3() throws Exception {
        List<String> fileKeys = newFileKeys(1);
        List<Future<MockHttpServletResponse>> uploads = startUploadsWaitingForS3(fileKeys);

        int held = awaitActiveConnections(0);
        System.out.printf("[S3 대기 중] 완료 요청 1건, 점유 커넥션 %d개%n", held);

        assertThat(held).as("S3 응답 대기 중 점유된 커넥션 수").isZero();
        assertUploadsSucceedAfterS3Responds(uploads, fileKeys);
    }

    @Test
    @DisplayName("프로필 이미지가 있는 회원가입은 S3 응답을 기다리는 동안 DB 커넥션을 점유하지 않는다")
    void signUpDoesNotHoldConnectionWhileWaitingForS3() throws Exception {
        String fileKey = newFileKeys(1).get(0);
        String email = UUID.randomUUID() + "@test.com";
        CountDownLatch waitingForS3 = holdS3Responses(1);
        String body = objectMapper.writeValueAsString(Map.of("email", email, "password", "password1!",
                "userName", "테스트", "nickname", "테스트", "profileImageKey", fileKey));
        Future<MockHttpServletResponse> signUp = executor.submit(() -> perform(post("/api/users")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)));
        assertThat(waitingForS3.await(10, TimeUnit.SECONDS)).as("회원가입 요청이 S3 호출에 도달").isTrue();

        assertThat(awaitActiveConnections(0)).as("S3 응답 대기 중 점유된 커넥션 수").isZero();

        s3Response.countDown();
        assertThat(signUp.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        assertThat(userRepository.existsByEmail(email)).isTrue();
        assertThat(mediaRepository.existsByFileKey(fileKey)).isTrue();
    }

    @Test
    @DisplayName("완료 요청이 커넥션 풀 크기만큼 S3를 기다려도 피드 조회는 성공한다")
    void feedIsAvailableWhileUploadsWaitForS3() throws Exception {
        List<String> fileKeys = newFileKeys(POOL_SIZE);
        // 비교 기준: 업로드가 없을 때는 피드가 정상 조회된다
        assertThat(getFeed()).isEqualTo("200");

        List<Future<MockHttpServletResponse>> uploads = startUploadsWaitingForS3(fileKeys);
        int held = awaitActiveConnections(0);

        long begin = System.nanoTime();
        String feedResult = getFeed();
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        System.out.printf("[S3 대기 중] 완료 요청 %d건, 점유 커넥션 %d/%d개, 피드 조회 %dms, 결과 %s%n",
                POOL_SIZE, held, POOL_SIZE, elapsedMs, feedResult);

        assertThat(feedResult).as("S3 대기 중 피드 조회 결과").isEqualTo("200");
        assertUploadsSucceedAfterS3Responds(uploads, fileKeys);
    }

    /** S3가 s3Response를 풀 때까지 응답하지 않게 하고, S3 호출이 count번 도달하면 풀리는 래치를 반환한다. */
    private CountDownLatch holdS3Responses(int count) {
        CountDownLatch waitingForS3 = new CountDownLatch(count);
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenAnswer(invocation -> {
            waitingForS3.countDown();
            if (!s3Response.await(60, TimeUnit.SECONDS)) {
                throw new IllegalStateException("테스트가 S3 응답을 풀어 주지 않음");
            }
            return HeadObjectResponse.builder().contentType("image/png").contentLength(1024L).build();
        });
        return waitingForS3;
    }

    /** 완료 요청을 파일마다 하나씩 보내고, 모든 요청이 S3 응답을 기다리는 상태가 되면 반환한다. */
    private List<Future<MockHttpServletResponse>> startUploadsWaitingForS3(List<String> fileKeys) throws Exception {
        CountDownLatch waitingForS3 = holdS3Responses(fileKeys.size());
        List<Future<MockHttpServletResponse>> uploads = new ArrayList<>();
        for (String fileKey : fileKeys) {
            String body = objectMapper.writeValueAsString(List.of(
                    new UploadCompleteRequest(fileKey, MediaPurpose.POST)));
            uploads.add(executor.submit(() -> perform(post("/api/upload/complete")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))));
        }
        assertThat(waitingForS3.await(10, TimeUnit.SECONDS)).as("모든 완료 요청이 S3 호출에 도달").isTrue();
        return uploads;
    }

    private void assertUploadsSucceedAfterS3Responds(List<Future<MockHttpServletResponse>> uploads,
                                                     List<String> fileKeys) throws Exception {
        s3Response.countDown();
        for (Future<MockHttpServletResponse> upload : uploads) {
            assertThat(upload.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(200);
        }
        assertThat(fileKeys).allMatch(mediaRepository::existsByFileKey);
    }

    /** HTTP 상태 코드를 반환한다. 처리되지 않은 예외는 원인 예외의 이름으로 반환한다. */
    private String getFeed() {
        try {
            return String.valueOf(perform(get("/api/sns/feed")).getStatus());
        } catch (Exception e) {
            Throwable root = e;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            return root.getClass().getSimpleName() + ": " + root.getMessage();
        }
    }

    /** MockMvc는 호출한 스레드에서 컨트롤러를 실행하므로, 같은 스레드에 로그인 사용자를 넣어 둔다. */
    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        TokenUserInfo principal = new TokenUserInfo(userId, Role.COMMON);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        try {
            return mockMvc.perform(request).andReturn().getResponse();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * 사용 중인 커넥션이 expected개가 될 때까지 최대 1초 기다리고 마지막 값을 반환한다.
     * 스케줄러가 잠깐 쓴 커넥션을 업로드가 점유한 것으로 오인하지 않기 위해서다.
     */
    private int awaitActiveConnections(int expected) throws Exception {
        HikariPoolMXBean pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        int active = pool.getActiveConnections();
        while (active != expected && System.nanoTime() < deadline) {
            Thread.sleep(20);
            active = pool.getActiveConnections();
        }
        return active;
    }

    private static List<String> newFileKeys(int count) {
        List<String> fileKeys = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            fileKeys.add("post/test/" + UUID.randomUUID() + ".png");
        }
        return fileKeys;
    }
}
