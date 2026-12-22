package com.example.HonBam.benchmark;

import com.example.HonBam.chatapi.dto.response.ChatMessageResponseDTO;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 채팅 내역 조회 측정. 참여자 10명인 방에서 메시지 수만 바꿔 가며 같은 크기의 페이지를 조회한다.
 *
 * <p>caught_up은 전원이 최근 100건 안쪽까지 읽은 방, one_never_read는 그중 한 명이 한 번도 읽지 않은 방이다.
 */
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = "true")
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.example.HonBam.benchmark.QueryCounter")
public class ChatReadBenchmark extends TestContainerConfig {

    private static final int PARTICIPANTS = 10;
    private static final int PAGE_SIZE = 30;

    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void history() {
        BenchmarkSupport.createSequence(jdbc);
        for (int messages : new int[]{1_000, 10_000, 100_000}) {
            for (boolean neverRead : new boolean[]{false, true}) {
                List<User> users = fixture.createUsers(PARTICIPANTS);
                ChatRoom room = seedRoom(users, messages, neverRead);
                String viewer = users.get(0).getId();
                Long middle = jdbc.queryForObject(
                        "SELECT MIN(id) + ? FROM chat_message WHERE room_id = ?", Long.class, messages / 2, room.getId());
                String suffix = "_" + messages + (neverRead ? "_one_never_read" : "_caught_up");

                int requests = messages == 100_000 ? 3 : 10;
                BenchmarkSupport.measureRead("latest_page" + suffix, 1, requests,
                        () -> digest(chatMessageService.getMessagesCursor(room.getRoomUuid(), viewer, null, PAGE_SIZE)));
                if (!neverRead) {
                    BenchmarkSupport.measureRead("middle_page" + suffix, 1, requests,
                            () -> digest(chatMessageService.getMessagesCursor(room.getRoomUuid(), viewer, middle, PAGE_SIZE)));
                }
            }
        }
    }

    // 메시지 순서와 안 읽은 인원 수가 같으면 같은 값이 된다. 실행마다 달라지는 ID는 방 안에서의 상대 위치로 바꾼다.
    private String digest(List<ChatMessageResponseDTO> page) {
        long first = page.isEmpty() ? 0 : page.get(0).getId();
        return Integer.toHexString(page.stream()
                .map(m -> (first - m.getId()) + ":" + m.getUnReadUserCount())
                .collect(Collectors.joining("|")).hashCode());
    }

    private ChatRoom seedRoom(List<User> users, int messages, boolean neverRead) {
        ChatRoom room = fixture.createRoom(users);
        String senders = users.stream().map(u -> "'" + u.getId() + "'").collect(Collectors.joining(","));
        jdbc.update("INSERT INTO chat_message (room_id, sender_id, sender_name, message_type, content, timestamp) "
                + "SELECT ?, ELT(1 + MOD(n, ?), " + senders + "), '테스트', 'TEXT', REPEAT('메시지 ', 5), "
                + "TIMESTAMPADD(SECOND, n, '2026-01-01') FROM bench_seq WHERE n <= ? ORDER BY n",
                room.getId(), PARTICIPANTS, messages);
        Long lastId = jdbc.queryForObject("SELECT MAX(id) FROM chat_message WHERE room_id = ?", Long.class, room.getId());
        for (int i = 0; i < users.size(); i++) {
            jdbc.update("UPDATE chat_room_user SET last_read_message_id = ? WHERE room_id = ? AND user_id = ?",
                    neverRead && i == users.size() - 1 ? null : lastId - i * 10L, room.getId(), users.get(i).getId());
        }
        jdbc.queryForList("ANALYZE TABLE chat_message, chat_room_user");
        return room;
    }
}
