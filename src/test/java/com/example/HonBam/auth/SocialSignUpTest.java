package com.example.HonBam.auth;

import com.example.HonBam.auth.service.CustomOAuth2UserService;
import com.example.HonBam.auth.service.SocialUserService;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/** 카카오 사용자 정보 API를 흉내 낸 로컬 서버로 소셜 가입을 실행한다. test 프로필에서는 소셜 로그인 빈이 없어 켜지 않는다. */
class SocialSignUpTest extends TestContainerConfig {

    @Autowired
    CustomOAuth2UserService oAuth2UserService;
    @Autowired
    SocialUserService socialUserService;
    @SpyBean
    UserRepository userRepository;
    @SpyBean
    UserProfileMediaRepository userProfileMediaRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private HttpServer kakao;

    @BeforeEach
    void startServer() throws Exception {
        kakao = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        // 액세스 토큰 자리에 "이메일|이미지 URL"을 넣어 사용자를 구분한다
        kakao.createContext("/me", exchange -> {
            String[] token = exchange.getRequestHeaders().getFirst("Authorization")
                    .substring("Bearer ".length()).split("\\|", -1);
            String image = token[1].isEmpty() ? "null" : "\"" + token[1] + "\"";
            byte[] body = ("{\"id\":1,\"kakao_account\":{\"email\":\"" + token[0]
                    + "\",\"profile\":{\"nickname\":\"소셜\",\"profile_image_url\":" + image + "}}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        kakao.start();
    }

    @AfterEach
    void stopServer() {
        kakao.stop(0);
    }

    @Test
    @DisplayName("프로필 이미지가 있는 소셜 계정으로 가입한다")
    void signsUpWithProfileImage() {
        String email = newEmail();
        String imageUrl = newImageUrl();

        login(email, imageUrl);

        assertProfileImage(email, imageUrl);
    }

    @Test
    @DisplayName("이미지 없는 소셜 계정으로 동시에 처음 로그인하면 둘 다 같은 회원으로 로그인된다")
    void concurrentFirstLoginWithoutImage() throws Exception {
        String email = newEmail();
        waitForEachOtherAfterFindByEmail();

        List<CustomOAuth2User> users = loginConcurrently(email, "", email, "");

        assertThat(users.get(0).getUser().getId()).isEqualTo(users.get(1).getUser().getId());
    }

    @Test
    @DisplayName("이미지 있는 소셜 계정으로 동시에 처음 로그인하면 둘 다 로그인되고 이미지도 연결된다")
    void concurrentFirstLoginWithImage() throws Exception {
        String email = newEmail();
        String imageUrl = newImageUrl();
        waitForEachOtherAfterFindByEmail();
        waitForEachOtherAfterFindByUser();

        List<CustomOAuth2User> users = loginConcurrently(email, imageUrl, email, imageUrl);

        assertThat(users.get(0).getUser().getId()).isEqualTo(users.get(1).getUser().getId());
        assertProfileImage(email, imageUrl);
    }

    @Test
    @DisplayName("같은 기본 이미지를 쓰는 두 사람이 동시에 가입해도 둘 다 이미지가 연결된다")
    void concurrentSignUpSharingImage() throws Exception {
        String first = newEmail();
        String second = newEmail();
        String imageUrl = newImageUrl();
        waitForEachOtherAfterFindByUser();

        loginConcurrently(first, imageUrl, second, imageUrl);

        assertProfileImage(first, imageUrl);
        assertProfileImage(second, imageUrl);
    }

    @Test
    @DisplayName("이메일 중복이 아닌 저장 오류는 숨기지 않는다")
    void doesNotHideOtherViolation() {
        String email = newEmail();
        assertThatThrownBy(() -> socialUserService.findOrCreate(email,
                () -> User.builder().email(email).password("test").build())) // 필수 값인 userName이 없다
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private CustomOAuth2User login(String email, String imageUrl) {
        ClientRegistration registration = ClientRegistration.withRegistrationId("kakao")
                .clientId("test")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://localhost/callback")
                .authorizationUri("http://localhost/authorize")
                .tokenUri("http://localhost/token")
                .userInfoUri("http://localhost:" + kakao.getAddress().getPort() + "/me")
                .userNameAttributeName("id")
                .build();
        OAuth2AccessToken token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER,
                email + "|" + imageUrl, Instant.now(), Instant.now().plusSeconds(60));
        return (CustomOAuth2User) oAuth2UserService.loadUser(new OAuth2UserRequest(registration, token));
    }

    private List<CustomOAuth2User> loginConcurrently(String email1, String image1, String email2, String image2)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<CustomOAuth2User>> logins = List.of(
                    executor.submit(() -> login(email1, image1)),
                    executor.submit(() -> login(email2, image2)));
            List<CustomOAuth2User> users = new ArrayList<>();
            for (Future<CustomOAuth2User> login : logins) {
                users.add(login.get(30, TimeUnit.SECONDS));
            }
            return users;
        } finally {
            executor.shutdownNow();
        }
    }

    /** 두 요청이 모두 "가입된 회원 없음"을 확인한 뒤에 저장하게 한다. */
    private void waitForEachOtherAfterFindByEmail() {
        doAnswer(waitForFirstTwoCalls(userRepository)).when(userRepository).findByEmail(anyString());
    }

    /** 두 요청이 모두 "연결된 이미지 없음"을 확인한 뒤에 저장하게 한다. */
    private void waitForEachOtherAfterFindByUser() {
        doAnswer(waitForFirstTwoCalls(userProfileMediaRepository))
                .when(userProfileMediaRepository).findByUser(any(User.class));
    }

    private static Answer<Object> waitForFirstTwoCalls(Object repository) {
        Answer<?> real = Mockito.mockingDetails(repository).getMockCreationSettings().getDefaultAnswer();
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger calls = new AtomicInteger();
        return invocation -> {
            Object result = real.answer(invocation);
            if (calls.incrementAndGet() <= 2) {
                barrier.await(10, TimeUnit.SECONDS);
            }
            return result;
        };
    }

    private void assertProfileImage(String email, String imageUrl) {
        User user = userRepository.findByEmail(email).orElseThrow();
        List<String> fileKeys = jdbcTemplate.queryForList(
                "select m.file_key from user_profile_media p join media m on m.id = p.media_id where p.user_id = ?",
                String.class, user.getId());
        assertThat(fileKeys).containsExactly(imageUrl);
    }

    private static String newEmail() {
        return UUID.randomUUID() + "@test.com";
    }

    private static String newImageUrl() {
        return "http://k.kakaocdn.net/" + UUID.randomUUID() + ".jpg";
    }
}
