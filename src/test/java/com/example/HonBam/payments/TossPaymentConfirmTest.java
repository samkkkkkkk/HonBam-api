package com.example.HonBam.payments;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.config.TossPaymentsConfig;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.exception.PaymentAccessException;
import com.example.HonBam.exception.SubscriptionNotFoundException;
import com.example.HonBam.paymentsapi.dto.request.PaymentConfirmReqDTO;
import com.example.HonBam.paymentsapi.dto.request.PaymentInfoRequestDTO;
import com.example.HonBam.paymentsapi.dto.response.TossPaymentResponseDTO;
import com.example.HonBam.paymentsapi.entity.Subscription;
import com.example.HonBam.paymentsapi.repository.PaidInfoRepository;
import com.example.HonBam.paymentsapi.repository.PaymentInfoRepository;
import com.example.HonBam.paymentsapi.repository.SubManagementRepository;
import com.example.HonBam.paymentsapi.repository.SubscriptionInfoRepository;
import com.example.HonBam.paymentsapi.repository.SubscriptionRepository;
import com.example.HonBam.paymentsapi.service.TossService;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 결제 승인과 가상계좌 입금 확인. DB는 실제 MySQL을 쓰고 토스 서버만 가짜 응답으로 바꾼다. */
@ActiveProfiles("test")
class TossPaymentConfirmTest extends TestContainerConfig {

    /** 토스 서버 역할. 요청 주소를 기록하고 정해 둔 상태를 돌려준다. */
    private final List<String> tossRequests = Collections.synchronizedList(new ArrayList<>());
    private volatile String tossBody;
    private volatile HttpStatus tossStatus = HttpStatus.OK;
    private final WebClient.Builder fakeToss = WebClient.builder().exchangeFunction(request -> {
        tossRequests.add(request.method() + " " + request.url().getPath());
        return Mono.just(ClientResponse.create(tossStatus)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(tossBody)
                .build());
    });

    @Autowired
    AutowireCapableBeanFactory beanFactory;
    @Autowired
    TossPaymentsConfig tossPaymentsConfig;
    @Autowired
    PaymentInfoRepository paymentInfoRepository;
    @Autowired
    PaidInfoRepository paidInfoRepository;
    @Autowired
    SubscriptionRepository subscriptionRepository;
    @Autowired
    SubscriptionInfoRepository subscriptionInfoRepository;
    @Autowired
    SubManagementRepository subManagementRepository;
    @Autowired
    UserRepository userRepository;
    @Autowired
    ChatTestFixture fixture;

    private TossService tossService;
    private User user;
    private TokenUserInfo token;
    private Subscription month;
    private Subscription year;
    private String orderId;

    @BeforeEach
    void setUp() {
        user = fixture.createUsers(1).get(0);
        token = new TokenUserInfo(user.getId(), Role.COMMON);
        month = subscriptionRepository.save(Subscription.builder()
                .orderName("1개월 구독권").price(10000).period(30).build());
        year = subscriptionRepository.save(Subscription.builder()
                .orderName("1년 구독권").price(90000).period(365).build());
        orderId = UUID.randomUUID().toString();
        // 빈을 교체하면 스프링 컨텍스트가 하나 더 떠서 전체 테스트의 DB 연결이 모자란다.
        // 직접 만들고 스프링의 후처리만 거쳐 @Transactional이 그대로 동작하게 한다.
        tossService = (TossService) beanFactory.initializeBean(new TossService(
                userRepository, paymentInfoRepository, tossPaymentsConfig, paidInfoRepository,
                subManagementRepository, subscriptionRepository, subscriptionInfoRepository, fakeToss), "tossServiceForTest");
    }

    @Test
    @DisplayName("구독권 가격과 다른 금액이나 없는 구독권으로는 결제를 시작할 수 없다")
    void rejectsWrongPrice() {
        assertThatThrownBy(() -> prepare(year, 1000)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> tossService.savePaymentInfo(PaymentInfoRequestDTO.builder()
                .orderId(orderId).amount(0).method("CARD").build(), token))
                .isInstanceOf(SubscriptionNotFoundException.class);
    }

