package com.example.HonBam.auth;

import com.example.HonBam.common.TestContainerConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.CookieManager;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 카카오에서 동의를 거부하거나 취소하면 이유와 함께 실패 화면으로 이동하는지 확인한다.
 *
 * <p>가짜 카카오 서버를 두고 로그인 시작부터 콜백까지 실제 HTTP로 실행한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SocialLoginFailureTest extends TestContainerConfig {

    private static final String FAILURE_PAGE = "http://localhost:3000/oauth2/failure";
    private static final String PROFILE = "\"profile\":{\"nickname\":\"소셜\"}";

    private static final HttpServer KAKAO = startKakao();
    private static volatile String kakaoAccount;

    @LocalServerPort
    int port;

    private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

    @DynamicPropertySource
    static void kakaoProperties(DynamicPropertyRegistry registry) {
        String kakao = "http://localhost:" + KAKAO.getAddress().getPort();
        registry.add("spring.security.oauth2.client.provider.kakao.token-uri", () -> kakao + "/token");
        registry.add("spring.security.oauth2.client.provider.kakao.user-info-uri", () -> kakao + "/me");
    }

    @AfterAll
    static void stopKakao() {
        KAKAO.stop(0);
    }

    @Test
    @DisplayName("이메일 제공에 동의하지 않으면 이메일이 필요하다고 알린다")
    void withoutEmail() throws Exception {
        kakaoAccount = "{" + PROFILE + "}";

        assertThat(login("code=ok")).isEqualTo(FAILURE_PAGE + "?error=email_required");
    }

    @Test
    @DisplayName("이메일과 프로필 모두 동의하지 않아도 이메일이 필요하다고 알린다")
    void withoutEmailAndProfile() throws Exception {
        kakaoAccount = "{}";

        assertThat(login("code=ok")).isEqualTo(FAILURE_PAGE + "?error=email_required");
    }

    @Test
    @DisplayName("이메일만 동의하면 기본 이름으로 가입해 로그인한다")
    void withoutProfile() throws Exception {
        kakaoAccount = "{\"email\":\"" + UUID.randomUUID() + "@test.com\"}";

        assertThat(login("code=ok")).startsWith("http://localhost:3000/oauth2/success");
    }

    @Test
    @DisplayName("이메일 동의를 다시 요청할 때만 카카오에 이메일 항목을 지정한다")
    void requestsEmailConsentAgain() throws Exception {
        assertThat(location(get("/oauth2/authorization/kakao?consent=email"))).contains("scope=account_email");
        assertThat(location(get("/oauth2/authorization/kakao"))).startsWith("http").doesNotContain("scope");
    }

    @Test
    @DisplayName("카카오 화면에서 취소하면 취소했다고 알린다")
    void cancelled() throws Exception {
        assertThat(login("error=access_denied&error_description=%EC%B7%A8%EC%86%8C"))
                .isEqualTo(FAILURE_PAGE + "?error=access_denied");
    }

    @Test
    @DisplayName("오류 코드에 한글이 있어도 실패 화면으로 이동한다")
    void koreanErrorCode() throws Exception {
        assertThat(login("error=%EC%98%A4%EB%A5%98")).isEqualTo(FAILURE_PAGE + "?error=%EC%98%A4%EB%A5%98");
    }

    /** 로그인을 시작하고, 카카오에서 돌아온 것처럼 콜백을 호출해 이동할 주소를 반환한다. */
    private String login(String callbackParams) throws Exception {
        String authorizeUrl = location(get("/oauth2/authorization/kakao"));
        String state = UriComponentsBuilder.fromUriString(authorizeUrl).build().getQueryParams().getFirst("state");
        return location(get("/login/oauth2/code/kakao?" + callbackParams + "&state=" + state));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return browser.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String location(HttpResponse<String> response) {
        return response.headers().firstValue("Location")
                .orElse("이동할 주소 없음 (" + response.statusCode() + ")");
    }

    private static HttpServer startKakao() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/token", exchange ->
                    json(exchange, "{\"access_token\":\"token\",\"token_type\":\"bearer\",\"expires_in\":3600}"));
            server.createContext("/me", exchange ->
                    json(exchange, "{\"id\":1,\"kakao_account\":" + kakaoAccount + "}"));
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void json(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
