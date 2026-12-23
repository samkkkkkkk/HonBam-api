package com.example.HonBam.paymentsapi.dto.response;

import com.example.HonBam.paymentsapi.entity.PaidInfo;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@ToString @EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TossPaymentResponseDTO {

    private String orderName;
    private LocalDateTime paidAt;
    private String OrderId;
    private String method;
    private int amount;

    @Builder.Default
    private int discount = 0;

    private String paymentStatus;

    // 가상계좌일 때만 있는 값
    private String bank; // 은행 코드
    private String accountNumber;
    private LocalDateTime depositDueAt;

    public TossPaymentResponseDTO(PaidInfo save) {
        this.orderName = save.getOrderName();
        this.paidAt = save.getRequestedAt();
        this.OrderId = save.getOrderId();
        this.method = save.getMethod();
        this.amount = save.getAmount();
        this.paymentStatus = save.getPaymentStatus();
        this.bank = save.getBank();
        this.accountNumber = save.getAccountNumber();
        this.depositDueAt = save.getDepositDueAt();
    }
}
