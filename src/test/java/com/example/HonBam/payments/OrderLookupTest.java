package com.example.HonBam.payments;

import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.paymentsapi.entity.PaidInfo;
import com.example.HonBam.paymentsapi.repository.PaidInfoRepository;
import com.example.HonBam.userapi.entity.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

import javax.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 주문 번호만 알면 다른 사람의 주문을 조회할 수 있고, 응답이 대부분 비어 있던 문제의 회귀 테스트. */
class OrderLookupTest extends TestContainerConfig {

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
    PaidInfoRepository paidInfoRepository;
    @Autowired
    TokenProvider tokenProvider;
    @Autowired
    ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User owner;
    private User other;
    private String orderId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilter).build();
        List<User> users = fixture.createUsers(2);
        owner = users.get(0);
        other = users.get(1);
        orderId = UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("본인의 주문을 조회하면 저장된 결제 정보를 모두 돌려준다")
    void returnsOwnOrder() throws Exception {
        savePaidInfo(owner);

        MockHttpServletResponse response = lookUp(orderId, owner);

        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode order = objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
        assertThat(order.path("orderId").asText()).isEqualTo(orderId);
        assertThat(order.path("orderName").asText()).isEqualTo("1개월 구독권");
        assertThat(order.path("amount").asInt()).isEqualTo(9900);
        assertThat(order.path("paidAt").asText()).startsWith("2026-12-24T10:00");
        assertThat(order.path("method").asText()).isEqualTo("가상계좌");
        assertThat(order.path("paymentStatus").asText()).isEqualTo("WAITING_FOR_DEPOSIT");
        assertThat(order.path("bank").asText()).isEqualTo("20");
        assertThat(order.path("accountNumber").asText()).isEqualTo("1234567890");
        assertThat(order.path("depositDueAt").asText()).startsWith("2026-12-25T10:00");
    }

    @Test
    @DisplayName("다른 사람의 주문이나 탈퇴한 회원의 주문을 조회하면 403을 응답한다")
    void rejectsOthersOrder() throws Exception {
        savePaidInfo(owner);
        MockHttpServletResponse response = lookUp(orderId, other);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("PAYMENT_ACCESS_DENIED").doesNotContain("1개월 구독권", "1234567890");

        orderId = UUID.randomUUID().toString();
        savePaidInfo(null);
        assertThat(lookUp(orderId, other).getStatus()).isEqualTo(403);
    }

    @Test
    @DisplayName("없는 주문은 400, 로그인하지 않으면 401을 응답한다")
    void rejectsUnknownOrderAndAnonymous() throws Exception {
        MockHttpServletResponse unknown = lookUp(orderId, owner);
        assertThat(unknown.getStatus()).isEqualTo(400);
        assertThat(unknown.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("존재하지 않는 주문 번호입니다.");

        savePaidInfo(owner);
        assertThat(lookUp(orderId, null).getStatus()).isEqualTo(401);
    }

    private void savePaidInfo(User user) {
        paidInfoRepository.save(PaidInfo.builder()
                .orderId(orderId).orderName("1개월 구독권").amount(9900).method("가상계좌").paymentKey("pay-key")
                .requestedAt(LocalDateTime.of(2026, 12, 24, 10, 0)).paymentStatus("WAITING_FOR_DEPOSIT")
                .bank("20").accountNumber("1234567890").depositDueAt(LocalDateTime.of(2026, 12, 25, 10, 0))
                .user(user).build());
    }

    private MockHttpServletResponse lookUp(String id, User user) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/tosspay/order/" + id);
        if (user != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.createAccessToken(user));
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }
}
