package com.example.HonBam.paymentsapi.service;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.config.TossPaymentsConfig;
import com.example.HonBam.exception.OrderNotFoundException;
import com.example.HonBam.exception.PaymentAccessException;
import com.example.HonBam.exception.SubscriptionNotFoundException;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.paymentsapi.dto.request.PaymentConfirmReqDTO;
import com.example.HonBam.paymentsapi.dto.request.PaymentInfoRequestDTO;
import com.example.HonBam.paymentsapi.dto.request.SubManagementReqDTO;
import com.example.HonBam.paymentsapi.dto.request.TosspaymentRequestDTO;
import com.example.HonBam.paymentsapi.dto.response.TossPaymentResponseDTO;
import com.example.HonBam.paymentsapi.entity.*;
import com.example.HonBam.paymentsapi.repository.*;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Consumer;

@Service
@Slf4j
@Transactional
@RequiredArgsConstructor
public class TossService {

    // 토스가 응답하는 결제 상태
    private static final String DONE = "DONE";
    private static final String WAITING_FOR_DEPOSIT = "WAITING_FOR_DEPOSIT";

    private final UserRepository userRepository;
    private final PaymentInfoRepository paymentInfoRepository;
    private final TossPaymentsConfig tossPaymentsConfig;
    private final PaidInfoRepository paidInfoRepository;
    private final SubManagementRepository subManagementRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionInfoRepository subscriptionInfoRepository;
    private final WebClient.Builder webClientBuilder;

    private User findUserByToken(TokenUserInfo userInfo) {
        if (userInfo == null || userInfo.getUserId() == null) {
            throw new BadRequestException("인증 정보가 유효하지 않습니다.");
        }
        return userRepository.findById(userInfo.getUserId())
                .orElseThrow(() -> new UserNotFoundException("회원 조회에 실패했습니다!"));
    }

    // 같은 사용자의 결제 처리를 한 번에 하나씩 진행시킨다. (구독이 두 번 등록되지 않도록)
    // ※ 트랜잭션의 첫 조회여야 이후 조회가 먼저 끝난 요청의 결과를 본다.
    private User lockUserByToken(TokenUserInfo userInfo) {
        if (userInfo == null || userInfo.getUserId() == null) {
            throw new BadRequestException("인증 정보가 유효하지 않습니다.");
        }
        return userRepository.findByIdWithLock(userInfo.getUserId())
                .orElseThrow(() -> new UserNotFoundException("회원 조회에 실패했습니다!"));
    }

    // 승인 요청 전 결제 정보 저장
    public void savePaymentInfo(PaymentInfoRequestDTO requestDTO, TokenUserInfo userInfo) {
        findUserByToken(userInfo);
        // 금액은 화면에서 보낸 값이므로 실제 구독권 가격과 같은지 확인한다.
        if (requestDTO.getAmount() != findSubscription(requestDTO.getSubId()).getPrice()) {
            throw new BadRequestException("구독권 가격이 바뀌었습니다. 새로고침한 뒤 다시 시도해 주세요.");
        }

        Optional<PaymentInfo> foundOrderId = paymentInfoRepository.findByOrderId(requestDTO.getOrderId());
        log.info("결제요청 들어왔다! {}", requestDTO);
        Long payId = null;
        if (foundOrderId.isPresent()) {
            payId = foundOrderId.get().getPayId();
        }
        paymentInfoRepository.save(requestDTO.toEntity(payId));
    }

    // 토스 결제 승인 요청
    public TossPaymentResponseDTO confirm(PaymentConfirmReqDTO requestDTO, TokenUserInfo userInfo) throws JsonProcessingException {
        User user = lockUserByToken(userInfo);
        int amount = requestDTO.getAmount();
        String orderId = requestDTO.getOrderId();

        // 완료 화면을 새로고침하면 같은 주문의 승인을 다시 요청한다. 토스는 이를 오류로 응답하므로 저장된 결과를 돌려준다.
        Optional<PaidInfo> alreadyPaid = paidInfoRepository.findByOrderId(orderId);
        if (alreadyPaid.isPresent()) {
            if (!alreadyPaid.get().isOwnedBy(user.getId())) {
                throw new PaymentAccessException("본인의 결제만 확인할 수 있습니다.");
            }
            return new TossPaymentResponseDTO(alreadyPaid.get());
        }

        PaymentInfo foundPayment = paymentInfoRepository.findPaymentByOrderId(orderId);
        if (foundPayment == null) {
            throw new OrderNotFoundException("존재하지 않는 주문 번호입니다.");
        }
        if (amount != foundPayment.getAmount()) {
            throw new BadRequestException("주문 정보가 일치하지 않습니다.");
        }
        // 승인된 뒤에 구독권을 찾지 못하면 돈만 빠져나가므로 먼저 확인한다.
        Subscription subscription = findSubscription(foundPayment.getSubId());

        TosspaymentRequestDTO tosspaymentRequestDTO = requestConfirm(orderId, requestDTO.getPaymentKey(), amount);
        PaidInfo paidInfo = paidInfoRepository.save("가상계좌".equals(tosspaymentRequestDTO.getMethod())
                ? tosspaymentRequestDTO.toEntityVirtualAccount(user)
                : tosspaymentRequestDTO.toEntity(user));

        if (DONE.equals(paidInfo.getPaymentStatus())) {
            startSubscription(user, subscription, paidInfo);
        }
        return new TossPaymentResponseDTO(paidInfo);
    }

