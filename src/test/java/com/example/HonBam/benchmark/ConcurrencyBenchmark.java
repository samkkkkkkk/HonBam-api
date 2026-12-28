package com.example.HonBam.benchmark;

import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.auth.entity.RefreshToken;
import com.example.HonBam.auth.repository.RefreshTokenRepository;
import com.example.HonBam.auth.service.AuthService;
import com.example.HonBam.chatapi.dto.WsTicket;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.interceptor.StompAuthInterceptor;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.snsapi.service.FollowService;
import com.example.HonBam.snsapi.service.LikeService;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static com.example.HonBam.benchmark.BenchmarkSupport.race;

/**
 * 동시 요청 정합성 측정. 20개 요청을 동시에 시작하는 라운드를 반복하고, 라운드마다 지켜야 할 조건이 깨졌는지 센다.
 */
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = "true")
public class ConcurrencyBenchmark extends TestContainerConfig {

    private static final int CONCURRENCY = 20;

    @Autowired
    ApplicationContext context;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    AuthService authService;
    @Autowired
    TokenProvider tokenProvider;
    @Autowired
    RefreshTokenRepository refreshTokenRepository;
    @Autowired
    RedisTemplate<String, Object> redisTemplate;
    @Autowired
    RedisTemplate<String, WsTicket> wsTicketRedisTemplate;
    @Autowired
    StompAuthInterceptor stompAuthInterceptor;
    @Autowired
    LikeService likeService;
    @Autowired
    FollowService followService;
    @Autowired
    PostRepository postRepository;

    /** 같은 Refresh Token을 동시에 쓰면 정확히 1건만 성공해야 한다. */
    @Test
    void refreshSameToken() throws Exception {
        Tally tally = new Tally("refresh_same_token");
        for (int round = 0; round < 50; round++) {
            String token = issueRefreshToken(fixture.createUsers(1).get(0));
            Map<String, Integer> outcomes = race(CONCURRENCY, i -> authService.refreshToken(token));
            tally.add(outcomes, outcomes.getOrDefault("success", 0) != 1);
        }
        tally.write();
    }

    /** 서로 다른 사용자의 재발급은 모두 성공해야 한다. 기존 토큰 5,000건이 쌓인 상태에서 측정한다. */
    @Test
    void refreshDifferentUsers() throws Exception {
        if ("true".equals(System.getenv("BENCH_TOKEN_INDEX"))) {
            jdbc.execute("CREATE INDEX idx_refresh_token_hash ON refresh_token (token_hash)");
        }
        BenchmarkSupport.createSequence(jdbc);
        jdbc.update("INSERT INTO refresh_token (id, user_id, token_hash, revoked, created_at, expired_at) "
                + "SELECT UUID(), 'bench', SHA2(CONCAT('bench', n), 256), true, NOW(), NOW() FROM bench_seq WHERE n <= 5000");
        List<User> users = fixture.createUsers(CONCURRENCY);
        Tally tally = new Tally("refresh_different_users");
        for (int round = 0; round < 30; round++) {
            List<String> tokens = new ArrayList<>();
            for (User user : users) {
                tokens.add(issueRefreshToken(user));
            }
            long begin = System.nanoTime();
            Map<String, Integer> outcomes = race(CONCURRENCY, i -> authService.refreshToken(tokens.get(i)));
            tally.roundMillis.add((System.nanoTime() - begin) / 1e6);
            tally.add(outcomes, outcomes.getOrDefault("success", 0) != CONCURRENCY);
        }
        tally.write();
    }

    /** 1회용 티켓으로 동시에 CONNECT하면 정확히 1건만 통과해야 한다. */
    @Test
    void ticketReuse() throws Exception {
        Tally tally = new Tally("ws_ticket_reuse");
        for (int round = 0; round < 500; round++) {
            String ticket = UUID.randomUUID().toString();
            wsTicketRedisTemplate.opsForValue().set("ws:ticket:" + ticket,
                    new WsTicket(ticket, "bench-user", Instant.now().plusSeconds(30)), Duration.ofSeconds(30));
            Map<String, Integer> outcomes = race(CONCURRENCY, i -> stompAuthInterceptor.preSend(connect(ticket), null));
            tally.add(outcomes, outcomes.getOrDefault("success", 0) != 1);
        }
        tally.write();
    }

