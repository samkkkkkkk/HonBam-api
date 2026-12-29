package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/** 새 메시지가 와도 채팅방 목록의 마지막 메시지가 바뀌지 않던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class ChatRoomPreviewTest extends TestContainerConfig {

    @MockBean
    SimpMessagingTemplate messagingTemplate;
    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    ChatTestFixture fixture;

    @Test
    @DisplayName("새 메시지가 오면 보낸 사람과 받은 사람 모두에게 마지막 메시지를 보낸다")
    void sendsLastMessageToEveryone() {
        List<User> users = fixture.createUsers(2);
        User sender = users.get(0);
        ChatRoom room = fixture.createRoom(users);

        chatMessageService.saveMessage(ChatMessageRequest.builder()
                .roomUuid(room.getRoomUuid()).messageType(MessageType.TEXT).content("안녕하세요")
                .build(), sender.getId(), sender.getUserName());

        Long messageId = chatMessageRepository.findTopByRoomIdOrderByIdDesc(room.getId())
                .map(ChatMessage::getId).orElseThrow();
        for (User user : users) {
            JsonNode body = awaitSummary(user);
            assertThat(body.get("roomUuid").asText()).isEqualTo(room.getRoomUuid());
            assertThat(body.get("lastMessage").asText()).isEqualTo("안녕하세요");
            assertThat(body.get("lastMessageId").asLong()).isEqualTo(messageId);
            assertThat(body.get("lastMessageTime").asText()).startsWith("20");
        }
        assertThat(awaitSummary(users.get(1)).get("unReadCount").asLong()).isEqualTo(1);
        assertThat(awaitSummary(sender).has("unReadCount")).as("보낸 사람의 안 읽은 수는 바뀌지 않는다").isFalse();
    }

    @Test
    @DisplayName("사진, 영상, 파일 메시지도 목록에 종류를 보여 준다")
    void showsMediaType() {
        List<User> users = fixture.createUsers(1);
        User user = users.get(0);
        ChatRoom room = fixture.createRoom(users);

        assertThat(previewAfter(room, user, MessageType.IMAGE)).isEqualTo("[사진]");
        assertThat(previewAfter(room, user, MessageType.VIDEO)).isEqualTo("[영상]");
        assertThat(previewAfter(room, user, MessageType.FILE)).isEqualTo("[파일]");
    }

    private String previewAfter(ChatRoom room, User user, MessageType type) {
        chatMessageRepository.save(ChatMessage.builder()
                .room(room).senderId(user.getId()).senderName("보낸 사람").messageType(type).build());
        return chatRoomService.roomList(user.getId()).get(0).getLastMessage();
    }

    private JsonNode awaitSummary(User user) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, timeout(5000))
                .convertAndSend(eq("/topic/chat.summary." + user.getId()), payload.capture());
        return objectMapper.valueToTree(payload.getValue()).get("body");
    }
}
