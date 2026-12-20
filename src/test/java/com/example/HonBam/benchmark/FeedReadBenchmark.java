package com.example.HonBam.benchmark;

import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.dto.response.PostResponseDTO;
import com.example.HonBam.snsapi.service.PostService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 게시물 목록 조회 측정. 게시물 10만 건(글당 이미지 3장), 작성자 1,000명, 조회자는 100명을 팔로우한다.
 * 최근 글 20개의 작성자가 모두 다르도록 작성자를 순서대로 돌려 가며 배정한다.
 */
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = "true")
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.example.HonBam.benchmark.QueryCounter")
public class FeedReadBenchmark extends TestContainerConfig {

    private static final int POSTS = 100_000;
    private static final int AUTHORS = 1_000;
    private static final int FOLLOWING = 100;
    private static final int PAGE_SIZE = 20;
    private static final String VIEWER = "bench-author-1000";

    @Autowired
    PostService postService;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void feed() {
        seed();
        explainIdQueries();

        measure("feed_following", 1, 20, () -> postService.getFeedPosts(VIEWER, 0, PAGE_SIZE));
        measure("explore_recent", 1, 20, () -> postService.getExplorePosts(VIEWER, "recent", 0, PAGE_SIZE));
        measure("explore_popular", 1, 20, () -> postService.getExplorePosts(VIEWER, "popular", 0, PAGE_SIZE));
        measure("my_posts", 1, 20, () -> postService.getMyFeeds(VIEWER, 0, PAGE_SIZE));
        measure("feed_following", 20, 40, () -> postService.getFeedPosts(VIEWER, 0, PAGE_SIZE));
    }

    private void measure(String scenario, int threads, int requestsPerRun, Supplier<List<PostResponseDTO>> call) {
        BenchmarkSupport.measureRead(scenario, threads, requestsPerRun, () -> digest(call.get()));
    }

    // 글 순서, 이미지 수, 프로필 유무가 같으면 같은 값이 된다. 서명이 포함된 URL은 호출마다 달라지므로 제외한다.
    private String digest(List<PostResponseDTO> posts) {
        return Integer.toHexString(posts.stream()
                .map(p -> p.getPostId() + ":" + p.getMedias().size() + ":" + (p.getAuthorProfileUrl() != null))
                .collect(Collectors.joining("|")).hashCode());
    }

    private void seed() {
        BenchmarkSupport.createSequence(jdbc);
        jdbc.update("INSERT INTO hb_user (id, email, password, user_name, nickname, login_provider, role, subscription_status) "
                + "SELECT CONCAT('bench-author-', n), CONCAT('bench-', n, '@test.com'), 'x', CONCAT('작성자', n), "
                + "CONCAT('작성자', n), 'LOCAL', 'COMMON', 'EXPIRED' FROM bench_seq WHERE n <= ?", AUTHORS);
        jdbc.update("INSERT INTO media (uploader_id, media_purpose, file_key, content_type, file_size, created_at) "
                + "SELECT CONCAT('bench-author-', n), 'PROFILE', CONCAT('bench/profile/', n, '.jpg'), 'image/jpeg', 1000, NOW() "
                + "FROM bench_seq WHERE n <= ?", AUTHORS);
        jdbc.update("INSERT INTO user_profile_media (user_id, media_id, created_at) "
                + "SELECT uploader_id, id, NOW() FROM media WHERE file_key LIKE 'bench/profile/%'");
        jdbc.update("INSERT INTO sns_follow (follower_id, following_id, created_at) "
                + "SELECT ?, CONCAT('bench-author-', n * 10 - 5), NOW() FROM bench_seq WHERE n <= ?", VIEWER, FOLLOWING);
        jdbc.update("INSERT INTO sns_post (author_id, content, like_count, comment_count, created_at, updated_at) "
                + "SELECT CONCAT('bench-author-', 1 + MOD(n, ?)), REPEAT('게시물 본문 ', 10), MOD(n * 7919, 100003), 0, "
                + "TIMESTAMPADD(SECOND, n, '2026-01-01'), NOW() FROM bench_seq WHERE n <= ? ORDER BY n", AUTHORS, POSTS);
        jdbc.update("INSERT INTO media (uploader_id, media_purpose, file_key, content_type, file_size, created_at) "
                + "SELECT 'bench', 'POST', CONCAT('bench/post/', n, '.jpg'), 'image/jpeg', 1000, NOW() "
                + "FROM bench_seq WHERE n <= ? ORDER BY n", POSTS * 3);
        jdbc.update("INSERT INTO post_media (post_id, media_id, sort_order, created_at) "
                + "SELECT p.min_id + FLOOR((s.n - 1) / 3), m.min_id + s.n - 1, MOD(s.n - 1, 3), NOW() FROM bench_seq s "
                + "JOIN (SELECT MIN(id) min_id FROM sns_post) p "
                + "JOIN (SELECT MIN(id) min_id FROM media WHERE file_key LIKE 'bench/post/%') m WHERE s.n <= ?", POSTS * 3);
        for (String table : List.of("hb_user", "media", "user_profile_media", "sns_follow", "sns_post", "post_media")) {
            jdbc.queryForList("ANALYZE TABLE " + table);
        }
    }

    private void explainIdQueries() {
        BenchmarkSupport.explain(jdbc, "팔로잉 피드 ID 조회", "SELECT p.id FROM sns_post p WHERE p.author_id IN "
                + "(SELECT f.following_id FROM sns_follow f WHERE f.follower_id = '" + VIEWER + "') "
                + "ORDER BY p.created_at DESC LIMIT " + PAGE_SIZE);
        BenchmarkSupport.explain(jdbc, "탐색(최신순) ID 조회",
                "SELECT p.id FROM sns_post p ORDER BY p.created_at DESC LIMIT " + PAGE_SIZE);
        BenchmarkSupport.explain(jdbc, "탐색(인기순) ID 조회",
                "SELECT p.id FROM sns_post p ORDER BY p.like_count DESC LIMIT " + PAGE_SIZE);
        BenchmarkSupport.explain(jdbc, "내 게시물 ID 조회", "SELECT p.id FROM sns_post p WHERE p.author_id = '" + VIEWER
                + "' ORDER BY p.created_at DESC LIMIT " + PAGE_SIZE);
    }
}
