package com.example.HonBam.benchmark;

import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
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
