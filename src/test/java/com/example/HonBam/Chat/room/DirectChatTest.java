package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.request.CreateRoomRequest;
import com.example.HonBam.chatapi.dto.response.ChatRoomResponse;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 1:1 채팅 시작. 두 사람이 함께 있는 그룹 · 오픈 채팅방을 1:1 방으로 찾던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class DirectChatTest extends TestContainerConfig {

    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatTestFixture fixture;

    private String userA;
    private String userB;
    private String userC;

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(3);
        userA = users.get(0).getId();
        userB = users.get(1).getId();
        userC = users.get(2).getId();
    }

    @Test
    @DisplayName("함께 있는 그룹방이 하나 있어도 그 방이 아니라 새 1:1 방을 연다")
    void opensNewRoomInsteadOfGroupRoom() {
        String groupRoom = createRoom("그룹", false, userB, userC).getRoomUuid();

        ChatRoomResponse direct = chatRoomService.startDirectChat(userA, userB);

        assertThat(direct.getRoomUuid()).isNotEqualTo(groupRoom);
        assertThat(direct.isDirect()).isTrue();
    }

    @Test
    @DisplayName("함께 있는 그룹 · 오픈 채팅방이 여러 개여도 1:1 채팅을 시작할 수 있다")
    void startsWhenUsersShareManyRooms() {
        createRoom("그룹", false, userB, userC);
        createRoom("오픈1", true, userB);
        createRoom("오픈2", true, userB);

        assertThat(chatRoomService.startDirectChat(userA, userB).isDirect()).isTrue();
    }

    @Test
    @DisplayName("이미 1:1 방이 있으면 누가 시작하든 같은 방을 반환한다")
    void returnsExistingDirectRoom() {
        String created = chatRoomService.startDirectChat(userA, userB).getRoomUuid();

        assertThat(chatRoomService.startDirectChat(userA, userB).getRoomUuid()).isEqualTo(created);
        assertThat(chatRoomService.startDirectChat(userB, userA).getRoomUuid()).isEqualTo(created);
        // 채팅방 생성 API로 만들어도 같은 방을 공유한다
        assertThat(createRoom(null, false, userB).getRoomUuid()).isEqualTo(created);
    }

    @Test
    @DisplayName("두 사람이 동시에 시작해도 1:1 방은 하나만 생긴다")
    void createsSingleRoomConcurrently() throws Exception {
        int requests = 10;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                boolean fromA = i % 2 == 0;
                futures.add(executor.submit(() -> {
                    start.await();
                    return chatRoomService.startDirectChat(fromA ? userA : userB, fromA ? userB : userA).getRoomUuid();
                }));
            }
            start.countDown();

            Set<String> rooms = new HashSet<>();
            for (Future<String> future : futures) {
                rooms.add(future.get(30, TimeUnit.SECONDS));
            }
            assertThat(rooms).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("자기 자신과는 1:1 채팅을 시작할 수 없다")
    void rejectsSelfChat() {
        assertThatThrownBy(() -> chatRoomService.startDirectChat(userA, userA))
                .isInstanceOf(ChatRoomAccessException.class);
    }

    private ChatRoomResponse createRoom(String name, boolean open, String... participantIds) {
        return chatRoomService.createRoom(userA, CreateRoomRequest.builder()
                .name(name)
                .open(open)
                .participantIds(List.of(participantIds))
                .build());
    }
}
