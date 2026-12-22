package com.example.HonBam.benchmark;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Hibernate가 실행하는 SQL 수를 스레드별로 센다. 요청 스레드와 비동기 스레드의 쿼리를 구분하기 위해 사용한다. */
public class QueryCounter implements StatementInspector {

    private static final Map<String, LongAdder> COUNTS = new ConcurrentHashMap<>();

    @Override
    public String inspect(String sql) {
        COUNTS.computeIfAbsent(Thread.currentThread().getName(), k -> new LongAdder()).increment();
        return sql;
    }

    static void reset() {
        COUNTS.clear();
    }

    static long currentThread() {
        LongAdder count = COUNTS.get(Thread.currentThread().getName());
        return count == null ? 0 : count.sum();
    }

    static long total() {
        return COUNTS.values().stream().mapToLong(LongAdder::sum).sum();
    }
}
