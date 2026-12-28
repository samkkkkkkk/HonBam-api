package com.example.HonBam.benchmark;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.HonBam.chatapi.component.ChatEventBroadcaster;
import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.MessageType;
import com.example.HonBam.chatapi.event.ChatMessageAsyncHandler;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * 비동기 큐 포화 측정. 브로드캐스트가 건당 100ms 걸리는 상황을 만들어 chatTaskExecutor(core 10 / max 50 / queue 1000)를
 * 가득 채우고, CallerRunsPolicy로 요청 스레드가 후처리를 떠안았을 때 유실되는 작업이 있는지 확인한다.
 */
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = "true")
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=${BENCH_POOL:50}")
public class ChatOverloadBenchmark extends TestContainerConfig {

    private static final int RUNS = Integer.parseInt(System.getenv().getOrDefault("BENCH_RUNS", "2"));
    private static final int THREADS = 20;
    private static final int PARTICIPANTS = 2;
    private static final int MESSAGES = Integer.parseInt(System.getenv().getOrDefault("BENCH_MESSAGES", "3000"));

    @MockBean
    ChatEventBroadcaster broadcaster;
    @Autowired
    ChatMessageService chatMessageService;
    @Autowired
    ChatMessageRepository chatMessageRepository;
    @Autowired
    ChatRoomRepository chatRoomRepository;
    @Autowired
    ChatTestFixture fixture;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ApplicationContext context;

