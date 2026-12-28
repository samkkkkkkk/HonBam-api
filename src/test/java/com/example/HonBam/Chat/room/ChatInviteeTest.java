package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.response.ChatInviteeResponse;
import com.example.HonBam.chatapi.dto.response.ChatRoomListResponseDTO;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.service.ChatInviteeService;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.snsapi.service.FollowService;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 초대할 사람 찾기와, 초대한 뒤 채팅방 목록에 보이는 이름 · 인원. */
@ActiveProfiles("test")
class ChatInviteeTest extends TestContainerConfig {

    @Autowired
    ChatInviteeService chatInviteeService;
    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    FollowService followService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    ChatTestFixture fixture;

    private String tag; // 다른 테스트가 만든 사용자와 섞이지 않게 닉네임에 붙인다
    private User me;
    private User friend;
    private User stranger;

    @BeforeEach
    void setUp() {
        tag = UUID.randomUUID().toString().substring(0, 8);
        me = createUser("나" + tag);
        friend = createUser("친구" + tag);
        stranger = createUser("타인_" + tag);
    }

    @Test
    @DisplayName("닉네임 일부로 찾고 본인은 제외한다")
    void searchesByNickname() {
        assertThat(ids(chatInviteeService.findInvitees(me.getId(), " " + tag + " ", null)))
                .containsExactlyInAnyOrder(friend.getId(), stranger.getId());
    }

    @Test
    @DisplayName("검색어의 %와 _는 문자 그대로 비교한다")
    void escapesWildcards() {
        assertThat(ids(chatInviteeService.findInvitees(me.getId(), "_" + tag, null)))
                .containsExactly(stranger.getId());
        assertThat(chatInviteeService.findInvitees(me.getId(), "%" + tag, null)).isEmpty();
    }

    @Test
    @DisplayName("검색어가 없으면 내가 팔로우하는 사람만 나온다")
    void showsFollowingsWithoutKeyword() {
        followService.follow(me.getId(), friend.getId());
        followService.follow(stranger.getId(), me.getId());

        assertThat(ids(chatInviteeService.findInvitees(me.getId(), "", null))).containsExactly(friend.getId());
    }

    @Test
    @DisplayName("기존 방에 초대할 때는 참여 중인 사람을 표시하고, 참여자가 아니면 거부한다")
    void marksJoinedUsers() {
        ChatRoom room = fixture.createRoom(List.of(me, friend));

        assertThat(chatInviteeService.findInvitees(me.getId(), tag, room.getRoomUuid()))
                .filteredOn(ChatInviteeResponse::isJoined)
                .extracting(ChatInviteeResponse::getUserId).containsExactly(friend.getId());
        assertThatThrownBy(() -> chatInviteeService.findInvitees(stranger.getId(), tag, room.getRoomUuid()))
                .isInstanceOf(ChatRoomAccessException.class);
    }

    @Test
    @DisplayName("1:1 방은 상대방 닉네임으로 보이고, 초대하면 그룹방이 되어 참여자 이름과 인원이 바뀐다")
    void showsRoomNameAndCount() {
        String roomUuid = chatRoomService.startDirectChat(me.getId(), friend.getId()).getRoomUuid();
        ChatRoomListResponseDTO direct = room(me, roomUuid);
        assertThat(direct.getName()).isEqualTo(friend.getNickname());
        assertThat(direct.getParticipantCount()).isEqualTo(2);
        assertThat(room(friend, roomUuid).getName()).isEqualTo(me.getNickname());

        chatRoomService.inviteUser(roomUuid, me.getId(), List.of(stranger.getId()));

        ChatRoomListResponseDTO group = room(me, roomUuid);
        assertThat(group.isDirect()).isFalse();
        assertThat(group.getParticipantCount()).isEqualTo(3);
        assertThat(group.getName()).contains(friend.getNickname(), stranger.getNickname());
    }

    private ChatRoomListResponseDTO room(User user, String roomUuid) {
        return chatRoomService.roomList(user.getId()).stream()
                .filter(r -> r.getRoomUuid().equals(roomUuid)).findFirst().orElseThrow();
    }

    private List<String> ids(List<ChatInviteeResponse> invitees) {
        return invitees.stream().map(ChatInviteeResponse::getUserId).collect(java.util.stream.Collectors.toList());
    }

    private User createUser(String nickname) {
        return userRepository.save(User.builder()
                .email(UUID.randomUUID() + "@test.com").password("test").userName("테스트").nickname(nickname)
                .build());
    }
}