    /**
     * 가상계좌 입금 확인. 입금이 끝난 결제는 구독을 시작하고, 이번에 시작했거나 아직 입금을 기다리는 결제를 반환한다.
     */
    public List<TossPaymentResponseDTO> checkDeposits(TokenUserInfo userInfo) {
        User user = lockUserByToken(userInfo);
        List<TossPaymentResponseDTO> result = new ArrayList<>();

        for (PaidInfo paidInfo : paidInfoRepository.findByUser_IdAndPaymentStatus(user.getId(), WAITING_FOR_DEPOSIT)) {
            PaymentInfo payment = paymentInfoRepository.findPaymentByOrderId(paidInfo.getOrderId());
            if (payment.getSubId() == null) {
                continue; // 구독권을 저장하기 전의 주문. 그때는 입금 전에 등급을 올렸으므로 다시 처리하지 않는다.
            }
            try {
                paidInfo.changePaymentStatus(requestPayment(paidInfo.getPaymentKey()).getPaymentStatus());
            } catch (WebClientException e) {
                // 조회하지 못한 결제는 입금 대기로 두고 나머지를 계속 확인한다.
                log.warn("입금 확인 실패: orderId={}", paidInfo.getOrderId(), e);
            }

            boolean expired = paidInfo.getDepositDueAt() != null && paidInfo.getDepositDueAt().isBefore(LocalDateTime.now());
            if (DONE.equals(paidInfo.getPaymentStatus())) {
                startSubscription(user, findSubscription(payment.getSubId()), paidInfo);
                result.add(new TossPaymentResponseDTO(paidInfo));
            } else if (WAITING_FOR_DEPOSIT.equals(paidInfo.getPaymentStatus()) && !expired) {
                result.add(new TossPaymentResponseDTO(paidInfo));
            }
        }
        return result;
    }

    private Subscription findSubscription(Long subId) {
        return Optional.ofNullable(subId).flatMap(subscriptionRepository::findById)
                .orElseThrow(() -> new SubscriptionNotFoundException("구독권이 존재하지 않습니다."));
    }

    // 돈이 들어온 것이 확인된 결제에만 호출한다.
    private void startSubscription(User user, Subscription subscription, PaidInfo paidInfo) {
        subManagementRepository.save(new SubManagementReqDTO().toEntity(subscription, paidInfo));

        Long subInfoId = subscriptionInfoRepository.findByUserId(user.getId())
                .map(SubscriptionInfo::getSubInfoId)
                .orElse(null);
        subscriptionInfoRepository.save(SubscriptionInfo.builder()
                .subInfoId(subInfoId)
                .dueDate(getExpireDate(user.getId()))
                .user(user)
                .build());

        if (user.getRole() == Role.COMMON) {
            user.changeRole(Role.PREMIUM);
        }
    }

    public TossPaymentResponseDTO getOrderInfoByOrderId(String orderKey) {
        String requestURI = "https://api.tosspayments.com/v1/payments/orders/{orderId}";
        String authorizations = getEncodedKey(tossPaymentsConfig.getTossSecretKey());
        WebClient webClient = WebClient.create();
        TossPaymentResponseDTO responseData = webClient.get()
                .uri(requestURI, orderKey)
                .header("Authorization", authorizations)
                .retrieve()
                .bodyToMono(TossPaymentResponseDTO.class)
                .block();
        log.info("주문번호로 조회: {}", responseData);
        return responseData;
    }