    /** 같은 사용자의 동시 좋아요·취소: 오류 없이 좋아요 수와 실제 행 수가 같아야 하고, 알림은 1건이어야 한다. */
    @Test
    void likeSameUser() throws Exception {
        Tally like = new Tally("like_same_user");
        Tally unlike = new Tally("unlike_same_user");
        User author = fixture.createUsers(1).get(0);
        String userId = fixture.createUsers(1).get(0).getId();
        for (int round = 0; round < 50; round++) {
            Long postId = createPost(author);
            like.add(race(CONCURRENCY, i -> run(() -> likeService.addLike(userId, postId))), likeMismatch(postId, 1));
            unlike.add(race(CONCURRENCY, i -> run(() -> likeService.removeLike(userId, postId))), likeMismatch(postId, 0));
        }
        BenchmarkSupport.awaitAsyncWork(context);
        like.notifications = notifications(author);
        like.write();
        unlike.write();
    }

    /** 서로 다른 사용자의 동시 좋아요는 모두 반영되어야 한다. */
    @Test
    void likeDifferentUsers() throws Exception {
        Tally tally = new Tally("like_different_users");
        User author = fixture.createUsers(1).get(0);
        List<User> users = fixture.createUsers(CONCURRENCY);
        for (int round = 0; round < 50; round++) {
            Long postId = createPost(author);
            tally.add(race(CONCURRENCY, i -> run(() -> likeService.addLike(users.get(i).getId(), postId))),
                    likeMismatch(postId, CONCURRENCY));
        }
        BenchmarkSupport.awaitAsyncWork(context);
        tally.notifications = notifications(author);
        tally.write();
    }

    /** 같은 팔로우를 동시에 요청해도 오류 없이 1건만 저장되고, 알림도 1건이어야 한다. */
    @Test
    void followSameUser() throws Exception {
        Tally tally = new Tally("follow_same_user");
        User target = fixture.createUsers(1).get(0);
        for (int round = 0; round < 50; round++) {
            String userId = fixture.createUsers(1).get(0).getId();
            Map<String, Integer> outcomes = race(CONCURRENCY, i -> run(() -> followService.follow(userId, target.getId())));
            Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM sns_follow WHERE follower_id = ?", Integer.class, userId);
            tally.add(outcomes, rows != 1);
        }
        BenchmarkSupport.awaitAsyncWork(context);
        tally.notifications = notifications(target);
        tally.write();
    }

    private String issueRefreshToken(User user) {
        String token = tokenProvider.createRefreshToken(user);
        String hash = tokenProvider.hashRefreshToken(token);
        refreshTokenRepository.save(RefreshToken.builder()
                .userId(user.getId())
                .tokenHash(hash)
                .revoked(false)
                .expiredAt(LocalDateTime.now().plusDays(14))
                .build());
        redisTemplate.opsForValue().set("refresh:" + hash, user.getId(), Duration.ofDays(14));
        return token;
    }

    private Message<byte[]> connect(String ticket) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.addNativeHeader("ticket", ticket);
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Long createPost(User author) {
        return postRepository.save(Post.builder().authorId(author.getId()).content("bench").build()).getId();
    }

    private boolean likeMismatch(Long postId, int expected) {
        Integer count = jdbc.queryForObject("SELECT like_count FROM sns_post WHERE id = ?", Integer.class, postId);
        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM sns_post_like WHERE post_id = ?", Integer.class, postId);
        return count != expected || rows != expected;
    }

    private Integer notifications(User receiver) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE receiver_id = ?", Integer.class, receiver.getId());
    }

    private static Object run(Runnable task) {
        task.run();
        return null;
    }

    private static class Tally {
        final String scenario;
        final Map<String, Integer> outcomes = new TreeMap<>();
        final List<Double> roundMillis = new ArrayList<>();
        int rounds;
        int violations;
        int maxSuccess;
        Integer notifications;

        Tally(String scenario) {
            this.scenario = scenario;
        }

        void add(Map<String, Integer> round, boolean violated) {
            rounds++;
            violations += violated ? 1 : 0;
            maxSuccess = Math.max(maxSuccess, round.getOrDefault("success", 0));
            round.forEach((k, v) -> outcomes.merge(k, v, Integer::sum));
        }

        void write() {
            long[] sorted = roundMillis.stream().mapToLong(ms -> (long) (ms * 1e6)).sorted().toArray();
            BenchmarkSupport.append("concurrency.csv",
                    "label,scenario,rounds,concurrency,violated_rounds,max_success_per_round,notifications,round_ms_median,outcomes",
                    String.format("%s,%s,%d,%d,%d,%d,%s,%s,%s", BenchmarkSupport.LABEL, scenario, rounds, CONCURRENCY,
                            violations, maxSuccess, notifications == null ? "" : notifications,
                            sorted.length == 0 ? "" : String.format("%.1f", BenchmarkSupport.percentile(sorted, 0.5)),
                            outcomes.toString().replace(',', ';')));
        }
    }
}
