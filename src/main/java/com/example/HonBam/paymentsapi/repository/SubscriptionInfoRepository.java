package com.example.HonBam.paymentsapi.repository;

import com.example.HonBam.paymentsapi.entity.SubscriptionInfo;
import com.example.HonBam.userapi.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SubscriptionInfoRepository extends JpaRepository<SubscriptionInfo, Long> {
    Optional<SubscriptionInfo> findByUserId(String UserId);

    @Modifying
    @Query("DELETE FROM SubscriptionInfo s WHERE s.user.id = :userId")
    void deleteByUserId(@Param("userId") String userId);

    @Query("SELECT s FROM SubscriptionInfo s JOIN FETCH s.user u WHERE s.dueDate < :targetDate")
    List<SubscriptionInfo> findExpireDate(@Param("targetDate")LocalDateTime targetDate);

//    @Query("SELECT s FROM SubscriptionInfo s JOIN FETCH s.user u")
//    List<SubscriptionInfo> findExpireDate();

}
