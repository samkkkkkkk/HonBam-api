package com.example.HonBam.snsapi;

import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.dto.request.CommentCreateRequestDTO;
import com.example.HonBam.snsapi.dto.request.PostCreateRequestDTO;
import com.example.HonBam.snsapi.entity.Comment;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostLikeRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.snsapi.service.CommentService;
import com.example.HonBam.snsapi.service.LikeService;
import com.example.HonBam.snsapi.service.PostService;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

import javax.servlet.Filter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

/** 댓글이나 글을 삭제하면 대댓글과 댓글이 남고 댓글 수가 맞지 않던 문제의 회귀 테스트. */
class CommentDeletionTest extends TestContainerConfig {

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
    TokenProvider tokenProvider;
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

    private MockMvc mockMvc;
    private User author;
    private User other;
    private Long postId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).addFilters(securityFilter).build();
        List<User> users = fixture.createUsers(2);
        author = users.get(0);
        other = users.get(1);
        postId = createPost();
    }

    @Test
    @DisplayName("대댓글이 있는 댓글을 삭제하면 대댓글도 삭제하고 댓글 수를 맞춘다")
    void deletesReplies() throws Exception {
        Long parent = comment(author, null);
        comment(other, parent);
        comment(author, parent);
        Long remaining = comment(other, null);
        Long remainingReply = comment(author, remaining);
        assertThat(commentCount()).isEqualTo(5);

        assertThat(deleteComment(postId, parent)).isEqualTo(200);

        assertThat(commentIds()).containsExactly(remaining, remainingReply);
        assertThat(commentCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("대댓글을 삭제하면 원래 댓글은 남는다")
    void keepsParent() throws Exception {
        Long parent = comment(other, null);
        Long reply = comment(author, parent);

        assertThat(deleteComment(postId, reply)).isEqualTo(200);

        assertThat(commentIds()).containsExactly(parent);
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("글을 삭제하면 그 글의 댓글과 좋아요도 삭제한다")
    void deletesCommentsAndLikesOfPost() throws Exception {
        Long parent = comment(author, null);
        comment(other, parent);
        likeService.addLike(author.getId(), postId);
        likeService.addLike(other.getId(), postId);
        Long deletedPostId = postId;
        postId = createPost();
        Long remaining = comment(author, null);
        likeService.addLike(other.getId(), postId);

        assertThat(send("/api/sns/feed/" + deletedPostId)).isEqualTo(200);

        assertThat(postRepository.existsById(deletedPostId)).isFalse();
        assertThat(commentRepository.countByPostId(deletedPostId)).isZero();
        assertThat(postLikeRepository.countByIdPostId(deletedPostId)).isZero();
        assertThat(deleteComment(deletedPostId, parent)).isEqualTo(404);
        assertThat(commentIds()).containsExactly(remaining);
        assertThat(postLikeRepository.countByIdPostId(postId)).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 글의 주소로는 댓글을 삭제할 수 없다")
    void rejectsCommentOfAnotherPost() throws Exception {
        Long commentId = comment(author, null);

        assertThat(deleteComment(createPost(), commentId)).isEqualTo(404);

        assertThat(commentIds()).containsExactly(commentId);
        assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("댓글을 삭제하는 동안 대댓글이 달려도 부모 없는 대댓글이 남지 않는다")
    void leavesNoOrphanReplies() throws Exception {
        int repliers = 4;
        ExecutorService executor = Executors.newFixedThreadPool(repliers + 1);
        try {
            for (int round = 0; round < 10; round++) {
                Long parent = comment(author, null);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> replies = new ArrayList<>();
                for (int i = 0; i < repliers; i++) {
                    replies.add(executor.submit(() -> {
                        start.await();
                        return comment(other, parent);
                    }));
                }
                Future<Integer> deletion = executor.submit(() -> {
                    start.await();
                    return deleteComment(postId, parent);
                });
                start.countDown();

                assertThat(deletion.get()).isEqualTo(200);
                for (Future<?> reply : replies) {
                    try {
                        reply.get();
                    } catch (Exception e) {
                        // 댓글이 먼저 삭제되면 대댓글 등록은 실패한다
                        assertThat(e).hasMessageContaining("댓글이 존재하지 않습니다.");
                    }
                }
                assertThat(commentIds()).as("%d번째", round + 1).isEmpty();
                assertThat(commentCount()).as("%d번째", round + 1).isZero();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private Long createPost() {
        return postService.createPost(author.getId(),
                PostCreateRequestDTO.builder().content("글").build()).getPostId();
    }

    private Long comment(User writer, Long parentId) {
        return commentService.createComment(writer.getId(), postId,
                CommentCreateRequestDTO.builder().content("댓글").parentId(parentId).build()).getId();
    }

    private List<Long> commentIds() {
        List<Long> ids = new ArrayList<>();
        for (Comment comment : commentRepository.findByPostIdOrderByIdAsc(postId)) {
            ids.add(comment.getId());
        }
        return ids;
    }

    private int commentCount() {
        return postRepository.findById(postId).orElseThrow().getCommentCount();
    }

    private int deleteComment(Long targetPostId, Long commentId) throws Exception {
        return send("/api/sns/posts/" + targetPostId + "/comments/" + commentId);
    }

    private int send(String path) throws Exception {
        return mockMvc.perform(delete(path)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenProvider.createAccessToken(author)))
                .andReturn().getResponse().getStatus();
    }
}
