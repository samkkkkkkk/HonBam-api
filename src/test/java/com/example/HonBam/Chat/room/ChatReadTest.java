package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.component.ChatEventBroadcaster;
import com.example.HonBam.chatapi.dto.ChatReadEvent;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.scheduler.ChatReadFlushScheduler;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** 그룹 채팅의 안 읽은 수가 틀리고, 참여자가 많은 방의 읽음 기록이 저장되지 않던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class ChatReadTest extends TestContainerConfig {

    @MockBean
    ChatEventBroadcaster broadcaster;
    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatReadFlushScheduler flushScheduler;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    RedisTemplate<String, Object> redisTemplate;
    @Autowired
    JdbcTemplate jdbcTemplate;
    @Autowired
    ChatTestFixture fixture;

    private final List<ChatReadEvent> events = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void setUp() {
        doAnswer(invocation -> events.add(invocation.getArgument(1)))
                .when(broadcaster).sendReadUpdate(anyString(), any());
    }

    @Test
    @DisplayName("읽음 알림에 이번에 새로 읽은 범위가 담긴다")
    void sendsNewlyReadRange() {
        List<User> users = fixture.createUsers(3);
        User sender = users.get(0);
        User reader = users.get(1);
        ChatRoom room = fixture.createRoom(users);
        Long first = saveMessage(room, sender);
        read(room, reader, first);
        saveMessage(room, sender);
        Long last = saveMessage(room, sender);

        read(room, reader, last);

        assertThat(events).extracting(ChatReadEvent::getPreviousMessageId).containsExactly(null, first);
        assertThat(events).extracting(ChatReadEvent::getMessageId).containsExactly(first, last);
        verify(broadcaster, times(2)).sendRoomSummaryUpdate(reader.getId(), room.getRoomUuid(), 0L);
    }

    @Test
    @DisplayName("이미 읽은 메시지를 다시 읽으면 알리지 않는다")
    void ignoresAlreadyRead() {
        List<User> users = fixture.createUsers(2);
        ChatRoom room = fixture.createRoom(users);
        Long first = saveMessage(room, users.get(0));
        Long last = saveMessage(room, users.get(0));

        read(room, users.get(1), last);
        read(room, users.get(1), last);
        read(room, users.get(1), first);

        assertThat(events).extracting(ChatReadEvent::getMessageId).containsExactly(last);
    }

    @Test
    @DisplayName("내 메시지까지 읽음 처리하면 그 앞의 상대 메시지도 읽는다")
    void readsUpToOwnMessage() {
        List<User> users = fixture.createUsers(2);
        User reader = users.get(1);
        ChatRoom room = fixture.createRoom(users);
        Long received = saveMessage(room, users.get(0));
        Long own = saveMessage(room, reader);

        read(room, reader, own);
        assertThat(chatMessageRepository.countUnreadMessagesForRoomAndUser(room.getId(), reader.getId())).isZero();
        assertThat(savedReads(room, reader)).containsExactly(received);
        verify(broadcaster).sendRoomSummaryUpdate(reader.getId(), room.getRoomUuid(), 0L);

        // 새로 읽은 상대 메시지가 없으면 알리지 않는다
        read(room, reader, saveMessage(room, reader));
        assertThat(events).extracting(ChatReadEvent::getMessageId).containsExactly(own);
    }

    @Test
    @DisplayName("같은 사람의 읽음 요청이 겹쳐도 같은 메시지를 두 번 알리지 않는다")
    void sendsEachMessageOnceUnderConcurrency() throws Exception {
        List<User> users = fixture.createUsers(2);
        ChatRoom room = fixture.createRoom(users);
        List<Long> messageIds = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            messageIds.add(saveMessage(room, users.get(0)));
        }

        ExecutorService executor = Executors.newFixedThreadPool(messageIds.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (Long messageId : messageIds) {
                futures.add(executor.submit(() -> {
                    start.await();
                    read(room, users.get(1), messageId);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }

        List<Long> notified = new ArrayList<>();
        for (ChatReadEvent event : events) {
            long previous = event.getPreviousMessageId() == null ? 0 : event.getPreviousMessageId();
            messageIds.stream().filter(id -> id > previous && id <= event.getMessageId()).forEach(notified::add);
        }
        assertThat(notified).containsExactlyInAnyOrderElementsOf(messageIds);
        assertThat(savedReads(room, users.get(1))).containsExactlyElementsOf(messageIds);
    }

    @Test
    @DisplayName("읽은 위치를 저장한 뒤에 알린다")
    void notifiesAfterCommit() {
        List<User> users = fixture.createUsers(2);
        ChatRoom room = fixture.createRoom(users);
        Long messageId = saveMessage(room, users.get(0));
        List<Long> seenByOthers = new ArrayList<>();
        // 알림을 받은 다른 연결이 바로 조회하는 상황
        doAnswer(invocation -> seenByOthers.add(CompletableFuture.supplyAsync(() -> jdbcTemplate.queryForObject(
                "SELECT last_read_message_id FROM chat_room_user WHERE room_id = ? AND user_id = ?",
                Long.class, room.getId(), users.get(1).getId())).get()))
                .when(broadcaster).sendReadUpdate(anyString(), any());

        read(room, users.get(1), messageId);

        assertThat(seenByOthers).containsExactly(messageId);
    }

    @Test
    @DisplayName("참여자가 많은 방의 읽음 기록도 저장한다")
    void flushesReadsOfLargeRoom() {
        List<User> users = fixture.createUsers(11);
        User sender = users.get(0);
        User reader = users.get(1);
        ChatRoom room = fixture.createRoom(users);
        Long first = saveMessage(room, sender);
        Long second = saveMessage(room, sender);
        saveMessage(room, reader);

        read(room, reader, second);
        flushScheduler.flushChatReads();
        assertThat(savedReads(room, reader)).containsExactly(first, second);

        Long third = saveMessage(room, sender);
        read(room, reader, third);
        flushScheduler.flushChatReads();
        assertThat(savedReads(room, reader)).containsExactly(first, second, third);
        assertThat(redisTemplate.keys("chat:read:temp:" + room.getId() + ":*")).isEmpty();
    }

    @Test
    @DisplayName("저장할 수 없는 기록이 있어도 나머지를 저장한다")
    void flushesOthersWhenOneFails() {
        List<User> users = fixture.createUsers(11);
        ChatRoom room = fixture.createRoom(users);
        Long messageId = saveMessage(room, users.get(0));
        redisTemplate.opsForSet().add("chat:read:temp:0:broken", "숫자가 아님");
        redisTemplate.opsForSet().add("chat:read:temp:0:deleted-user", messageId.toString());
        try {
            for (User reader : users.subList(1, 11)) {
                read(room, reader, messageId);
            }

            flushScheduler.flushChatReads();

            for (User reader : users.subList(1, 11)) {
                assertThat(savedReads(room, reader)).containsExactly(messageId);
            }
        } finally {
            redisTemplate.delete("chat:read:temp:0:broken");
        }
    }

    private void read(ChatRoom room, User reader, Long messageId) {
        chatRoomService.updateLastMessage(room.getRoomUuid(), reader.getId(), messageId);
    }

    private Long saveMessage(ChatRoom room, User sender) {
        return chatMessageRepository.save(ChatMessage.builder()
                .room(room).senderId(sender.getId()).senderName("보낸 사람")
                .messageType(MessageType.TEXT).content("안녕").build()).getId();
    }

    private List<Long> savedReads(ChatRoom room, User reader) {
        return jdbcTemplate.queryForList(
                "SELECT r.message_id FROM chat_read r JOIN chat_message m ON m.id = r.message_id " +
                        "WHERE m.room_id = ? AND r.user_id = ? ORDER BY r.message_id",
                Long.class, room.getId(), reader.getId());
    }
}
