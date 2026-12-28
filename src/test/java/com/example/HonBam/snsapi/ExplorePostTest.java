package com.example.HonBam.snsapi;

import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.dto.request.PostCreateRequestDTO;
import com.example.HonBam.snsapi.dto.response.PostResponseDTO;
import com.example.HonBam.snsapi.service.PostService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** 탐색 목록의 정렬과, 작성자 프로필로 이동할 때 쓰는 authorId가 빠져 있던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class ExplorePostTest extends TestContainerConfig {

    // 컨테이너의 데이터는 다른 테스트와 함께 쓰므로, 다른 글보다 항상 앞에 오는 값을 준다
    private static final int TOP_LIKES = 1_000_000;

    @Autowired
    PostService postService;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    JdbcTemplate jdbcTemplate;

    private String authorId;
    private final List<Long> postIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        authorId = fixture.createUsers(1).get(0).getId();
        for (int i = 0; i < 6; i++) {
            postIds.add(postService.createPost(authorId,
                    PostCreateRequestDTO.builder().content("글 " + i).build()).getPostId());
        }
    }

    @AfterEach
    void tearDown() {
        postIds.forEach(id -> postService.deletePost(authorId, id)); // 항상 앞에 오는 글이 남지 않게 한다
    }

    @Test
    @DisplayName("인기순은 좋아요가 많은 순서, 최신순은 새 글 순서다")
    void sorts() {
        for (int i = 0; i < 6; i++) {
            update(postIds.get(i), TOP_LIKES + 100 - i, "2099-01-0" + (i + 1));
        }

        assertThat(explore("popular", 0, 6)).containsExactlyElementsOf(postIds);
        assertThat(explore("recent", 0, 6)).containsExactlyElementsOf(reversed());
    }

    @Test
    @DisplayName("좋아요 수나 작성 시각이 같아도 페이지를 넘길 때 글이 겹치거나 빠지지 않는다")
    void pagesDoNotOverlap() {
        postIds.forEach(id -> update(id, TOP_LIKES + 1000, "2099-02-01"));

        for (String sort : List.of("popular", "recent")) {
            List<Long> paged = new ArrayList<>();
            for (int page = 0; page < 3; page++) {
                paged.addAll(explore(sort, page, 2));
            }
            assertThat(paged).as(sort).containsExactlyElementsOf(reversed());
        }
    }

    @Test
    @DisplayName("응답에 작성자 ID가 있다")
    void hasAuthorId() {
        assertThat(postService.getMyFeeds(authorId, 0, 10))
                .extracting(PostResponseDTO::getAuthorId).containsOnly(authorId);
    }

    private List<Long> explore(String sort, int page, int size) {
        return postService.getExplorePosts(null, sort, page, size).stream()
                .map(PostResponseDTO::getPostId).collect(Collectors.toList());
    }

    private List<Long> reversed() {
        List<Long> reversed = new ArrayList<>(postIds);
        Collections.reverse(reversed);
        return reversed;
    }

    private void update(Long postId, int likeCount, String createdAt) {
        jdbcTemplate.update("UPDATE sns_post SET like_count = ?, created_at = ? WHERE id = ?",
                likeCount, createdAt, postId);
    }
}