    @Test
    @DisplayName("카드 결제가 승인되면 구독을 시작하고 프리미엄으로 바꾼다")
    void startsSubscriptionWhenDone() throws Exception {
        prepare(year, 90000);
        // 주문명은 화면에서 보낸 값이므로 무엇이 와도 저장해 둔 구독권으로 처리한다.
        tossReturns("DONE", "카드", "아무 이름", 90000);

        TossPaymentResponseDTO response = confirm(token, 90000);

        assertThat(response.getPaymentStatus()).isEqualTo("DONE");
        assertThat(role()).isEqualTo(Role.PREMIUM);
        assertThat(dueDate()).isEqualTo(LocalDateTime.of(2026, 12, 24, 10, 0).plusDays(365));
        assertThat(tossRequests).containsExactly("POST /v1/payments/confirm");
    }

    @Test
    @DisplayName("저장한 금액과 다르면 토스에 승인을 요청하지 않는다")
    void rejectsChangedAmount() {
        prepare(year, 90000);

        assertThatThrownBy(() -> confirm(token, 1000)).isInstanceOf(BadRequestException.class);

        assertThat(tossRequests).isEmpty();
    }

    @Test
    @DisplayName("완료 화면을 새로고침해 다시 승인을 요청해도 저장된 결과를 돌려준다")
    void returnsStoredResultWhenRepeated() throws Exception {
        prepare(month, 10000);
        tossReturns("DONE", "카드", "1개월 구독권", 10000);
        confirm(token, 10000);

        assertThat(confirm(token, 10000).getPaymentStatus()).isEqualTo("DONE");

        assertThat(tossRequests).hasSize(1);
        assertThat(paidCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 사람의 결제 결과는 볼 수 없다")
    void hidesOtherUsersPayment() throws Exception {
        prepare(month, 10000);
        tossReturns("DONE", "카드", "1개월 구독권", 10000);
        confirm(token, 10000);
        TokenUserInfo other = new TokenUserInfo(fixture.createUsers(1).get(0).getId(), Role.COMMON);

        assertThatThrownBy(() -> confirm(other, 10000)).isInstanceOf(PaymentAccessException.class);
    }

    @Test
    @DisplayName("관리자가 결제해도 권한이 프리미엄으로 낮아지지 않는다")
    void keepsAdminRole() throws Exception {
        user.changeRole(Role.ADMIN);
        userRepository.save(user);
        prepare(month, 10000);
        tossReturns("DONE", "카드", "1개월 구독권", 10000);

        confirm(token, 10000);

        assertThat(role()).isEqualTo(Role.ADMIN);
    }

    @Test
    @DisplayName("가상계좌는 입금이 확인된 뒤에 구독을 시작한다")
    void waitsForDeposit() throws Exception {
        issueVirtualAccount(LocalDateTime.now().plusHours(24));
        assertThat(role()).isEqualTo(Role.COMMON);
        assertThat(paidCount()).isZero();

        // 아직 입금 전
        List<TossPaymentResponseDTO> waiting = tossService.checkDeposits(token);
        assertThat(waiting).hasSize(1);
        assertThat(waiting.get(0).getPaymentStatus()).isEqualTo("WAITING_FOR_DEPOSIT");
        assertThat(waiting.get(0).getAccountNumber()).isEqualTo("1234567890");
        assertThat(waiting.get(0).getDepositDueAt()).isNotNull();
        assertThat(role()).isEqualTo(Role.COMMON);

        // 입금 후
        tossReturns("DONE", "가상계좌", "1개월 구독권", 10000);
        assertThat(tossService.checkDeposits(token)).extracting(TossPaymentResponseDTO::getPaymentStatus)
                .containsExactly("DONE");
        assertThat(role()).isEqualTo(Role.PREMIUM);
        assertThat(paidCount()).isEqualTo(1);

        // 처리가 끝난 결제는 다시 확인하지 않는다
        assertThat(tossService.checkDeposits(token)).isEmpty();
        assertThat(paidCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("입금 확인을 동시에 여러 번 요청해도 구독은 한 번만 등록된다")
    void registersOnceConcurrently() throws Exception {
        issueVirtualAccount(LocalDateTime.now().plusHours(24));
        tossReturns("DONE", "가상계좌", "1개월 구독권", 10000);

        int requests = 5;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return tossService.checkDeposits(token);
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(paidCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("토스 조회에 실패하면 입금 대기로 남겨 다음에 다시 확인한다")
    void keepsWaitingWhenTossFails() throws Exception {
        issueVirtualAccount(LocalDateTime.now().plusHours(24));
        tossStatus = HttpStatus.INTERNAL_SERVER_ERROR;

        assertThat(tossService.checkDeposits(token)).hasSize(1);

        tossStatus = HttpStatus.OK;
        tossReturns("DONE", "가상계좌", "1개월 구독권", 10000);
        tossService.checkDeposits(token);
        assertThat(role()).isEqualTo(Role.PREMIUM);
    }

    @Test
    @DisplayName("입금 기한이 지난 결제는 입금 대기 목록에 나오지 않는다")
    void hidesExpiredAccount() throws Exception {
        issueVirtualAccount(LocalDateTime.now().minusMinutes(1));

        assertThat(tossService.checkDeposits(token)).isEmpty();
        assertThat(role()).isEqualTo(Role.COMMON);
    }

    @Test
    @DisplayName("가상계좌를 받은 뒤 주문을 비싼 구독권으로 바꿀 수 없다")
    void cannotSwitchSubscriptionAfterPayment() throws Exception {
        issueVirtualAccount(LocalDateTime.now().plusHours(24));

        assertThatThrownBy(() -> prepare(year, 90000)).isInstanceOf(BadRequestException.class);

        tossReturns("DONE", "가상계좌", "1개월 구독권", 10000);
        tossService.checkDeposits(token);
        assertThat(dueDate()).isEqualTo(LocalDateTime.of(2026, 12, 24, 10, 0).plusDays(30));
    }

    @Test
    @DisplayName("다른 사람이 결제하기 전인 주문을 바꿀 수 없다")
    void cannotOverwriteOthersOrder() {
        prepare(year, 90000);
        token = new TokenUserInfo(fixture.createUsers(1).get(0).getId(), Role.COMMON);

        assertThatThrownBy(() -> prepare(month, 10000)).isInstanceOf(BadRequestException.class);

        assertThat(paymentInfoRepository.findPaymentByOrderId(orderId).getAmount()).isEqualTo(90000);
    }

    @Test
    @DisplayName("같은 주문을 동시에 여러 번 저장해도 한 건만 남는다")
    void savesOrderOnceConcurrently() throws Exception {
        int requests = 5;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        int saved = 0;
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    prepare(month, 10000);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                try {
                    future.get();
                    saved++;
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOf(BadRequestException.class);
                }
            }
        } finally {
            executor.shutdownNow();
        }

        assertThat(saved).isEqualTo(1);
        assertThat(paymentInfoRepository.findAll()).filteredOn(p -> p.getOrderId().equals(orderId)).hasSize(1);
    }

    private void prepare(Subscription subscription, int amount) {
        tossService.savePaymentInfo(PaymentInfoRequestDTO.builder()
                .orderId(orderId).amount(amount).method("CARD").subId(subscription.getSubId()).build(), token);
    }

    private TossPaymentResponseDTO confirm(TokenUserInfo userInfo, int amount) throws Exception {
        return tossService.confirm(new PaymentConfirmReqDTO(orderId, amount, "pay-key", null), userInfo);
    }

    private void issueVirtualAccount(LocalDateTime dueDate) throws Exception {
        prepare(month, 10000);
        tossReturns("WAITING_FOR_DEPOSIT", "가상계좌", "1개월 구독권", 10000);
        tossBody = tossBody.replace("2026-12-25T10:00:00", dueDate.withNano(0).plusSeconds(1).toString().substring(0, 19));
        confirm(token, 10000);
    }

    private void tossReturns(String status, String method, String orderName, int amount) {
        tossBody = "{\"paymentKey\":\"pay-key\",\"orderId\":\"" + orderId + "\",\"orderName\":\"" + orderName + "\","
                + "\"totalAmount\":" + amount + ",\"status\":\"" + status + "\",\"method\":\"" + method + "\","
                + "\"requestedAt\":\"2026-12-24T10:00:00+09:00\",\"virtualAccount\":{\"bankCode\":\"20\","
                + "\"accountNumber\":\"1234567890\",\"customerName\":\"입금자\",\"dueDate\":\"2026-12-25T10:00:00\"}}";
    }

    private Role role() {
        return userRepository.findById(user.getId()).orElseThrow().getRole();
    }

    private LocalDateTime dueDate() {
        return subscriptionInfoRepository.findByUserId(user.getId()).orElseThrow().getDueDate();
    }

    private int paidCount() {
        return subManagementRepository.findByUserIdWithFetchJoin(user.getId()).orElseThrow().size();
    }
}
