package com.example.HonBam.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;

import javax.validation.ConstraintViolationException;
import javax.validation.Validation;
import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 처리하지 못한 오류가 로그에 남고, 500 응답에 내부 정보가 나가지 않는지 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                    new MappingJackson2HttpMessageConverter())
            .build();

    @Test
    @DisplayName("힙이 부족하면 원인을 로그에 남기고 응답에서는 숨긴다")
    void logsAndHidesError(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/out-of-memory");

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("서버 오류가 발생했습니다. 잠시 후 다시 시도해주세요.");
        assertThat(output).contains("ERROR", "GET /out-of-memory", "java.lang.OutOfMemoryError: Java heap space");
    }

    @Test
    @DisplayName("체크 예외도 원인을 로그에 남기고 응답에서는 숨긴다")
    void logsAndHidesCheckedException(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/checked");

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("/internal/path");
        assertThat(output).contains("GET /checked", "java.io.IOException: /internal/path");
    }

    @Test
    @DisplayName("400 응답은 사용자에게 보여줄 메시지를 유지하고 로그에도 남긴다")
    void keepsMessageOfBadRequest(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/bad-request");

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("파일 크기는 최대 10MB까지 허용됩니다.");
        assertThat(output).contains("WARN", "GET /bad-request", "파일 크기는 최대 10MB까지 허용됩니다.");
    }

    @Test
    @DisplayName("NullPointerException 같은 서버 오류는 500으로 응답하고 메시지를 숨긴다")
    void hidesUnexpectedRuntimeException(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/null-pointer");

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("secretColumn");
        assertThat(output).contains("ERROR", "GET /null-pointer", "secretColumn");
    }

    @Test
    @DisplayName("입력값 검증에 실패하면 400으로 항목 이름만 알리고, 입력한 값은 응답과 로그에 남기지 않는다")
    void respondsBadRequestForInvalidInput(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"typed-value\",\"password\":\"\"}")).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("입력값을 확인해주세요: email, password");
        assertThat(output).contains("WARN", "/validated").doesNotContain("typed-value", "ERROR");
    }

    @Test
    @DisplayName("스프링이 거부한 요청은 4xx로 응답한다")
    void respondsClientErrorForRejectedRequest() throws Exception {
        MockHttpServletResponse wrongMethod = mockMvc.perform(delete("/validated")).andReturn().getResponse();
        assertThat(wrongMethod.getStatus()).isEqualTo(405);
        assertThat(wrongMethod.getHeader("Allow")).isEqualTo("POST");

        assertThat(mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(mockMvc.perform(post("/validated").contentType(MediaType.APPLICATION_XML).content("<a/>"))
                .andReturn().getResponse().getStatus()).isEqualTo(415);
        assertThat(request("/number?value=abc").getStatus()).isEqualTo(400);
        assertThat(request("/number").getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("외부 API가 오류를 응답하면 502로 응답하고 원인은 로그에만 남긴다")
    void respondsBadGatewayForExternalApiError(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/external-api");

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).doesNotContain("REJECT_CARD");
        assertThat(output).contains("GET /external-api", "REJECT_CARD");
    }

    private MockHttpServletResponse request(String path) throws Exception {
        return mockMvc.perform(get(path)).andReturn().getResponse();
    }

    @Test
    @DisplayName("엔티티를 저장하다 생긴 검증 실패는 요청 오류가 아니므로 500을 응답한다")
    void hidesEntityViolation(CapturedOutput output) throws Exception {
        MockHttpServletResponse response = request("/entity-violation");

        assertThat(response.getStatus()).isEqualTo(500);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .isEqualTo("서버 오류가 발생했습니다. 잠시 후 다시 시도해주세요.");
        assertThat(output).contains("ERROR", "GET /entity-violation");
    }

    static class LoginForm {
        @Email
        public String email;
        @NotBlank
        public String password;
    }

    @RestController
    static class FailingController {
        @GetMapping("/out-of-memory")
        String outOfMemory() {
            throw new OutOfMemoryError("Java heap space");
        }

        @GetMapping("/checked")
        String checked() throws IOException {
            throw new IOException("/internal/path");
        }

        @GetMapping("/bad-request")
        String badRequest() {
            throw new BadRequestException("파일 크기는 최대 10MB까지 허용됩니다.");
        }

        @GetMapping("/null-pointer")
        String nullPointer() {
            throw new NullPointerException("secretColumn is null");
        }

        @PostMapping("/validated")
        String validated(@Validated @RequestBody LoginForm form) {
            return "ok";
        }

        @GetMapping("/number")
        String number(@RequestParam int value) {
            return "ok";
        }

        @GetMapping("/entity-violation")
        String entityViolation() {
            throw new ConstraintViolationException(
                    Validation.buildDefaultValidatorFactory().getValidator().validate(new LoginForm()));
        }

        @GetMapping("/external-api")
        String externalApi() {
            throw HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden", new HttpHeaders(),
                    "{\"code\":\"REJECT_CARD\"}".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        }
    }
}
