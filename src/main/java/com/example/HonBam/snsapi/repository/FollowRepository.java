package com.example.HonBam.snsapi.repository;

import com.example.HonBam.snsapi.entity.Follow;
import com.example.HonBam.snsapi.entity.FollowId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface FollowRepository extends JpaRepository<Follow, FollowId> {

    boolean existsById(FollowId id);

    void deleteById(FollowId id);
    long countByIdFollowerId(String followerId);

    long countByIdFollowingId(String followingId);

    List<Follow> findByIdFollowerId(String followerId);

    List<Follow> findAllByIdFollowingId(String userId);

    List<Follow> findAllByIdFollowerId(String userId);

    // 실제 삭제된 행 수 반환 (삭제 1 / 없음 0)
    @Modifying
    @Query("DELETE FROM Follow f WHERE f.id = :id")
    int deleteByIdCustom(@Param("id") FollowId id);

    // 이 사용자가 한 팔로우와 받은 팔로우를 모두 삭제
    @Modifying
    @Query("DELETE FROM Follow f WHERE f.id.followerId = :userId OR f.id.followingId = :userId")
    void deleteAllByUserId(@Param("userId") String userId);

}
