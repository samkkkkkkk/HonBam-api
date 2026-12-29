package com.example.HonBam.config;

import com.example.HonBam.common.TestContainerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.test.context.TestPropertySource;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 배포한 도메인에서 API와 채팅, 소셜 로그인을 쓸 수 있는지 확인한다.
 *
 * <p>nginx가 보내는 Host 헤더를 그대로 재현하려고 HTTP 클라이언트 대신 소켓을 사용한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "app.allowed-origins=https://honbam.example.com,https://www.honbam.example.com",
        "server.forward-headers-strategy=native"
})
class DeploymentAddressTest extends TestContainerConfig {

    private static final String PREFLIGHT = "Access-Control-Request-Method: POST";

    @LocalServerPort
    int port;

    @Test
    @DisplayName("설정한 주소에서만 API를 호출할 수 있다")
    void allowsApiOnlyFromConfiguredOrigins() throws IOException {
        for (String origin : new String[]{"https://honbam.example.com", "https://www.honbam.example.com"}) {
            assertThat(request("OPTIONS /api/auth/login", "Origin: " + origin, PREFLIGHT))
                    .startsWith("HTTP/1.1 200").contains("Access-Control-Allow-Origin: " + origin);
        }
        assertThat(request("OPTIONS /api/auth/login", "Origin: http://localhost:3000", PREFLIGHT))
                .startsWith("HTTP/1.1 403");
    }

    @Test
    @DisplayName("설정한 주소에서만 채팅에 연결할 수 있다")
    void allowsChatOnlyFromConfiguredOrigins() throws IOException {
        assertThat(request("GET /ws-chat/info", "Origin: https://honbam.example.com")).startsWith("HTTP/1.1 200");
        assertThat(request("GET /ws-chat/info", "Origin: http://localhost:3000")).startsWith("HTTP/1.1 403");
    }

    @Test
    @DisplayName("nginx를 거친 소셜 로그인은 https 콜백 주소를 사용한다")
    void usesHttpsCallbackBehindProxy() throws IOException {
        assertThat(request("GET /oauth2/authorization/kakao", "X-Forwarded-Proto: https"))
                .startsWith("HTTP/1.1 302")
                .contains("redirect_uri=https://honbam.example.com/login/oauth2/code/kakao");
    }

    private String request(String methodAndPath, String... headers) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.getOutputStream().write((methodAndPath + " HTTP/1.1\r\nHost: honbam.example.com\r\n"
                    + "Connection: close\r\n" + String.join("\r\n", headers) + "\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
