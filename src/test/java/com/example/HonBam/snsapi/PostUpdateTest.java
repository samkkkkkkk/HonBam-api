package com.example.HonBam.snsapi;

import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.dto.request.CommentCreateRequestDTO;
import com.example.HonBam.snsapi.dto.request.PostCreateRequestDTO;
import com.example.HonBam.snsapi.dto.request.PostUpdateRequestDTO;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostLikeRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.snsapi.service.CommentService;
import com.example.HonBam.snsapi.service.LikeService;
import com.example.HonBam.snsapi.service.PostService;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/** 글을 수정하는 동안 달린 댓글과 좋아요가 개수에서 빠지던 문제의 회귀 테스트. */
class PostUpdateTest extends TestContainerConfig {

    @MockBean
    S3Client s3Client;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    PostService postService;
    @Autowired
    CommentService commentService;
    @Autowired
    LikeService likeService;
    @Autowired
    PostRepository postRepository;
    @Autowired
    CommentRepository commentRepository;
    @Autowired
    PostLikeRepository postLikeRepository;
    @Autowired
    MediaRepository mediaRepository;
    @Autowired
    JdbcTemplate jdbcTemplate;
    @Autowired
    PlatformTransactionManager transactionManager;

    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private List<User> users;
    private User author;
    private Long postId;

    @BeforeEach
    void setUp() {
        users = fixture.createUsers(4);
        author = users.get(0);
        postId = postService.createPost(author.getId(),
                PostCreateRequestDTO.builder().content("수정 전").build()).getPostId();
    }

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("글을 수정하는 동안 달린 댓글과 좋아요도 개수에 남는다")
    void keepsCountsChangedDuringUpdate() throws Exception {
        Future<?> reaction = new TransactionTemplate(transactionManager).execute(status -> {
            update("수정 후", null);
            // 수정을 저장하기 전에 다른 사용자가 댓글과 좋아요를 남긴다
            Future<?> future = executor.submit(() -> {
                comment(users.get(1));
                likeService.addLike(users.get(1).getId(), postId);
            });
            waitBriefly(future);
            return future;
        });
        reaction.get(10, TimeUnit.SECONDS);

        assertCounts(1, 1);
        assertThat(findPost().getContent()).isEqualTo("수정 후");
    }

    @Test
    @DisplayName("수정, 댓글, 좋아요를 동시에 반복해도 개수가 실제와 같다")
    void keepsCountsUnderConcurrency() throws Exception {
        for (int round = 1; round <= 10; round++) {
            String content = round + "번째 수정";
            List<Callable<?>> requests = new ArrayList<>();
            requests.add(() -> update(content, null));
            requests.add(() -> update(content, null));
            boolean like = round % 2 == 1;
            for (User user : users) {
                requests.add(() -> comment(user));
                requests.add(() -> {
                    if (like) {
                        likeService.addLike(user.getId(), postId);
                    } else {
                        likeService.removeLike(user.getId(), postId);
                    }
                    return null;
                });
            }
            runTogether(requests);

            assertCounts(round * users.size(), like ? users.size() : 0);
            assertThat(findPost().getContent()).isEqualTo(content);
        }
    }

    @Test
    @DisplayName("같은 글을 동시에 수정해도 첨부 파일이 중복되거나 실패하지 않는다")
    void keepsMediaOnce() throws Exception {
        Long mediaId = mediaRepository.save(Media.builder()
                .uploaderId(author.getId())
                .mediaPurpose(MediaPurpose.POST)
                .fileKey("post/" + UUID.randomUUID() + ".png")
                .contentType("image/png")
                .fileSize(1)
                .build()).getId();

        for (int round = 1; round <= 10; round++) {
            runTogether(List.of(
                    () -> update("수정", List.of(mediaId)),
                    () -> update("수정", List.of(mediaId))));

            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM post_media WHERE post_id = ?", Integer.class, postId))
                    .as("%d번째", round).isEqualTo(1);
        }
    }

    private Object update(String content, List<Long> mediaIds) {
        return postService.updatePost(author.getId(), postId,
                PostUpdateRequestDTO.builder().content(content).mediaIds(mediaIds).build());
    }

    private Object comment(User writer) {
        return commentService.createComment(writer.getId(), postId,
                CommentCreateRequestDTO.builder().content("댓글").build());
    }

    private Post findPost() {
        return postRepository.findById(postId).orElseThrow();
    }

    private void assertCounts(int comments, int likes) {
        assertThat(commentRepository.countByPostId(postId)).as("실제 댓글").isEqualTo(comments);
        assertThat(postLikeRepository.countByIdPostId(postId)).as("실제 좋아요").isEqualTo(likes);
        assertThat(findPost().getCommentCount()).as("저장된 댓글 수").isEqualTo(comments);
        assertThat(findPost().getLikeCount()).as("저장된 좋아요 수").isEqualTo(likes);
    }

    private void runTogether(List<Callable<?>> requests) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (Callable<?> request : requests) {
            futures.add(executor.submit(() -> {
                start.await();
                return request.call();
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
    }

    /** 글이 잠겨 있으면 수정이 끝날 때까지 기다리는 것이 정상이므로, 끝나지 않아도 넘어간다. */
    private void waitBriefly(Future<?> future) {
        try {
            future.get(1, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            // 정상
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
