package com.example.HonBam.Chat.room;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 채팅방 초대 API. 경로 변수 이름이 맞지 않아 항상 500이 나던 문제의 회귀 테스트이므로 컨트롤러부터 호출한다. */
@ActiveProfiles("test")
class ChatRoomInviteTest extends TestContainerConfig {

    @Autowired
    WebApplicationContext context;
    @Autowired
    ChatRoomUserRepository chatRoomUserRepository;
    @Autowired
    ChatTestFixture fixture;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("참여자가 다른 사용자를 초대하면 채팅방에 추가된다")
    void participantInvitesUser() throws Exception {
        List<User> users = fixture.createUsers(3);
        ChatRoom room = fixture.createRoom(users.subList(0, 2));
        User target = users.get(2);

        invite(users.get(0), room, target).andExpect(status().isOk());

        assertThat(chatRoomUserRepository.existsByRoom_IdAndUser_Id(room.getId(), target.getId())).isTrue();
    }

    @Test
    @DisplayName("참여자가 아니면 초대할 수 없다")
    void nonParticipantCannotInvite() throws Exception {
        List<User> users = fixture.createUsers(4);
        ChatRoom room = fixture.createRoom(users.subList(0, 2));
        User target = users.get(3);

        invite(users.get(2), room, target).andExpect(status().isForbidden());

        assertThat(chatRoomUserRepository.existsByRoom_IdAndUser_Id(room.getId(), target.getId())).isFalse();
    }

    private ResultActions invite(User requester, ChatRoom room, User target) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new TokenUserInfo(requester.getId(), Role.COMMON), null, List.of()));
        return MockMvcBuilders.webAppContextSetup(context).build()
                .perform(post("/api/chat/rooms/{roomUuid}/invite", room.getRoomUuid())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetUserIds\":[\"" + target.getId() + "\"]}"));
    }
}
