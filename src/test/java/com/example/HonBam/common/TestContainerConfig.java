package com.example.HonBam.common;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;

/**
 * 통합 테스트의 공통 부모. 로컬 개발 DB 대신 일회용 MySQL 8.0 · Redis 컨테이너를 사용한다.
 *
 * <p>컨테이너는 JVM당 한 번만 띄워 모든 테스트 클래스가 공유하고, 종료는 Testcontainers(Ryuk)가 처리한다.
 * 데이터도 클래스 사이에 공유되므로, 각 테스트는 자신이 만든 데이터만 조회하거나 시작 전에 정리해야 한다.
 */
@SpringBootTest
public abstract class TestContainerConfig {

    protected static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.0")
                    .withDatabaseName("honbam_test")
                    .withUsername("test")
                    .withPassword("test")
                    .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_general_ci");

    protected static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:latest").withExposedPorts(6379);

    static {
        MYSQL.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void registerContainerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }
}
