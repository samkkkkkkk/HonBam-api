package com.example.HonBam.payments;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.config.TossPaymentsConfig;
import com.example.HonBam.exception.GlobalExceptionHandler;
import com.example.HonBam.exception.PaymentAccessException;
import com.example.HonBam.paymentsapi.api.WidgetController;
import com.example.HonBam.paymentsapi.dto.request.PaymentConfirmReqDTO;
import com.example.HonBam.paymentsapi.entity.PaidInfo;
import com.example.HonBam.paymentsapi.repository.PaidInfoRepository;
import com.example.HonBam.paymentsapi.service.TossService;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 결제 취소. 토스 서버 대신 가짜 응답을 돌려주고, 실제로 보내는 요청과 저장 결과를 확인한다. */
class TossPaymentCancelTest {

    private static final String CANCELED_RESPONSE = "{"
            + "\"paymentKey\":\"pay-key\",\"orderId\":\"order-1\",\"orderName\":\"1개월 구독권\","
            + "\"totalAmount\":9900,\"status\":\"CANCELED\",\"method\":\"가상계좌\","
            + "\"requestedAt\":\"2026-12-21T10:00:00+09:00\"}";

    private final PaidInfoRepository paidInfoRepository = mock(PaidInfoRepository.class);
    private ClientRequest sentRequest;
    private PaidInfo paidInfo;
    private TossService tossService;
    private TossPaymentsConfig config;

    @BeforeEach
    void setUp() {
        UserRepository userRepository = mock(UserRepository.class);
        User owner = User.builder().id("user-1").build();
        User other = User.builder().id("user-2").build();
        when(userRepository.findById("user-1")).thenReturn(Optional.of(owner));
        when(userRepository.findById("user-2")).thenReturn(Optional.of(other));

        config = mock(TossPaymentsConfig.class);
        when(config.getTossSecretKey()).thenReturn("test_sk_dummy");

        paidInfo = PaidInfo.builder()
                .paidId(7L).paymentKey("pay-key").orderId("order-1").orderName("1개월 구독권")
                .amount(9900).method("가상계좌").paymentStatus("DONE")
                .customerName("입금자").bank("20").accountNumber("1234567890")
                .requestedAt(LocalDateTime.of(2026, 12, 21, 10, 0))
                .user(owner)
                .build();
        when(paidInfoRepository.findByOrderId("order-1")).thenReturn(Optional.of(paidInfo));
        // 저장을 호출하는 구현이어도 NPE 대신 아래 검증에서 실패하도록 한다.
        when(paidInfoRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        WebClient.Builder webClientBuilder = WebClient.builder().exchangeFunction(request -> {
            sentRequest = request;
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .body(CANCELED_RESPONSE)
                    .build());
        });

        tossService = new TossService(userRepository, null, config, paidInfoRepository,
                null, null, null, webClientBuilder);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("취소 사유를 JSON 본문으로 보낸다")
    void sendsJsonBody() throws Exception {
        cancel();

        MockClientHttpRequest httpRequest = new MockClientHttpRequest(sentRequest.method(), sentRequest.url());
        sentRequest.writeTo(httpRequest, ExchangeStrategies.withDefaults()).block();
        JsonNode body = new ObjectMapper().readTree(httpRequest.getBodyAsString().block());

        assertThat(body.get("cancelReason").asText()).isEqualTo("단순 변심");
        assertThat(sentRequest.method()).isEqualTo(HttpMethod.POST);
        assertThat(sentRequest.url().toString())
                .isEqualTo("https://api.tosspayments.com/v1/payments/pay-key/cancel");
        assertThat(sentRequest.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(sentRequest.headers().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Basic "
                + Base64.getEncoder().encodeToString("test_sk_dummy:".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("새 결제 행을 만들지 않고 기존 결제의 상태만 바꾼다")
    void updatesExistingPayment() {
        cancel();

        assertThat(paidInfo.getPaymentStatus()).isEqualTo("CANCELED");
        assertThat(paidInfo.getAccountNumber()).isEqualTo("1234567890");
        verify(paidInfoRepository, never()).save(any());
    }

    @Test
    @DisplayName("다른 사람의 결제는 취소할 수 없고 토스에 요청도 보내지 않는다")
    void rejectsOtherUsersPayment() {
        assertThatThrownBy(() -> cancel("user-2", "pay-key")).isInstanceOf(PaymentAccessException.class);

        assertThat(sentRequest).isNull();
        assertThat(paidInfo.getPaymentStatus()).isEqualTo("DONE");
    }

    @Test
    @DisplayName("요청에 다른 결제키를 넣어도 저장된 결제키로 취소한다")
    void ignoresPaymentKeyInRequest() {
        cancel("user-1", "other-users-pay-key");

        assertThat(sentRequest.url().getPath()).isEqualTo("/v1/payments/pay-key/cancel");
    }

    @Test
    @DisplayName("다른 사람의 결제를 취소하면 403을 응답한다")
    void respondsForbidden() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new TokenUserInfo("user-2", Role.COMMON), null, List.of()));

        MockMvcBuilders.standaloneSetup(new WidgetController(config, tossService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build()
                .perform(post("/api/tosspay/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":\"order-1\",\"amount\":9900,\"paymentKey\":\"pay-key\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("본인의 결제만 취소할 수 있습니다."));
    }

    private void cancel() {
        cancel("user-1", "pay-key");
    }

    private void cancel(String userId, String paymentKey) {
        tossService.cancel(new TokenUserInfo(userId, Role.COMMON),
                new PaymentConfirmReqDTO("order-1", 9900, paymentKey, "가상계좌"));
    }
}
