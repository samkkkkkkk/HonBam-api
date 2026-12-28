package com.example.HonBam.paymentsapi.dto.request;

import com.example.HonBam.paymentsapi.entity.PaymentInfo;
import com.example.HonBam.paymentsapi.entity.PaymentStatus;
import com.example.HonBam.userapi.entity.User;
import lombok.*;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Getter @Setter
@ToString @EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentInfoRequestDTO {

    private int amount;
    @NotBlank
    @Size(max = 255)
    private String orderId;
    @NotBlank
    @Size(max = 255)
    private String method;
    private Long subId;

    
    // 결제 요청이 들어왔을 때 저장할 결제 정보
    public PaymentInfo toEntity() {
        return PaymentInfo.builder()
                .amount(this.amount)
                .orderId(this.orderId)
                .method(this.method)
                .subId(this.subId)
                .build();
    }


    public PaymentInfo toEntity(Long payId) {
        return PaymentInfo.builder()
                .payId(payId)
                .amount(this.amount)
                .orderId(this.orderId)
                .method(this.method)
                .subId(this.subId)
                .build();
    }

}
