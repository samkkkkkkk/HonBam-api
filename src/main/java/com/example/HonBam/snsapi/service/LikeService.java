package com.example.HonBam.snsapi.service;

import com.example.HonBam.exception.PostNotFoundException;
import com.example.HonBam.notification.event.LikeCreateEvent;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.entity.PostLike;
import com.example.HonBam.snsapi.entity.PostLikeId;
import com.example.HonBam.snsapi.repository.PostLikeRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
@Slf4j
public class LikeService {

    private final PostLikeRepository postLikeRepository;
    private final PostRepository postRepository;
    private final ApplicationEventPublisher eventPublisher;

    // 좋아요 추가
    @Transactional
    public void addLike(String userId, Long postId) {
        // 게시글 행 락 획득 + 존재 확인 + 작성자 조회 (Post.authorId)
        // ※ 트랜잭션의 첫 조회여야 함 (MySQL REPEATABLE READ에서 이후 조회가 최신 커밋을 보도록)
        Post post = postRepository.findByIdForUpdate(postId)
                .orElseThrow(() -> new PostNotFoundException("게시글이 존재하지 않습니다."));

        String receivedId = post.getAuthorId();

        // 락 보유 상태에서 중복 확인 → 동시 요청도 순차 처리되어 기존 좋아요는 무변경
        // (복합키 PK 제약은 최종 안전장치로 유지)
        PostLikeId id = new PostLikeId(userId, postId);
        if (postLikeRepository.existsById(id)) {
            return;
        }

        postLikeRepository.save(new PostLike(id, LocalDateTime.now()));

        int updated = postRepository.increaseLikeCount(postId);

        if (updated == 0) {
            throw new PostNotFoundException("게시물이 존재하지 않습니다.");
        }

        // 비동기 알림 이벤트 발생 (신규 좋아요일 때만)
        eventPublisher.publishEvent(new LikeCreateEvent(userId, postId, receivedId));

    }

    // 좋아요 취소
    @Transactional
    public void removeLike(String userId, Long postId) {
        // 게시글 행 락 획득 (좋아요 등록과 동일한 락으로 직렬화)
        postRepository.findByIdForUpdate(postId)
                .orElseThrow(() -> new PostNotFoundException("게시글이 존재하지 않습니다."));

        // 실제로 삭제된 경우에만 카운터 감소 (동시 취소 요청 시 중복 감소 방지)
        int deleted = postLikeRepository.deleteByIdCustom(new PostLikeId(userId, postId));
        if (deleted == 0) {
            return;
        }

        postRepository.decreaseLikeCount(postId);
    }

    // 좋아요 여부 확인
    public boolean isLiked(String userId, Long postId) {
        return postLikeRepository.existsById(new PostLikeId(userId, postId));
    }

    // 좋아요 수 조회
    public int getLikeCount(Long postId) {
        Integer count = postRepository.findLikeCount(postId);
        return count != null ? count : 0;
    }

}
