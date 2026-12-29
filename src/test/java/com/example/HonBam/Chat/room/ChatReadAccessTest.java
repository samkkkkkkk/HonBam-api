package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatReadId;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatReadRepository;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 참여자가 아니거나 다른 방의 메시지여도 읽음으로 저장되던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class ChatReadAccessTest extends TestContainerConfig {

    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    ChatReadRepository chatReadRepository;
    @Autowired
    ChatRoomUserRepository chatRoomUserRepository;
    @Autowired
    ChatTestFixture fixture;

    private User sender;
    private User reader;
    private User outsider;
    private ChatRoom room;
    private ChatMessage message;

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(3);
        sender = users.get(0);
        reader = users.get(1);
        outsider = users.get(2);
        room = fixture.createRoom(List.of(sender, reader));
        message = saveMessage(room);
    }

    @Test
    @DisplayName("참여자가 읽으면 읽은 위치가 바뀐다")
    void participantReads() {
        chatRoomService.updateLastMessage(room.getRoomUuid(), reader.getId(), message.getId());

        assertThat(lastReadMessageId(reader)).isEqualTo(message.getId());
        assertThat(isRead(message, reader)).isTrue();
    }

    @Test
    @DisplayName("참여자가 아니면 읽음 처리할 수 없다")
    void nonParticipantCannotRead() {
        assertThatThrownBy(() ->
                chatRoomService.updateLastMessage(room.getRoomUuid(), outsider.getId(), message.getId()))
                .isInstanceOf(ChatRoomAccessException.class);

        assertThat(isRead(message, outsider)).isFalse();
    }

    @Test
    @DisplayName("다른 채팅방의 메시지로는 읽은 위치를 바꿀 수 없다")
    void cannotReadMessageOfAnotherRoom() {
        ChatMessage otherMessage = saveMessage(fixture.createRoom(List.of(sender, outsider)));

        assertThatThrownBy(() ->
                chatRoomService.updateLastMessage(room.getRoomUuid(), reader.getId(), otherMessage.getId()))
                .isInstanceOf(BadRequestException.class);

        assertThat(lastReadMessageId(reader)).isNull();
    }

    private ChatMessage saveMessage(ChatRoom target) {
        return chatMessageRepository.save(ChatMessage.builder()
                .room(target).senderId(sender.getId()).senderName("보낸 사람")
                .messageType(MessageType.TEXT).content("안녕").build());
    }

    private Long lastReadMessageId(User user) {
        return chatRoomUserRepository.findByRoomAndUser_Id(room, user.getId()).orElseThrow().getLastReadMessageId();
    }

    private boolean isRead(ChatMessage target, User user) {
        return chatReadRepository.existsById(new ChatReadId(target.getId(), user.getId()));
    }
}
