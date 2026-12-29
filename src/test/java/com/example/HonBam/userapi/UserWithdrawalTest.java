package com.example.HonBam.userapi;

import com.example.HonBam.auth.entity.RefreshToken;
import com.example.HonBam.auth.repository.RefreshTokenRepository;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.service.ChatRoomService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.paymentsapi.entity.PaidInfo;
import com.example.HonBam.paymentsapi.entity.SubscriptionInfo;
import com.example.HonBam.paymentsapi.repository.PaidInfoRepository;
import com.example.HonBam.paymentsapi.repository.SubscriptionInfoRepository;
import com.example.HonBam.snsapi.dto.request.CommentCreateRequestDTO;
import com.example.HonBam.snsapi.dto.request.PostCreateRequestDTO;
import com.example.HonBam.snsapi.dto.response.CommentResponseDTO;
import com.example.HonBam.snsapi.service.CommentService;
import com.example.HonBam.snsapi.service.FollowService;
import com.example.HonBam.snsapi.service.PostService;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.entity.UserProfileMedia;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import com.example.HonBam.userapi.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 회원을 참조하는 행 때문에 탈퇴가 실패하고, 탈퇴한 회원의 댓글이 있으면 댓글 목록이 404가 되던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class UserWithdrawalTest extends TestContainerConfig {

    @Autowired
    UserService userService;
    @Autowired
    UserRepository userRepository;
    @Autowired
    ChatTestFixture fixture;

    @Autowired
    ChatRoomService chatRoomService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    MediaRepository mediaRepository;
    @Autowired
    UserProfileMediaRepository userProfileMediaRepository;
    @Autowired
    PaidInfoRepository paidInfoRepository;
    @Autowired
    SubscriptionInfoRepository subscriptionInfoRepository;
    @Autowired
    FollowService followService;
    @Autowired
    PostService postService;
    @Autowired
    CommentService commentService;
    @Autowired
    RefreshTokenRepository refreshTokenRepository;
    @Autowired
    RedisTemplate<String, Object> redisTemplate;

    private User leaver;
    private User other;

    @BeforeEach
    void setUp() {
        List<User> users = fixture.createUsers(2);
        leaver = users.get(0);
        other = users.get(1);
    }

    @Test
    @DisplayName("채팅을 읽은 적이 있어도 탈퇴할 수 있고, 다른 참여자는 채팅방을 계속 쓴다")
    void withdrawsAfterReadingChat() {
        ChatRoom room = fixture.createRoom(List.of(other, leaver));
        ChatMessage message = chatMessageRepository.save(ChatMessage.builder()
                .room(room).senderId(other.getId()).senderName("상대").messageType(MessageType.TEXT).content("안녕").build());
        chatRoomService.updateLastMessage(room.getRoomUuid(), leaver.getId(), message.getId());

        userService.delete(leaver.getId());

        assertWithdrawn();
        assertThat(chatRoomService.roomList(other.getId()))
                .singleElement().satisfies(r -> assertThat(r.getParticipantCount()).isEqualTo(1));
    }

    @Test
    @DisplayName("프로필 이미지를 등록했어도 탈퇴할 수 있다")
    void withdrawsWithProfileImage() {
        Media media = mediaRepository.save(Media.builder()
                .uploaderId(leaver.getId()).mediaPurpose(MediaPurpose.PROFILE)
                .fileKey("profile/" + UUID.randomUUID()).contentType("image/jpeg").fileSize(1).build());
        userProfileMediaRepository.save(UserProfileMedia.builder().user(leaver).media(media).build());

        userService.delete(leaver.getId());

        assertWithdrawn();
    }

    @Test
    @DisplayName("구독 중이어도 탈퇴할 수 있고, 결제 기록은 회원 연결만 끊어 남긴다")
    void withdrawsKeepingPaymentHistory() {
        String orderId = UUID.randomUUID().toString();
        paidInfoRepository.save(PaidInfo.builder()
                .user(leaver).orderId(orderId).orderName("1개월").amount(10000).method("카드")
                .paymentKey("key").paymentStatus("DONE").requestedAt(LocalDateTime.now()).build());
        subscriptionInfoRepository.save(SubscriptionInfo.builder()
                .user(leaver).dueDate(LocalDateTime.now().plusDays(30)).build());

        userService.delete(leaver.getId());

        assertWithdrawn();
        assertThat(subscriptionInfoRepository.findByUserId(leaver.getId())).isEmpty();
        PaidInfo paid = paidInfoRepository.findByOrderId(orderId).orElseThrow();
        assertThat(paid.getAmount()).isEqualTo(10000);
        assertThat(paid.isOwnedBy(leaver.getId())).isFalse();
    }

    @Test
    @DisplayName("탈퇴하면 상대방의 팔로워·팔로잉 수에서 빠진다")
    void removesFollows() {
        followService.follow(leaver.getId(), other.getId());
        followService.follow(other.getId(), leaver.getId());

        userService.delete(leaver.getId());

        assertThat(followService.getFollowerCount(other.getId())).isZero();
        assertThat(followService.getFollowingCount(other.getId())).isZero();
    }

    @Test
    @DisplayName("탈퇴하면 Refresh Token을 더 쓸 수 없다")
    void revokesRefreshTokens() {
        String hash = UUID.randomUUID().toString();
        refreshTokenRepository.save(RefreshToken.builder().userId(leaver.getId()).tokenHash(hash).build());
        redisTemplate.opsForValue().set("refresh:" + hash, leaver.getId());

        userService.delete(leaver.getId());

        assertThat(redisTemplate.hasKey("refresh:" + hash)).isFalse();
        assertThat(refreshTokenRepository.findAllByUserId(leaver.getId())).allMatch(RefreshToken::isRevoked);
    }

    @Test
    @DisplayName("탈퇴한 회원의 댓글은 이름만 바뀌어 남고, 댓글 목록을 계속 볼 수 있다")
    void keepsCommentsOfWithdrawnUser() {
        Long postId = postService.createPost(other.getId(),
                PostCreateRequestDTO.builder().content("글").build()).getPostId();
        comment(leaver, postId, "탈퇴할 사람의 댓글");
        comment(other, postId, "다른 사람의 댓글");

        userService.delete(leaver.getId());

        List<CommentResponseDTO> comments = commentService.getComments(postId);
        assertThat(comments).extracting(CommentResponseDTO::getContent)
                .containsExactlyInAnyOrder("탈퇴할 사람의 댓글", "다른 사람의 댓글");
        assertThat(comments).filteredOn(c -> c.getAuthorId().equals(leaver.getId()))
                .singleElement().satisfies(c -> {
                    assertThat(c.getAuthorNickname()).isEqualTo("탈퇴한 회원");
                    assertThat(c.getAuthorProfileUrl()).isNull();
                });
    }

    private void comment(User author, Long postId, String content) {
        commentService.createComment(author.getId(), postId,
                CommentCreateRequestDTO.builder().content(content).build());
    }

    private void assertWithdrawn() {
        assertThat(userRepository.existsById(leaver.getId())).isFalse();
    }
}
