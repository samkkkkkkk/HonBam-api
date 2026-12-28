package com.example.HonBam.exception;

import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.paymentsapi.entity.Subscription;
import com.example.HonBam.paymentsapi.repository.SubscriptionRepository;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

import javax.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** 잘못된 입력에 500으로 응답하거나 공백 댓글이 저장되던 문제의 회귀 테스트. */
class InputValidationTest extends TestContainerConfig {

    private static final String TOO_LONG_CONTENT = "가".repeat(20_001);
    private static final String TOO_LONG_NAME = "a".repeat(256);

    @MockBean
    S3Client s3Client;
    @Autowired
    WebApplicationContext context;
    @Autowired
    @Qualifier("springSecurityFilterChain")
    Filter securityFilter;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    PostRepository postRepository;
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    SubscriptionRepository subscriptionRepository;
    @Autowired
    TokenProvider tokenProvider;

    private MockMvc mockMvc;
    private User user;
    private User other;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilter).build();
        List<User> users = fixture.createUsers(2);
        user = users.get(0);
        other = users.get(1);
    }

    @Test
    @DisplayName("비어 있거나 공백뿐이거나 너무 긴 댓글은 저장하지 않는다")
    void rejectsInvalidComment() throws Exception {
        Post post = savePost();
        String path = "/api/sns/posts/" + post.getId() + "/comments";

        for (String body : List.of("{}", content(""), content("  \\n "), content(TOO_LONG_CONTENT))) {
            assertInvalid(post(path), body, "content");
        }

        assertThat(commentRepository.findAll()).noneMatch(c -> c.getPostId().equals(post.getId()));
        assertThat(postRepository.findById(post.getId()).orElseThrow().getCommentCount()).isZero();
    }

    @Test
    @DisplayName("길이 제한에 딱 맞는 댓글과 게시글은 저장한다")
    void acceptsLongestContent() throws Exception {
        String path = "/api/sns/posts/" + savePost().getId() + "/comments";

        for (String longest : List.of("가".repeat(20_000), "😀".repeat(10_000))) {
            assertThat(send(post(path), content(longest)).getStatus()).isEqualTo(200);
            assertThat(send(post("/api/sns/feed"), content(longest)).getStatus()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("비어 있거나 너무 긴 게시글과 비어 있는 첨부 파일 번호는 400을 응답한다")
    void rejectsInvalidPost() throws Exception {
        String nullMedia = "{\"content\":\"내용\",\"mediaIds\":[null]}";
        for (String body : List.of("{}", content(" "), content(TOO_LONG_CONTENT))) {
            assertInvalid(post("/api/sns/feed"), body, "content");
        }
        assertInvalid(post("/api/sns/feed"), nullMedia, "mediaIds[0]");

        String path = "/api/sns/feed/" + savePost().getId();
        assertInvalid(put(path), content(TOO_LONG_CONTENT), "content");
        assertInvalid(put(path), nullMedia, "mediaIds[0]");
    }

    @Test
    @DisplayName("페이지 번호와 개수가 범위를 벗어나면 400을 응답한다")
    void rejectsInvalidPaging() throws Exception {
        for (String path : List.of("/api/sns/feed", "/api/sns/feed/my", "/api/sns/feed/explore",
                "/api/sns/feed/user/" + other.getId())) {
            assertInvalid(get(path + "?page=-1"), null, "page");
            assertInvalid(get(path + "?page=2147483647"), null, "page");
            assertInvalid(get(path + "?size=0"), null, "size");
            assertInvalid(get(path + "?size=101"), null, "size");
            assertInvalid(get(path + "?page=-1&size=0"), null, "page, size");
            assertThat(send(get(path + "?page=1000000&size=100"), null).getStatus()).as(path).isEqualTo(200);
        }
        assertInvalid(get("/api/sns/feed/today-shots?limit=0"), null, "limit");
        assertInvalid(get("/api/sns/feed/today-shots?limit=101"), null, "limit");
        assertThat(send(get("/api/sns/feed/today-shots?limit=100"), null).getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("이전 메시지 조회 개수가 범위를 벗어나면 400을 응답한다")
    void rejectsInvalidMessageSize() throws Exception {
        String path = "/api/chat/messages/cursor?roomUuid=" + createRoom() + "&size=";

        for (int size : new int[]{-1, 0, 101}) {
            assertInvalid(get(path + size), null, "size");
        }
        assertThat(send(get(path + 100), null).getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("채팅방 생성과 초대에 사용자나 이름이 잘못되면 400을 응답한다")
    void rejectsInvalidChatRoomRequest() throws Exception {
        assertInvalid(post("/api/chat/rooms"), "{\"participantIds\":[null]}", "participantIds[0]");
        assertInvalid(post("/api/chat/rooms"),
                "{\"participantIds\":[\"" + other.getId() + "\"],\"name\":\"" + TOO_LONG_NAME + "\"}", "name");

        String invite = "/api/chat/rooms/" + createRoom() + "/invite";
        assertInvalid(post(invite), "{}", "targetUserIds");
        assertInvalid(post(invite), "{\"targetUserIds\":[]}", "targetUserIds");
        assertInvalid(post(invite), "{\"targetUserIds\":[null]}", "targetUserIds[0]");
    }

    @Test
    @DisplayName("업로드 요청에 필요한 값이 없으면 400을 응답한다")
    void rejectsInvalidUpload() throws Exception {
        String withoutName = "{\"contentType\":\"image/jpeg\",\"fileSize\":10,\"mediaPurpose\":\"POST\"}";
        assertInvalid(post("/api/upload/presigned/profile"), withoutName.replace(",\"mediaPurpose\":\"POST\"", ""), "fileName");
        assertInvalid(post("/api/upload/presigned"), "[" + withoutName + "]", "fileName");
        assertInvalid(post("/api/upload/presigned"), "[null]", "requests");
        assertInvalid(post("/api/upload/complete"), "[{}]", "fileKey, purpose");
        assertInvalid(post("/api/upload/complete"), "[null]", "requests");
    }

    @Test
    @DisplayName("결제 정보와 가입 정보가 없거나 너무 길면 400을 응답한다")
    void rejectsInvalidPaymentAndSignUp() throws Exception {
        Long subId = subscriptionRepository.save(
                Subscription.builder().period(1).price(100).orderName("구독권").build()).getSubId();
        assertInvalid(post("/api/tosspay/info"), "{\"subId\":" + subId + ",\"amount\":100}", "method, orderId");
        assertInvalid(post("/api/tosspay/info"), "{\"subId\":" + subId + ",\"amount\":100,\"method\":\"카드\",\"orderId\":\""
                + TOO_LONG_NAME + "\"}", "orderId");

        assertInvalid(post("/api/users"), "{\"email\":\"" + UUID.randomUUID() + "@test.com\",\"password\":\"password1!\","
                + "\"userName\":\"테스트\",\"nickname\":\"" + TOO_LONG_NAME + "\"}", "nickname");
    }

    private Post savePost() {
        return postRepository.save(Post.builder()
                .authorId(user.getId()).content("게시글").likeCount(0).commentCount(0).build());
    }

    private String createRoom() {
        return fixture.createRoom(List.of(user, other)).getRoomUuid();
    }

    private static String content(String value) {
        return "{\"content\":\"" + value + "\"}";
    }

    private void assertInvalid(MockHttpServletRequestBuilder request, String body, String fields) throws Exception {
        MockHttpServletResponse response = send(request, body);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("입력값을 확인해주세요: " + fields);
        assertThat(response.getStatus()).isEqualTo(400);
    }

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, String body) throws Exception {
        request.header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.createAccessToken(user));
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }
}
