package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.request.CreateRoomRequest;
import com.example.HonBam.chatapi.dto.response.ChatRoomResponse;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.ChatRoomUser;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.ChatRoomValidationException;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 한 사람이 같은 방에 두 번 저장되면, 이후 그 방에 입장할 때마다 500이 나던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class ChatRoomParticipantTest extends TestContainerConfig {

    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatRoomRepository chatRoomRepository;
    @Autowired
    ChatRoomUserRepository chatRoomUserRepository;
    @Autowired
    ChatTestFixture fixture;

    private User owner;
    private User member;
    private User target;

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(3);
        owner = users.get(0);
        member = users.get(1);
        target = users.get(2);
    }

    @Test
    @DisplayName("오픈 채팅방에 동시에 여러 번 입장해도 참여자는 한 번만 추가되고, 다시 입장할 수 있다")
    void joinsOnceConcurrently() throws Exception {
        String roomUuid = createRoom("오픈", true).getRoomUuid();

        runConcurrently(i -> () -> chatRoomService.joinRoom(roomUuid, target.getId()));

        assertThat(participantIds(roomUuid)).containsExactlyInAnyOrder(owner.getId(), target.getId());
        assertThat(chatRoomService.joinRoom(roomUuid, target.getId()).getRoomUuid()).isEqualTo(roomUuid);
    }

    @Test
    @DisplayName("두 참여자가 같은 사람을 동시에 초대해도 한 번만 추가된다")
    void invitesOnceConcurrently() throws Exception {
        String roomUuid = fixture.createRoom(List.of(owner, member)).getRoomUuid();

        runConcurrently(i -> () -> {
            String inviter = (i % 2 == 0 ? owner : member).getId();
            chatRoomService.inviteUser(roomUuid, inviter, List.of(target.getId()));
            return null;
        });

        assertThat(participantIds(roomUuid))
                .containsExactlyInAnyOrder(owner.getId(), member.getId(), target.getId());
    }

    @Test
    @DisplayName("채팅방을 만들 때 같은 사람을 두 번 보내면 한 명으로 본다")
    void ignoresRepeatedParticipants() {
        ChatRoomResponse direct = createRoom(null, false, member.getId(), member.getId());
        ChatRoomResponse group = createRoom("그룹", false, member.getId(), target.getId(), member.getId());

        assertThat(direct.isDirect()).isTrue();
        assertThat(participantIds(direct.getRoomUuid())).containsExactlyInAnyOrder(owner.getId(), member.getId());
        assertThat(participantIds(group.getRoomUuid()))
                .containsExactlyInAnyOrder(owner.getId(), member.getId(), target.getId());
    }

    @Test
    @DisplayName("참여자 목록을 보내지 않으면 입력 오류로 안내한다")
    void rejectsMissingParticipants() {
        CreateRoomRequest request = CreateRoomRequest.builder().name("방").build();

        assertThatThrownBy(() -> chatRoomService.createRoom(owner.getId(), request))
                .isInstanceOf(ChatRoomValidationException.class);
    }

    @Test
    @DisplayName("같은 방에 같은 사람을 두 번 저장하는 것은 DB 제약이 막는다")
    void databaseRejectsDuplicate() {
        ChatRoom room = fixture.createRoom(List.of(owner, member));

        assertThatThrownBy(() -> chatRoomUserRepository.save(
                ChatRoomUser.builder().room(room).user(member).build()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private ChatRoomResponse createRoom(String name, boolean open, String... participantIds) {
        return chatRoomService.createRoom(owner.getId(), CreateRoomRequest.builder()
                .name(name).open(open).allowJoinAll(open).participantIds(List.of(participantIds)).build());
    }

    private List<String> participantIds(String roomUuid) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid).orElseThrow();
        return chatRoomUserRepository.findWithUserByRoomId(room.getId()).stream()
                .map(participant -> participant.getUser().getId()).collect(Collectors.toList());
    }

    private interface Request {
        Callable<Object> of(int index);
    }

    private void runConcurrently(Request request) throws Exception {
        int requests = 10;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                Callable<Object> call = request.of(i);
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            for (Future<Object> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
