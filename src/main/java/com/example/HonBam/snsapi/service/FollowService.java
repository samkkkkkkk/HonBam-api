package com.example.HonBam.snsapi.service;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.notification.event.FollowerCreatedEvent;
import com.example.HonBam.snsapi.dto.response.UserFollowResponseDTO;
import com.example.HonBam.snsapi.entity.Follow;
import com.example.HonBam.snsapi.entity.FollowId;
import com.example.HonBam.snsapi.repository.FollowRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import com.example.HonBam.util.PostUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class FollowService {

    private final FollowRepository followRepository;
    private final UserRepository userRepository;
    private final PostRepository postRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final UserProfileMediaRepository userProfileMediaRepository;
    private final PresignedUrlService presignedUrlService;

    // 팔로우 등록
    public void follow(String userId, String targetId) {
        if (userId.equals(targetId)) {
            throw new BadRequestException("자기 자신은 팔로우할 수 없습니다.");
        }

        // 팔로우 요청자 행 락 획득 (같은 사용자의 팔로우 요청 직렬화)
        // ※ 트랜잭션의 첫 조회여야 함 (MySQL REPEATABLE READ에서 이후 조회가 최신 커밋을 보도록)
        userRepository.findByIdWithLock(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        if (!userRepository.existsById(targetId)) {
            throw new UserNotFoundException("팔로우할 사용자를 찾을 수 없습니다.");
        }

        // 락 보유 상태에서 중복 확인 → 동시 요청도 순차 처리되어 기존 팔로우는 무변경
        // (복합키 PK 제약은 최종 안전장치로 유지)
        FollowId id = new FollowId(userId, targetId);
        if (followRepository.existsById(id)) {
            return;
        }

        followRepository.save(new Follow(id, LocalDateTime.now()));

        // 비동기 알림 이벤트 발행 (신규 팔로우일 때만)
        eventPublisher.publishEvent(new FollowerCreatedEvent(userId, targetId));

    }


    // 팔로우 취소
    public void unFollow(String userId, String targetId) {
        followRepository.deleteByIdCustom(new FollowId(userId, targetId));
    }

    // 팔로우 여부 확인
    public boolean isFollowing(String userId, String targetId) {
        return followRepository.existsById(new FollowId(userId, targetId));
    }

    // 팔로워 / 팔로잉 조회
    public long getFollowerCount(String userId) {
        return followRepository.countByIdFollowingId(userId);
    }

    public long getFollowingCount(String userId) {
        return followRepository.countByIdFollowerId(userId);
    }

    public List<Follow> getFollowers(String userId) {
        return followRepository.findAllByIdFollowingId(userId);
    }

    public List<Follow> getFollowing(String userId) {
        return followRepository.findAllByIdFollowerId(userId);
    }

    public UserFollowResponseDTO getSnsProfile(String viewerId, String targetId) {
        User targetUser = userRepository.findById(targetId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        long followerCount = getFollowerCount(targetId);
        long followingCount = getFollowingCount(targetId);

        long postCount = postRepository.countByAuthorId(targetId);

        boolean following = false;

        if (viewerId != null && !viewerId.equals(targetId)) {
            following = followRepository.existsById(new FollowId(viewerId, targetId));
        }

        String profileImageUrl = resolveAuthorProfileUrl(targetUser);

        return UserFollowResponseDTO.from(targetId, targetUser.getNickname(), profileImageUrl, followerCount, followingCount, following, postCount);

    }

    private String resolveAuthorProfileUrl(User author) {
        return userProfileMediaRepository.findByUser(author)
                .map(u -> presignedUrlService.resolveProfileImageUrl(u.getMedia().getFileKey()))
                .orElse(null);
    }
}
