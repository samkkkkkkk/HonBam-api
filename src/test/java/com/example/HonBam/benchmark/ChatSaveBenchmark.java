package com.example.HonBam.benchmark;

import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.TestPropertySource;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.example.HonBam.benchmark.BenchmarkSupport.LABEL;
import static com.example.HonBam.benchmark.BenchmarkSupport.RUNS;
import static com.example.HonBam.benchmark.BenchmarkSupport.append;
import static com.example.HonBam.benchmark.BenchmarkSupport.percentile;

/**
 * 채팅 메시지 저장 경로의 성공률 · 응답 시간 · 쿼리 수 측정.
 *
 * <p>과거 커밋에도 그대로 복사해 실행할 수 있도록, 모든 버전에 공통으로 있는 API만 사용한다.
 * 실행 방법과 결과는 docs/benchmark/README.md 참고.
 */
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.example.HonBam.benchmark.QueryCounter")
public class ChatSaveBenchmark extends TestContainerConfig {

    private static final int THREADS = 20;
    private static final int[] PARTICIPANTS = {2, 10, 50};

    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    ChatRoomRepository chatRoomRepository;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    ApplicationContext context;

    @Test
    @Order(1)
    void successRate() throws Exception {
        warmUp();
        for (int run = 1; run <= RUNS; run++) {
            write("success", run, 2, THREADS, 100, execute(2, THREADS, 100));
        }
    }

    @Test
    @Order(2)
    void latency() throws Exception {
        warmUp();
        for (int participants : PARTICIPANTS) {
            for (int threads : new int[]{1, THREADS}) {
                int requests = threads == 1 ? 100 : 400;
                execute(participants, threads, requests); // 조건별 워밍업 1회
                for (int run = 1; run <= RUNS; run++) {
                    write("latency", run, participants, threads, requests, execute(participants, threads, requests));
                }
            }
        }
    }

    @Test
    @Order(3)
    void queryCount() throws Exception {
        for (int participants : PARTICIPANTS) {
            List<User> users = fixture.createUsers(participants);
            ChatRoom room = fixture.createRoom(users);
            save(room, users.get(0));
            awaitAsyncWork();

            QueryCounter.reset();
            save(room, users.get(0));
            long requestPath = QueryCounter.currentThread();
            awaitAsyncWork();
            append("queries.csv", "label,participants,request_path,total",
                    String.format("%s,%d,%d,%d", LABEL, participants, requestPath, QueryCounter.total()));
        }
    }

    private void warmUp() throws Exception {
        for (int i = 0; i < 3; i++) {
            execute(2, THREADS, 300);
        }
    }

    private Result execute(int participants, int threads, int requests) throws Exception {
        List<User> users = fixture.createUsers(participants);
        ChatRoom room = fixture.createRoom(users);
        User sender = users.get(0);

        long[] latencies = new long[requests];
        Map<String, Integer> errors = new TreeMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(requests);

        for (int i = 0; i < requests; i++) {
            int index = i;
            pool.submit(() -> {
                try {
                    start.await();
                    long begin = System.nanoTime();
                    try {
                        save(room, sender);
                    } finally {
                        latencies[index] = System.nanoTime() - begin;
                    }
                } catch (Throwable t) {
                    synchronized (errors) {
                        errors.merge(classify(t), 1, Integer::sum);
                    }
                } finally {
                    done.countDown();
                }
            });
        }

        long begin = System.nanoTime();
        start.countDown();
        done.await();
        long requestNanos = System.nanoTime() - begin;
        awaitAsyncWork();
        long totalNanos = System.nanoTime() - begin;
        pool.shutdown();

        Result result = new Result();
        result.saved = chatMessageRepository.countByRoomId(room.getId());
        result.errors = errors;
        result.requestMs = requestNanos / 1e6;
        result.totalMs = totalNanos / 1e6;
        Arrays.sort(latencies);
        result.p50 = percentile(latencies, 0.50);
        result.p95 = percentile(latencies, 0.95);
        result.p99 = percentile(latencies, 0.99);
        Long lastMessageId = chatRoomRepository.findById(room.getId()).orElseThrow().getLastMessageId();
        Long maxMessageId = maxId(room);
        result.lastMessageMatches = maxMessageId == null ? lastMessageId == null : maxMessageId.equals(lastMessageId);
        return result;
    }

    private Long maxId(ChatRoom room) {
        return chatMessageRepository.findByRoomId(room.getId()).stream()
                .map(ChatMessage::getId)
                .max(Long::compare)
                .orElse(null);
    }

    private void save(ChatRoom room, User sender) {
        chatMessageService.saveMessage(ChatMessageRequest.builder()
                .roomUuid(room.getRoomUuid())
                .messageType(MessageType.TEXT)
                .content("benchmark")
                .build(), sender.getId(), sender.getUserName());
    }

    /**
     * 모든 비동기 작업이 끝날 때까지 기다린다.
     * 알림 리스너(@Async에 풀 이름 없음)는 스레드 풀이 아니라 SimpleAsyncTaskExecutor의 새 스레드에서 실행되므로 따로 확인한다.
     */
    private void awaitAsyncWork() throws InterruptedException {
        int idleChecks = 0;
        while (idleChecks < 5) {
            boolean idle = context.getBeansOfType(ThreadPoolTaskExecutor.class).values().stream()
                    .allMatch(e -> e.getActiveCount() == 0 && e.getThreadPoolExecutor().getQueue().isEmpty())
                    && !hasUnpooledAsyncThread();
            idleChecks = idle ? idleChecks + 1 : 0;
            Thread.sleep(1);
        }
    }

    private static boolean hasUnpooledAsyncThread() {
        Thread[] threads = new Thread[Thread.activeCount() * 2 + 16];
        int count = Thread.enumerate(threads);
        for (int i = 0; i < count; i++) {
            if (threads[i].getName().startsWith("SimpleAsyncTaskExecutor-")) {
                return true;
            }
        }
        return false;
    }

    private static String classify(Throwable t) {
        for (Throwable cause = t; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                int code = ((SQLException) cause).getErrorCode();
                return code == 1213 ? "deadlock" : code == 1205 ? "lock_wait_timeout" : "sql_" + code;
            }
        }
        return t.getClass().getSimpleName();
    }

    private static void write(String scenario, int run, int participants, int threads, int requests, Result r) {
        append("chat-save.csv",
                "label,scenario,participants,threads,requests,run,saved,request_ms,total_ms,p50_ms,p95_ms,p99_ms,last_message_matches,errors",
                String.format("%s,%s,%d,%d,%d,%d,%d,%.1f,%.1f,%.2f,%.2f,%.2f,%s,%s", LABEL, scenario, participants, threads,
                        requests, run, r.saved, r.requestMs, r.totalMs, r.p50, r.p95, r.p99, r.lastMessageMatches,
                        r.errors.toString().replace(',', ';')));
    }

    private static class Result {
        long saved;
        Map<String, Integer> errors;
        double requestMs;
        double totalMs;
        double p50;
        double p95;
        double p99;
        boolean lastMessageMatches;
    }
}
