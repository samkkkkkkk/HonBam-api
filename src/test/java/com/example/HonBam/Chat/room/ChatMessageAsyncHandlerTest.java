package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.component.ChatEventBroadcaster;
import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

class ChatMessageAsyncHandlerTest extends TestContainerConfig {

    @MockBean
    ChatEventBroadcaster broadcaster;

    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    ChatRoomRepository chatRoomRepository;
    @Autowired
    ChatTestFixture fixture;

    @Test
    @DisplayName("브로드캐스트가 실패해도 채팅방의 최신 메시지는 갱신된다")
    void updatesLastMessageEvenIfBroadcastFails() throws Exception {
        doThrow(new IllegalStateException("broker down")).when(broadcaster).sendChatMessage(any(), any());
        List<User> users = fixture.createUsers(2);
        ChatRoom room = fixture.createRoom(users);

        chatMessageService.saveMessage(ChatMessageRequest.builder()
                .roomUuid(room.getRoomUuid())
                .messageType(MessageType.TEXT)
                .content("안녕하세요")
                .build(), users.get(0).getId(), users.get(0).getUserName());

        Long savedId = chatMessageRepository.findTopByRoomIdOrderByIdDesc(room.getId())
                .map(ChatMessage::getId)
                .orElseThrow();
        ChatRoom updated = awaitLastMessage(room.getId());

        assertThat(updated.getLastMessageId()).isEqualTo(savedId);
        assertThat(updated.getLastMessage()).isEqualTo("안녕하세요");
    }

    private ChatRoom awaitLastMessage(Long roomId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        ChatRoom room;
        do {
            Thread.sleep(50);
            room = chatRoomRepository.findById(roomId).orElseThrow();
        } while (room.getLastMessageId() == null && System.nanoTime() < deadline);
        return room;
    }
}
