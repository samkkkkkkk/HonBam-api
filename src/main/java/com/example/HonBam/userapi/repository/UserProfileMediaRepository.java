package com.example.HonBam.userapi.repository;

import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.entity.UserProfileMedia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;


public interface UserProfileMediaRepository extends JpaRepository<UserProfileMedia, Long> {

    Optional<UserProfileMedia> findByUser(User user);

    // 프로필 이미지 키를 바로 사용하므로 media까지 한 번에 조회 (N+1 방지)
    @Query("SELECT pm FROM UserProfileMedia pm JOIN FETCH pm.media WHERE pm.user.id IN :userIds")
    List<UserProfileMedia> findByUser_IdIn(@Param("userIds") Collection<String> userIds);

    @Modifying
    @Query("DELETE FROM UserProfileMedia pm WHERE pm.user.id = :userId")
    void deleteByUserId(@Param("userId") String userId);
}
