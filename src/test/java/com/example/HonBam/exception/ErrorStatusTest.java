package com.example.HonBam.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.entity.Comment;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.userapi.dto.request.UserRequestSignUpDTO;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import com.example.HonBam.userapi.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import javax.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 실제 API가 요청 오류와 서버 오류를 구분해 응답하는지 확인한다.
 * 운영과 같은 보안 설정(WebSecurityConfig)을 쓰려고 test 프로필을 켜지 않는다.
 */
@ExtendWith(OutputCaptureExtension.class)
class ErrorStatusTest extends TestContainerConfig {

    @MockBean
    S3Client s3Client;
    @Autowired
    WebApplicationContext context;
    @Autowired
    @Qualifier("springSecurityFilterChain")
    Filter securityFilter;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    UserRepository userRepository;
    @Autowired
    PostRepository postRepository;
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    TokenProvider tokenProvider;
    @Autowired
    UserService userService;

    private MockMvc mockMvc;
    private User user;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilter).build();
        user = fixture.createUsers(1).get(0);
    }

    @Test
    @DisplayName("로그인이 필요한 피드 조회는 비로그인이면 401, 공개 조회는 200을 응답한다")
    void requiresLoginForPersonalFeed() throws Exception {
        for (String path : new String[]{"", "/my", "/1", "/user/someone"}) {
            assertThat(send(get("/api/sns/feed" + path)).getStatus()).as(path).isEqualTo(401);
        }
        assertThat(send(get("/api/sns/feed/explore")).getStatus()).isEqualTo(200);
        assertThat(send(get("/api/sns/feed/today-shots")).getStatus()).isEqualTo(200);
        assertThat(send(login(get("/api/sns/feed"))).getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("결제하지 않은 회원은 요청만으로 프리미엄이 될 수 없다")
    void cannotPromoteWithoutPayment() throws Exception {
        assertThat(send(login(put("/api/users/paypromote"))).getStatus()).isNotEqualTo(200);

        assertThat(userRepository.findById(user.getId()).orElseThrow().getRole()).isEqualTo(Role.COMMON);
    }

    @Test
    @DisplayName("이미 가입한 이메일이면 400과 안내 문구를 응답한다")
    void respondsBadRequestForDuplicateEmail() throws Exception {
        assertResponse(send(signUp(user.getEmail(), null)), 400, "중복된 이메일 입니다.");
    }

    @Test
    @DisplayName("가입 입력값이 잘못되면 400과 항목 이름만 응답하고, 비밀번호는 로그와 응답에 남기지 않는다")
    void hidesPasswordWhenSignUpIsInvalid(CapturedOutput output) throws Exception {
        String shortPassword = "Pw-7x!";
        MockHttpServletResponse response = withInfoLog(() -> send(json(post("/api/users"),
                "{\"email\":\"" + UUID.randomUUID() + "@test.com\",\"password\":\"" + shortPassword
                        + "\",\"userName\":\"테스트\"}")));

        assertResponse(response, 400, "입력값을 확인해주세요: password");
        assertThat(output.getAll()).doesNotContain(shortPassword);
    }

    @Test
    @DisplayName("가입에 성공해도 비밀번호 원문과 해시를 로그에 남기지 않는다")
    void hidesPasswordWhenSignUpSucceeds(CapturedOutput output) throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        MockHttpServletResponse response = withInfoLog(() -> send(signUp(email, null)));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(output.getAll())
                .contains("회원 가입 정상 수행됨")
                .doesNotContain("password1!")
                .doesNotContain(userRepository.findByEmail(email).orElseThrow().getPassword());
    }

    @Test
    @DisplayName("이미 쓰는 닉네임은 중복으로 알려주고, 가입하면 400을 응답한다")
    void rejectsDuplicateNickname() throws Exception {
        String nickname = "닉네임#" + UUID.randomUUID();
        String email = UUID.randomUUID() + "@test.com";
        assertResponse(send(checkDuplicate("nickname", nickname)), 200, "false");
        assertThat(send(signUp(email, nickname, null)).getStatus()).isEqualTo(200);

        assertResponse(send(checkDuplicate("nickname", nickname)), 200, "true");
        assertResponse(send(checkDuplicate("email", email)), 200, "true");
        assertResponse(send(signUp(UUID.randomUUID() + "@test.com", nickname, null)), 400, "중복된 닉네임입니다.");
    }

    @Test
    @DisplayName("닉네임 없이도 여러 명이 가입할 수 있다")
    void allowsSignUpWithoutNickname() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertThat(send(signUp(UUID.randomUUID() + "@test.com", "", null)).getStatus()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("지원하지 않는 중복 검사 항목은 사용 가능으로 응답하지 않고 400을 응답한다")
    void rejectsUnknownDuplicateCheckTarget() throws Exception {
        assertResponse(send(checkDuplicate("phone", "010")), 400, "지원하지 않는 중복 검사 항목입니다.");
    }

    @Test
    @DisplayName("같은 이메일로 동시에 가입하면 한 건만 성공하고 나머지는 400을 응답한다")
    void respondsBadRequestForConcurrentDuplicateEmail() throws Exception {
        // 두 요청이 모두 중복 검사를 통과한 뒤에 저장하도록, 그 사이에 있는 S3 확인에서 서로 기다리게 한다.
        CyclicBarrier bothChecked = new CyclicBarrier(2);
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenAnswer(call -> {
            bothChecked.await(10, TimeUnit.SECONDS);
            return HeadObjectResponse.builder().contentType("image/png").contentLength(10L).build();
        });
        String email = UUID.randomUUID() + "@test.com";

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<MockHttpServletResponse>> requests = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                requests.add(executor.submit(() -> send(signUp(email, "profile/" + UUID.randomUUID() + ".png"))));
            }
            List<MockHttpServletResponse> responses = new ArrayList<>();
            for (Future<MockHttpServletResponse> request : requests) {
                responses.add(request.get(30, TimeUnit.SECONDS));
            }

            assertThat(responses).extracting(MockHttpServletResponse::getStatus).containsExactlyInAnyOrder(200, 400);
            for (MockHttpServletResponse response : responses) {
                if (response.getStatus() == 400) {
                    assertResponse(response, 400, "중복된 이메일 입니다.");
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("이메일 중복이 아닌 제약 위반은 이메일 중복으로 안내하지 않는다")
    void doesNotReportOtherViolationAsDuplicateEmail() throws Exception {
        // 요청으로 보내면 입력값 검사에서 막히므로 서비스를 직접 호출해 DB 제약 위반을 만든다
        UserRequestSignUpDTO dto = UserRequestSignUpDTO.builder()
                .email(UUID.randomUUID() + "@test.com").password("password1!").userName("테스트")
                .address("가".repeat(300)) // address 컬럼은 255자
                .build();

        assertThatThrownBy(() -> userService.create(dto)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("다른 사람의 게시글·댓글을 수정하거나 삭제하면 403을 응답한다")
    void respondsForbiddenForOthersPostAndComment() throws Exception {
        User other = fixture.createUsers(1).get(0);
        Post post = postRepository.save(Post.builder().authorId(other.getId()).content("글").build());
        Comment comment = commentRepository.save(
                Comment.builder().postId(post.getId()).authorId(other.getId()).content("댓글").build());
        String postPath = "/api/sns/feed/" + post.getId();
        String commentPath = "/api/sns/posts/" + post.getId() + "/comments/" + comment.getId();

        for (MockHttpServletRequestBuilder request : List.of(
                json(put(postPath), "{\"content\":\"수정\"}"),
                delete(postPath),
                json(put(commentPath), "{\"content\":\"수정\"}"),
                delete(commentPath))) {
            MockHttpServletResponse response = send(login(request));
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                    .contains("\"errorCode\":\"NOT_OWNER\"", "본인");
        }
        assertThat(postRepository.existsById(post.getId())).isTrue();
        assertThat(commentRepository.existsById(comment.getId())).isTrue();
    }

    @Test
    @DisplayName("프로필 파일이 없으면 400, S3 장애면 500을 응답한다")
    void separatesMissingProfileFromS3Failure() throws Exception {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());
        assertResponse(send(signUp(UUID.randomUUID() + "@test.com", "profile/none.png")), 400, "프로필 설정 중 오류 발생");

        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(SdkClientException.create("s3.internal timeout"));
        assertResponse(send(signUp(UUID.randomUUID() + "@test.com", "profile/none.png")), 500,
                "서버 오류가 발생했습니다. 잠시 후 다시 시도해주세요.");
    }

    @Test
    @DisplayName("올리지 않은 파일을 완료 처리하면 400을 응답한다")
    void respondsBadRequestForMissingUpload() throws Exception {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder().build());

        assertResponse(send(login(json(post("/api/upload/complete"),
                "[{\"fileKey\":\"post/none.png\",\"purpose\":\"POST\"}]"))), 400, "업로드된 파일을 찾을 수 없습니다.");
    }

    @Test
    @DisplayName("없는 주문을 승인하면 400을 응답한다")
    void respondsBadRequestForUnknownOrder() throws Exception {
        assertResponse(send(login(json(post("/api/tosspay/confirm"),
                "{\"orderId\":\"none\",\"amount\":9900,\"paymentKey\":\"key\"}"))), 400, "존재하지 않는 주문 번호입니다.");
    }

    /** 테스트 설정은 WARN부터 남기므로, 운영처럼 INFO 로그까지 남긴 상태로 실행한다. */
    private static <T> T withInfoLog(Callable<T> action) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("com.example.HonBam");
        Level original = logger.getLevel();
        logger.setLevel(Level.INFO);
        try {
            return action.call();
        } finally {
            logger.setLevel(original);
        }
    }

    private MockHttpServletRequestBuilder signUp(String email, String profileImageKey) {
        return signUp(email, UUID.randomUUID().toString(), profileImageKey);
    }

    private MockHttpServletRequestBuilder signUp(String email, String nickname, String profileImageKey) {
        String profile = profileImageKey == null ? "" : ",\"profileImageKey\":\"" + profileImageKey + "\"";
        return json(post("/api/users"), "{\"email\":\"" + email
                + "\",\"password\":\"password1!\",\"userName\":\"테스트\",\"nickname\":\"" + nickname + "\"" + profile + "}");
    }

    private MockHttpServletRequestBuilder checkDuplicate(String target, String value) {
        return get("/api/users/check").param("target", target).param("value", value);
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder login(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.createAccessToken(user));
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private static void assertResponse(MockHttpServletResponse response, int status, String body) throws Exception {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(body);
    }
}
