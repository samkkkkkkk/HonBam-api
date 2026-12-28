package com.example.HonBam.snsapi.repository;

import com.example.HonBam.snsapi.entity.Post;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PostRepository extends JpaRepository<Post, Long> {
    Page<Post> findByAuthorIdInOrderByIdDesc(Iterable<String> followingIds, Pageable pageable);

    @Query("SELECT p.id FROM Post p WHERE p.authorId = :authorId ORDER BY p.createdAt DESC, p.id DESC")
    Page<Long> findPostIdsByAuthorId(@Param("authorId") String authorId, Pageable pageable);

    @Query("SELECT DISTINCT p " +
           "FROM Post p " +
           "LEFT JOIN FETCH p.postMedias pm " +
           "LEFT JOIN FETCH pm.media " +
           "WHERE p.id IN :ids ")
    List<Post> findAllWithMediaByIdIn(@Param("ids") List<Long> ids);

    // 순서가 같은 글이 있으면 페이지마다 순서가 달라져 글이 겹치거나 빠지므로, 모든 목록은 id까지 정렬한다
    @Query("SELECT p.id FROM Post p ORDER BY p.createdAt DESC, p.id DESC")
    Page<Long> findAllPostIdsOrderByCreatedAtDesc(Pageable pageable);

    @Query("SELECT p.id FROM Post p ORDER BY p.likeCount DESC, p.id DESC")
    Page<Long> findAllPostIdsOrderByLikeCountDesc(Pageable pageable);

    List<Post> findByAuthorIdOrderByCreatedAtDesc(String authorId, Pageable pageable);


    // 팔로잉 피드 : 페이징은 ID 조회에서만 수행 (2단계 조회 1단계)
    @Query("SELECT p.id " +
           "FROM Post p " +
           "WHERE p.authorId IN (" +
           "SELECT f.id.followingId  FROM Follow f WHERE f.id.followerId  = :userId) " +
           "ORDER BY p.createdAt DESC, p.id DESC")
    List<Long> findFeedPostIds(@Param("userId") String userId, Pageable pageable);

    // commentCount
    @Modifying
    @Query("UPDATE Post p SET p.commentCount = p.commentCount + 1 WHERE p.id = :postId")
    int increaseCommentCount(@Param("postId") Long postId);

    @Modifying
    @Query("UPDATE Post p SET p.commentCount = :count WHERE p.id = :postId")
    int updateCommentCount(@Param("postId") Long postId, @Param("count") int count);


    // 게시글 행 비관적 락 (SELECT ... FOR UPDATE, DB별 문법은 Hibernate Dialect가 생성)
    // 같은 게시글의 좋아요와 댓글의 등록/취소를 직렬화하여 중복 확인 → 저장 사이의 경쟁 조건 차단
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Post p WHERE p.id = :postId")
    Optional<Post> findByIdForUpdate(@Param("postId") Long postId);

    // 좋아요 수정
    @Modifying
    @Query("UPDATE Post p SET p.likeCount = p.likeCount + 1 WHERE p.id = :postId")
    int increaseLikeCount(@Param("postId") Long postId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Post p SET p.likeCount = p.likeCount - 1 WHERE p.id = :postId AND p.likeCount > 0")
    int decreaseLikeCount(@Param("postId") Long postId);

    @Query("SELECT p.likeCount FROM Post p WHERE p.id = :postId")
    Integer findLikeCount(@Param("postId") Long postId);

    // 좋아요 순으로 정렬 후 post Id만 가져오기
    @Query("SELECT p.id " +
           "FROM Post p " +
           "WHERE p.createdAt BETWEEN :start AND :end " +
           "AND EXISTS (SELECT pm.id FROM PostMedia pm WHERE pm.post = p) " +
           "ORDER BY p.likeCount DESC, p.createdAt DESC")
    Page<Long> findTodayShotIds(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            Pageable pageable
    );

    long countByAuthorId(String targetId);

}
