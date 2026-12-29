package com.example.HonBam.Chat.room;

import com.example.HonBam.chatapi.dto.WsTicket;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 구독 주소로 직접 보낸 메시지가 서버 검증 없이 채팅방에 전달되던 문제의 회귀 테스트.
 *
 * <p>실제 서버에 웹소켓으로 연결하고 STOMP 프레임을 그대로 보낸다. 클라이언트 라이브러리는 정상 프레임만 만들기 때문이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StompSendAccessTest extends TestContainerConfig {

    @LocalServerPort
    int port;
    @Autowired
    RedisTemplate<String, WsTicket> wsTicketRedisTemplate;
    @Autowired
    SimpMessagingTemplate messagingTemplate;
    @Autowired
    ChatTestFixture fixture;

    private final List<StompConnection> connections = new ArrayList<>();
    private User outsider;
    private ChatRoom room;
    private String roomTopic;
    private StompConnection participant;

    @BeforeEach
    void setUp() throws Exception {
        List<User> users = fixture.createUsers(2);
        outsider = users.get(1);
        room = fixture.createRoom(List.of(users.get(0)));
        roomTopic = "/topic/chat.room." + room.getRoomUuid();

        participant = login(users.get(0));
        participant.send("SUBSCRIBE\nid:sub-0\ndestination:" + roomTopic + "\n\n");
        awaitSubscribed();
    }

    @AfterEach
    void tearDown() {
        connections.forEach(StompConnection::close);
    }

    @Test
    @DisplayName("로그인하지 않은 연결은 채팅방 주소로 직접 보낼 수 없다")
    void anonymousCannotSendToTopic() throws Exception {
        StompConnection anonymous = open();

        anonymous.send("SEND\ndestination:" + roomTopic + "\n\nforged");

        assertRejected(anonymous);
    }

    @Test
    @DisplayName("로그인해도 채팅방 주소로 직접 보낼 수 없다")
    void loggedInUserCannotSendToTopic() throws Exception {
        StompConnection loggedIn = login(outsider);

        loggedIn.send("SEND\ndestination:" + roomTopic + "\n\nforged");

        assertRejected(loggedIn);
    }

    @Test
    @DisplayName("서버가 쓰는 MESSAGE 프레임으로도 채팅방 주소에 보낼 수 없다")
    void messageFrameCannotReachTopic() throws Exception {
        StompConnection anonymous = open();

        anonymous.send("MESSAGE\ndestination:" + roomTopic + "\nmessage-id:1\nsubscription:sub-0\n\nforged");

        assertRejected(anonymous);
    }

    @Test
    @DisplayName("로그인하지 않은 연결은 메시지 전송 주소도 쓸 수 없다")
    void anonymousCannotSendToApp() throws Exception {
        StompConnection anonymous = open();

        anonymous.send(chatSendFrame("forged"));

        assertRejected(anonymous);
    }

    @Test
    @DisplayName("참여자가 전송 주소로 보낸 메시지는 채팅방에 전달된다")
    void participantSendsMessage() throws Exception {
        participant.send(chatSendFrame("안녕하세요"));

        assertThat(participant.next(Duration.ofSeconds(5))).startsWith("MESSAGE").contains("안녕하세요");
    }

    /** 채팅방에는 아무것도 오지 않고, 보낸 쪽은 오류를 받는다. */
    private void assertRejected(StompConnection sender) throws Exception {
        assertThat(participant.next(Duration.ofSeconds(1))).as("채팅방에 전달된 메시지").isNull();
        assertThat(sender.next(Duration.ofSeconds(5))).as("보낸 쪽이 받은 응답").startsWith("ERROR");
    }

    private String chatSendFrame(String content) {
        return "SEND\ndestination:/app/chat/send\ncontent-type:application/json\n\n"
                + "{\"roomUuid\":\"" + room.getRoomUuid() + "\",\"messageType\":\"TEXT\",\"content\":\"" + content + "\"}";
    }

    /** 구독 완료 응답이 따로 없으므로, 서버가 보낸 메시지가 도착할 때까지 기다린다. */
    private void awaitSubscribed() throws Exception {
        for (int i = 0; i < 50; i++) {
            messagingTemplate.convertAndSend(roomTopic, "ready");
            if (participant.next(Duration.ofMillis(100)) != null) {
                while (participant.next(Duration.ofMillis(200)) != null) {
                    // 늦게 도착한 확인용 메시지를 비운다
                }
                return;
            }
        }
        throw new AssertionError("채팅방을 구독하지 못했습니다.");
    }

    private StompConnection login(User user) throws Exception {
        String ticket = UUID.randomUUID().toString();
        wsTicketRedisTemplate.opsForValue().set("ws:ticket:" + ticket,
                WsTicket.builder().ticket(ticket).userId(user.getId()).build(), Duration.ofMinutes(1));

        StompConnection connection = open();
        connection.send("CONNECT\naccept-version:1.2\nheart-beat:0,0\nticket:" + ticket + "\n\n");
        assertThat(connection.next(Duration.ofSeconds(5))).startsWith("CONNECTED");
        return connection;
    }

    private StompConnection open() {
        StompConnection connection = new StompConnection(URI.create("ws://localhost:" + port + "/ws-chat/websocket"));
        connections.add(connection);
        return connection;
    }

    private static class StompConnection implements WebSocket.Listener {

        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();
        private final WebSocket socket;

        StompConnection(URI uri) {
            this.socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(uri, this).join();
        }

        void send(String frame) {
            socket.sendText(frame + "\0", true).join();
        }

        String next(Duration timeout) throws InterruptedException {
            return frames.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        void close() {
            socket.abort();
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                frames.add(buffer.toString());
                buffer.setLength(0);
            }
            webSocket.request(1);
            return null;
        }
    }
}
