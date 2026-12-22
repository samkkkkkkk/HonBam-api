package com.example.HonBam.Chat.room;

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

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** 비동기 후처리는 운영 설정(AsyncConfig)의 스레드 풀을 그대로 사용한다. */
public class ChatPerformanceTest extends TestContainerConfig {

    private static final int WARM_UP = 5;

    @Autowired
    private ChatMessageService chatMessageService;
    @Autowired
    private ChatMessageRepository chatMessageRepository;
    @Autowired
    private ChatRoomRepository chatRoomRepository;
    @Autowired
    private ChatTestFixture fixture;

    @Test
    @DisplayName("채팅 전송 성능 및 정합성 테스트 (동시 요청 100개)")
    void measureChatThroughput() throws InterruptedException {
        // Given
        int requestCount = 100;
        List<User> users = fixture.createUsers(2);
        User sender = users.get(0);
        ChatRoom room = fixture.createRoom(users);

        ChatMessageRequest request = ChatMessageRequest.builder()
                .roomUuid(room.getRoomUuid())
                .content("테스트 메시지입니다.")
                .messageType(MessageType.TEXT)
                .build();

        for (int i = 0; i < WARM_UP; i++) {
            chatMessageService.saveMessage(request, sender.getId(), sender.getUserName());
        }

        ExecutorService executorService = Executors.newFixedThreadPool(32);
        CountDownLatch latch = new CountDownLatch(requestCount);
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();

        // When
        long startTime = System.nanoTime();

        for (int i = 0; i < requestCount; i++) {
            executorService.submit(() -> {
                try {
                    chatMessageService.saveMessage(request, sender.getId(), sender.getUserName());
                } catch (Throwable t) {
                    failures.add(t);
                } finally {
                    latch.countDown();
                }
            });
        }

        boolean completed = latch.await(30, TimeUnit.SECONDS);
        long totalTime = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime);
        executorService.shutdown();

        // Then 1: 저장 경로 성능 (비동기 후처리 시간은 포함하지 않음)
        System.out.println("총 요청 수: " + requestCount);
        System.out.println("총 소요 시간: " + totalTime + "ms");
        System.out.println("초당 처리량(TPS): " + String.format("%.2f", requestCount / (totalTime / 1000.0)));

        assertThat(completed).isTrue();
        assertThat(failures).isEmpty();

        // Then 2: 데이터 정합성
        assertThat(chatMessageRepository.countByRoomId(room.getId())).isEqualTo(requestCount + WARM_UP);
        verifyLastMessageConverges(room.getId());
    }

    // 채팅방 갱신은 커밋 이후 비동기로 처리되므로 따라잡을 때까지 기다린 뒤 검증한다.
    private void verifyLastMessageConverges(Long roomId) throws InterruptedException {
        Long expected = chatMessageRepository.findTopByRoomIdOrderByIdDesc(roomId)
                .map(ChatMessage::getId)
                .orElseThrow();

        Long actual = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            actual = chatRoomRepository.findById(roomId).orElseThrow().getLastMessageId();
            if (expected.equals(actual)) {
                break;
            }
            Thread.sleep(50);
        }
        assertThat(actual).isEqualTo(expected);
    }
}
