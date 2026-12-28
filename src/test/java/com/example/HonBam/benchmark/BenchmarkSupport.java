package com.example.HonBam.benchmark;

import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/** 벤치마크 공통 기능: 조회 반복 측정, CSV 기록, 대량 데이터 생성용 순번 테이블. */
final class BenchmarkSupport {

    static final String LABEL = System.getenv().getOrDefault("BENCH_LABEL", "current");
    static final Path OUT_DIR = Paths.get(System.getenv().getOrDefault("BENCH_OUT", "build/benchmark"));
    static final int RUNS = 10;

    private BenchmarkSupport() {
    }

    /**
     * 같은 조회를 RUNS회 나눠 반복하고, 전체 표본의 백분위와 실행별 중앙값의 범위(안정성 확인용)를 기록한다.
     * digest는 응답 내용 요약으로, 개선 전후의 응답이 같은지 비교하는 데 쓴다.
     */
    static void measureRead(String scenario, int threads, int requestsPerRun, Supplier<String> call) {
        run(threads, requestsPerRun, call); // 워밍업
        QueryCounter.reset();
        String digest = call.get();
        long queries = QueryCounter.currentThread();

        long[] all = new long[RUNS * requestsPerRun];
        double[] medians = new double[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long[] latencies = run(threads, requestsPerRun, call);
            medians[i] = percentile(latencies, 0.50);
            System.arraycopy(latencies, 0, all, i * requestsPerRun, requestsPerRun);
        }
        Arrays.sort(all);
        Arrays.sort(medians);
        append("read.csv", "label,scenario,threads,samples,queries,p50_ms,p95_ms,run_median_min,run_median_max,digest",
                String.format("%s,%s,%d,%d,%d,%.2f,%.2f,%.2f,%.2f,%s", LABEL, scenario, threads, all.length, queries,
                        percentile(all, 0.50), percentile(all, 0.95), medians[0], medians[RUNS - 1], digest));
    }

    private static long[] run(int threads, int requests, Supplier<String> call) {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Long>> futures = new ArrayList<>(requests);
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    long begin = System.nanoTime();
                    call.get();
                    return System.nanoTime() - begin;
                }));
            }
            long[] latencies = new long[requests];
            for (int i = 0; i < requests; i++) {
                latencies[i] = futures.get(i).get();
            }
            Arrays.sort(latencies);
            return latencies;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            pool.shutdown();
        }
    }

    /**
     * 모든 비동기 작업이 끝날 때까지 기다린다.
     * 알림 리스너(@Async에 풀 이름 없음)는 스레드 풀이 아니라 SimpleAsyncTaskExecutor의 새 스레드에서 실행되므로 따로 확인한다.
     */
    static void awaitAsyncWork(ApplicationContext context) throws InterruptedException {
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

    static String classify(Throwable t) {
        for (Throwable cause = t; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                int code = ((SQLException) cause).getErrorCode();
                return code == 1213 ? "deadlock" : code == 1205 ? "lock_wait_timeout" : "sql_" + code;
            }
        }
        return t.getClass().getSimpleName();
    }

    /** 같은 작업을 동시에 시작해 호출별 결과를 모은다. 성공은 "success", 실패는 예외 종류로 기록한다. */
    static Map<String, Integer> race(int concurrency, IntFunctionWithException<?> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < concurrency; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        task.apply(index);
                        return "success";
                    } catch (Throwable t) {
                        return classify(t);
                    }
                }));
            }
            ready.await();
            start.countDown();
            Map<String, Integer> outcomes = new TreeMap<>();
            for (Future<String> future : futures) {
                outcomes.merge(future.get(), 1, Integer::sum);
            }
            return outcomes;
        } finally {
            pool.shutdown();
        }
    }

    interface IntFunctionWithException<T> {
        T apply(int index) throws Exception;
    }

    static double percentile(long[] sorted, double p) {
        return sorted[(int) Math.ceil(p * sorted.length) - 1] / 1e6;
    }

    static void append(String file, String header, String line) {
        try {
            Files.createDirectories(OUT_DIR);
            Path path = OUT_DIR.resolve(file);
            if (Files.notExists(path)) {
                Files.write(path, List.of(header));
            }
            Files.write(path, List.of(line), StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void explain(JdbcTemplate jdbc, String name, String sql) {
        String plan = String.join("\n", jdbc.queryForList("EXPLAIN ANALYZE " + sql, String.class));
        append("explain.txt", "# EXPLAIN ANALYZE", "\n## [" + LABEL + "] " + name + "\n" + plan);
    }

    /** 1..1,000,000 순번 테이블. INSERT ... SELECT로 대량 데이터를 만들 때 사용한다. */
    static void createSequence(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS bench_seq (n INT PRIMARY KEY)");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM bench_seq", Integer.class) > 0) {
            return;
        }
        String digit = "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9)";
        jdbc.execute("INSERT INTO bench_seq SELECT 1 + a.d + b.d*10 + c.d*100 + d.d*1000 + e.d*10000 + f.d*100000 FROM "
                + digit + " a, " + digit + " b, " + digit + " c, " + digit + " d, " + digit + " e, " + digit + " f");
    }
}
