package com.example.HonBam.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** 처리하지 못한 오류가 로그에 남고, 500 응답에 내부 정보가 나가지 않는지 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8))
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
        assertThat(output).contains("WARN", "GET /bad-request", "IllegalArgumentException");
    }

    private MockHttpServletResponse request(String path) throws Exception {
        return mockMvc.perform(get(path)).andReturn().getResponse();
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
            throw new IllegalArgumentException("파일 크기는 최대 10MB까지 허용됩니다.");
        }
    }
}
