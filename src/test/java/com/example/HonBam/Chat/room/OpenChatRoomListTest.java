package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.request.CreateRoomRequest;
import com.example.HonBam.chatapi.dto.response.OpenChatRoomResponseDTO;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import javax.persistence.EntityManagerFactory;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/** 오픈 채팅방 목록 조회. 트랜잭션(OSIV) 없이 호출되어도 동작하고, 방 개수와 상관없이 쿼리가 한 번만 실행되는지 확인한다. */
@ActiveProfiles("test")
class OpenChatRoomListTest extends TestContainerConfig {

    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    EntityManagerFactory entityManagerFactory;

    // 컨테이너를 다른 테스트와 공유하므로, 이 테스트가 만든 방만 검색되도록 이름에 붙인다
    private final String tag = UUID.randomUUID().toString();

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(3);
        createRoom(users.get(0), "A-" + tag, true, List.of());
        createRoom(users.get(0), "B-" + tag, true, List.of(users.get(1).getId(), users.get(2).getId()));
        createRoom(users.get(0), "비공개-" + tag, false, List.of(users.get(1).getId(), users.get(2).getId()));
    }

    @Test
    @DisplayName("키워드에 맞는 공개 채팅방과 참여 인원수를 조회한다")
    void searchesOpenRoomsWithParticipantCount() {
        assertThat(chatRoomService.findOpenRooms(tag))
                .extracting(OpenChatRoomResponseDTO::getName, OpenChatRoomResponseDTO::getParticipantCount,
                        OpenChatRoomResponseDTO::isOpen, OpenChatRoomResponseDTO::isAllowJoinAll)
                .containsExactly(
                        tuple("A-" + tag, 1, true, true),
                        tuple("B-" + tag, 3, true, true));
    }

    @Test
    @DisplayName("키워드가 없거나 공백이면 공개 채팅방 전체를 조회한다")
    void listsAllOpenRoomsWithoutKeyword() {
        for (String keyword : new String[]{null, " "}) {
            List<String> names = chatRoomService.findOpenRooms(keyword).stream()
                    .map(OpenChatRoomResponseDTO::getName)
                    .collect(Collectors.toList());
            assertThat(names).contains("A-" + tag, "B-" + tag).doesNotContain("비공개-" + tag);
        }
    }

    @Test
    @DisplayName("방이 여러 개여도 쿼리는 한 번만 실행된다")
    void executesSingleQuery() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            statistics.clear();
            assertThat(chatRoomService.findOpenRooms(tag)).hasSize(2);
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private void createRoom(User owner, String name, boolean open, List<String> participantIds) {
        chatRoomService.createRoom(owner.getId(), CreateRoomRequest.builder()
                .name(name)
                .open(open)
                .allowJoinAll(open)
                .participantIds(participantIds)
                .build());
    }
}
