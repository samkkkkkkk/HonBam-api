package com.example.HonBam.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableAsync
public class AsyncConfig {

    @Bean(name = "chatTaskExecutor")
    public Executor chatExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        // 동시에 실행할 스레드 수 (큐에 제한이 없으므로 이 수를 넘지 않음)
        executor.setCorePoolSize(10);

        // 큐 크기를 제한하지 않아 작업이 거부되지 않게 한다.
        // 거부된 작업을 요청 스레드가 실행하면(CallerRunsPolicy) 이미 커밋된 트랜잭션에 참여해 후처리가 실패하고,
        // REQUIRES_NEW로 바꾸면 커넥션을 쥔 채 하나를 더 요구해 커넥션 풀이 고갈될 수 있다. (docs/benchmark 참고)
        executor.setQueueCapacity(Integer.MAX_VALUE);

        // 스레드 이름 접두사
        executor.setThreadNamePrefix("chat-async-");

        // 종료 중에 들어온 작업만 거부되며, 이때 CallerRunsPolicy는 작업을 실행하지 않고 버린다.
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());

        executor.initialize();
        return executor;
    }
}