    public TossPaymentResponseDTO getOrderInfo(String orderKey) {
        PaidInfo paidInfo = paidInfoRepository.findByOrderId(orderKey).orElseThrow(
                () -> new OrderNotFoundException("존재하지 않는 주문 번호입니다.")
        );
        String requestURI = "https://api.tosspayments.com/v1/payments/{paymentKey}";
        String authorizations = getEncodedKey(tossPaymentsConfig.getTossSecretKey());
        WebClient webClient = WebClient.create();
        TossPaymentResponseDTO responseData = webClient.get()
                .uri(requestURI, orderKey)
                .header("Authorization", authorizations)
                .retrieve()
                .bodyToMono(TossPaymentResponseDTO.class)
                .block();
        if (!paidInfo.getOrderId().equals(responseData.getOrderId())) {
            throw new BadRequestException("잘못된 정보입니다.");
        }
        log.info("주문 조회: {}", responseData);
        return responseData;
    }

    private TosspaymentRequestDTO requestConfirm(String orderId, String paymentKey, int amount) {
        Map<String, Object> params = new HashMap<>();
        params.put("orderId", orderId);
        params.put("paymentKey", paymentKey);
        params.put("amount", amount);

        TosspaymentRequestDTO responseData = webClientBuilder.build().post()
                .uri("https://api.tosspayments.com/v1/payments/confirm")
                .header(HttpHeaders.AUTHORIZATION, getEncodedKey(tossPaymentsConfig.getTossSecretKey()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(params)
                .retrieve()
                .bodyToMono(TosspaymentRequestDTO.class)
                .block();
        log.info("토스페이 승인: orderId={}, status={}", orderId, responseData.getPaymentStatus());
        return responseData;
    }

    private TosspaymentRequestDTO requestPayment(String paymentKey) {
        return webClientBuilder.build().get()
                .uri("https://api.tosspayments.com/v1/payments/{paymentKey}", paymentKey)
                .header(HttpHeaders.AUTHORIZATION, getEncodedKey(tossPaymentsConfig.getTossSecretKey()))
                .retrieve()
                .bodyToMono(TosspaymentRequestDTO.class)
                .block();
    }

    public TossPaymentResponseDTO cancel(TokenUserInfo userInfo, PaymentConfirmReqDTO reqDTO) {
        User user = findUserByToken(userInfo);
        PaidInfo paidInfo = paidInfoRepository.findByOrderId(reqDTO.getOrderId()).orElseThrow(
                () -> new OrderNotFoundException("존재하지 않는 주문id입니다.")
        );
        if (!paidInfo.isOwnedBy(user.getId())) {
            throw new PaymentAccessException("본인의 결제만 취소할 수 있습니다.");
        }

        String authorizations = getEncodedKey(tossPaymentsConfig.getTossSecretKey());
        // 요청으로 받은 결제키를 쓰면 다른 사람의 결제가 취소될 수 있으므로 저장된 값을 쓴다.
        String paymentKey = paidInfo.getPaymentKey();
        String requestURI = "https://api.tosspayments.com/v1/payments/{paymentKey}/cancel";
        log.info("환불요청 보냄");

        Map<String, Object> params = new HashMap<>();
        params.put("cancelReason", "단순 변심");

        Consumer<HttpHeaders> headers = httpHeaders -> {
            httpHeaders.add("Content-Type", "application/json");
            httpHeaders.add("Authorization", authorizations);
        };

        WebClient webClient = webClientBuilder.build();
        TosspaymentRequestDTO requestDTO = webClient.post()
                .uri(requestURI, paymentKey)
                .headers(headers)
                .bodyValue(params)
                .retrieve()
                .bodyToMono(TosspaymentRequestDTO.class)
                .block();

        // 새 행을 추가하지 않고 기존 결제의 상태만 바꾼다. (트랜잭션 커밋 시 변경 감지로 반영)
        paidInfo.changePaymentStatus(requestDTO.getPaymentStatus());
        log.info("결제 취소 완료: orderId={}, status={}", paidInfo.getOrderId(), paidInfo.getPaymentStatus());
        return new TossPaymentResponseDTO(paidInfo);
    }

    private static String getEncodedKey(String tossSecretKey) {
        return "Basic " + new String(Base64.getEncoder().encode((tossSecretKey + ":").getBytes(StandardCharsets.UTF_8)));
    }

    public List<Subscription> getSubscriptions() {
        return subscriptionRepository.findAll();
    }

    public LocalDateTime getExpireDate(final String userId) {
        Optional<List<SubManagement>> foundInfo = subManagementRepository.findByUserIdWithFetchJoin(userId);
        int period = 0;
        LocalDateTime paidDate = null;
        if (foundInfo.isPresent()) {
            List<SubManagement> subManagements = foundInfo.get();
            for (SubManagement s : subManagements) {
                period += s.getSubscription().getPeriod();
                if (paidDate == null || s.getPaidInfo().getRequestedAt().isBefore(paidDate)) {
                    paidDate = s.getPaidInfo().getRequestedAt();
                }
            }
        }
        return Objects.requireNonNull(paidDate).plusDays(period);
    }
}