    /**
     * 스레드와 큐를 DB를 쓰지 않는 작업으로 모두 채워, 요청 20건의 후처리가 전부 거부되는 상황을 만든다.
     * 요청 스레드가 커넥션을 쥔 채 추가 커넥션을 요구하면 풀이 작을 때 서로 기다리다 멈춘다.
     */
    @Test
    void fullQueue() throws Exception {
        List<User> users = fixture.createUsers(PARTICIPANTS);
        ChatRoom room = fixture.createRoom(users);
        ThreadPoolExecutor executor = context.getBean("chatTaskExecutor", ThreadPoolTaskExecutor.class).getThreadPoolExecutor();
        CountDownLatch release = new CountDownLatch(1);
        int capacity = executor.getMaximumPoolSize() + executor.getQueue().remainingCapacity();
        for (int i = 0; i < Math.min(capacity, 2_000); i++) {
            executor.execute(() -> {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        // 막힌 작업은 20초 뒤에 풀어, 후처리가 큐에서 기다리는 구조도 끝까지 실행되게 한다
        Executors.newSingleThreadScheduledExecutor().schedule(release::countDown, 20, TimeUnit.SECONDS);
        long begin = System.nanoTime();
        Map<String, Integer> outcomes = BenchmarkSupport.race(THREADS, i -> {
            chatMessageService.saveMessage(ChatMessageRequest.builder()
                    .roomUuid(room.getRoomUuid())
                    .messageType(MessageType.TEXT)
                    .content("full-queue")
                    .build(), users.get(0).getId(), users.get(0).getUserName());
            return null;
        });
        double requestMs = (System.nanoTime() - begin) / 1e6;
        BenchmarkSupport.awaitAsyncWork(context);

        Long maxId = chatMessageRepository.findTopByRoomIdOrderByIdDesc(room.getId()).map(ChatMessage::getId).orElse(null);
        Long lastId = chatRoomRepository.findById(room.getId()).orElseThrow().getLastMessageId();
        BenchmarkSupport.append("full-queue.csv",
                "label,pool,requests,saved,notifications,last_message_matches,request_ms,outcomes",
                String.format("%s,%s,%d,%d,%d,%s,%.0f,%s", BenchmarkSupport.LABEL,
                        System.getenv().getOrDefault("BENCH_POOL", "50"), THREADS,
                        chatMessageRepository.countByRoomId(room.getId()),
                        jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE receiver_id = ?", Integer.class,
                                users.get(1).getId()),
                        maxId != null && maxId.equals(lastId), requestMs, outcomes.toString().replace(',', ';')));
    }

    @Test
    void overload() throws Exception {
        AtomicInteger callerRuns = new AtomicInteger();
        doAnswer(invocation -> {
            if (!Thread.currentThread().getName().startsWith("chat-async-")) {
                callerRuns.incrementAndGet();
            }
            Thread.sleep(100);
            return null;
        }).when(broadcaster).sendChatMessage(any(), any());

        ListAppender<ILoggingEvent> handlerLog = new ListAppender<>();
        handlerLog.start();
        ((Logger) LoggerFactory.getLogger(ChatMessageAsyncHandler.class)).addAppender(handlerLog);

        for (int run = 1; run <= RUNS; run++) {
            callerRuns.set(0);
            handlerLog.list.clear();
            List<User> users = fixture.createUsers(PARTICIPANTS);
            ChatRoom room = fixture.createRoom(users);

            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            List<Future<Long>> futures = new ArrayList<>();
            long begin = System.nanoTime();
            for (int i = 0; i < MESSAGES; i++) {
                futures.add(pool.submit(() -> {
                    long start = System.nanoTime();
                    chatMessageService.saveMessage(ChatMessageRequest.builder()
                            .roomUuid(room.getRoomUuid())
                            .messageType(MessageType.TEXT)
                            .content("overload")
                            .build(), users.get(0).getId(), users.get(0).getUserName());
                    return System.nanoTime() - start;
                }));
            }
            Map<String, Integer> requestErrors = new TreeMap<>();
            List<Long> latencies = new ArrayList<>();
            for (Future<Long> future : futures) {
                try {
                    latencies.add(future.get());
                } catch (Exception e) {
                    requestErrors.merge(BenchmarkSupport.classify(e.getCause()), 1, Integer::sum);
                }
            }
            double requestMs = (System.nanoTime() - begin) / 1e6;
            BenchmarkSupport.awaitAsyncWork(context);
            pool.shutdown();

            Map<String, Integer> handlerErrors = new TreeMap<>();
            for (ILoggingEvent event : handlerLog.list) {
                if (event.getLevel() == Level.ERROR && event.getThrowableProxy() != null) {
                    String type = event.getThrowableProxy().getClassName();
                    handlerErrors.merge(type.substring(type.lastIndexOf('.') + 1), 1, Integer::sum);
                }
            }
            Long maxId = chatMessageRepository.findTopByRoomIdOrderByIdDesc(room.getId()).map(ChatMessage::getId).orElse(null);
            Long lastId = chatRoomRepository.findById(room.getId()).orElseThrow().getLastMessageId();
            Integer notifications = jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE receiver_id = ?",
                    Integer.class, users.get(1).getId());
            long[] sorted = latencies.stream().mapToLong(Long::longValue).toArray();
            Arrays.sort(sorted);

            BenchmarkSupport.append("overload.csv",
                    "label,pool,run,messages,saved,caller_runs,last_message_lag,notifications,expected_notifications,p50_ms,p95_ms,max_ms,request_ms,request_errors,handler_errors",
                    String.format("%s,%s,%d,%d,%d,%d,%s,%d,%d,%.1f,%.1f,%.1f,%.0f,%s,%s", BenchmarkSupport.LABEL,
                            System.getenv().getOrDefault("BENCH_POOL", "50"), run, MESSAGES,
                            chatMessageRepository.countByRoomId(room.getId()), callerRuns.get(),
                            maxId == null || lastId == null ? "none" : String.valueOf(maxId - lastId), notifications,
                            MESSAGES * (PARTICIPANTS - 1), BenchmarkSupport.percentile(sorted, 0.5),
                            BenchmarkSupport.percentile(sorted, 0.95), sorted[sorted.length - 1] / 1e6, requestMs,
                            requestErrors.toString().replace(',', ';'), handlerErrors.toString().replace(',', ';')));
        }
    }
}
