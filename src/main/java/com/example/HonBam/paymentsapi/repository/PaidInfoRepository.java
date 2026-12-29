package com.example.HonBam.paymentsapi.repository;

import com.example.HonBam.paymentsapi.entity.PaidInfo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import javax.lang.model.element.Name;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaidInfoRepository extends JpaRepository<PaidInfo, Long> {


    @Modifying
    @Query(value = "UPDATE paid_info SET (payment_status = :status, paid_at = :requestedAt) WHERE order_id = :orderId", nativeQuery = true)
    int updatePaymentStatus(@Param("status") String status, @Param("orderId") String orderId, @Param("requestedAt") LocalDateTime requestedAt);

    Optional<PaidInfo> findByOrderId(String orderId);

    List<PaidInfo> findByUser_IdAndPaymentStatus(String userId, String paymentStatus);

    // 탈퇴한 회원의 결제 기록은 지우지 않고 회원 연결만 끊는다
    @Modifying
    @Query("UPDATE PaidInfo p SET p.user = null WHERE p.user.id = :userId")
    void detachUser(@Param("userId") String userId);

}
