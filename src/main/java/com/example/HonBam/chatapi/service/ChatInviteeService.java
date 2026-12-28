package com.example.HonBam.chatapi.service;

import com.example.HonBam.chatapi.dto.response.ChatInviteeResponse;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ChatInviteeService {

    private static final int MAX_FOLLOWINGS = 50;

    private final UserRepository userRepository;
    private final ChatRoomUserRepository chatRoomUserRepository;
    private final UserProfileMediaRepository userProfileMediaRepository;
    private final PresignedUrlService presignedUrlService;

    /**
     * 초대할 사람을 닉네임으로 찾는다. 검색어가 없으면 내가 팔로우하는 사람을 보여 준다.
     *
     * @param roomUuid 기존 방에 초대할 때만 전달한다. 이미 참여 중인 사람을 표시하는 데 쓴다.
     */
    @Transactional(readOnly = true)
    public List<ChatInviteeResponse> findInvitees(String requesterId, String keyword, String roomUuid) {
        Set<String> joinedIds = Set.of();
        if (roomUuid != null) {
            if (!chatRoomUserRepository.existsByRoom_RoomUuidAndUser_Id(roomUuid, requesterId)) {
                throw new ChatRoomAccessException("참여자만 초대 가능");
            }
            joinedIds = chatRoomUserRepository.findUserIdsByRoomUuid(roomUuid);
        }

        List<User> users = keyword == null || keyword.isBlank()
                ? userRepository.findFollowings(requesterId, PageRequest.of(0, MAX_FOLLOWINGS))
                : userRepository.findTop20ByNicknameContainingAndIdNotOrderByNickname(keyword.trim(), requesterId);
        if (users.isEmpty()) {
            return List.of();
        }

        Map<String, String> imageUrls = userProfileMediaRepository
                .findByUser_IdIn(users.stream().map(User::getId).collect(Collectors.toList())).stream()
                .collect(Collectors.toMap(
                        media -> media.getUser().getId(),
                        media -> presignedUrlService.resolveProfileImageUrl(media.getMedia().getFileKey()),
                        (first, second) -> first));

        Set<String> joined = joinedIds;
        return users.stream()
                .map(user -> ChatInviteeResponse.builder()
                        .userId(user.getId())
                        .nickname(user.getNickname())
                        .profileImageUrl(imageUrls.get(user.getId()))
                        .joined(joined.contains(user.getId()))
                        .build())
                .collect(Collectors.toList());
    }
}
