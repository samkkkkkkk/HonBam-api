package com.example.HonBam.common;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;

/**
 * 업로드 테스트가 함께 쓰는 S3 호환 서버(MinIO).
 *
 * <p>컨테이너는 처음 쓸 때 한 번만 띄우고, 종료는 Testcontainers(Ryuk)가 처리한다.
 */
public final class MinioServer {

    public static final String BUCKET = "test";
    private static final String ACCESS_KEY = "test-access";
    private static final String SECRET_KEY = "test-secret";
    private static final String REGION = "ap-northeast-2";

    // Docker Hub와 quay.io의 공식 이미지를 받을 수 없어 Chainguard가 빌드한 MinIO를 다이제스트로 고정해 쓴다
    private static final GenericContainer<?> CONTAINER =
            new GenericContainer<>("cgr.dev/chainguard/minio@sha256:bfa661bc333439608b9b8c84e97db9c9129345c03f200de971f75ab80f97f01b")
                    .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
                    .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
                    .withCommand("server", "/data")
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    static {
        CONTAINER.start();
        createBucket();
    }

    private MinioServer() {
    }

    /** 운영에서 S3 호환 저장소를 쓸 때와 같이 aws.s3.* 설정만으로 MinIO에 연결한다. */
    public static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("aws.s3.endpoint", MinioServer::endpoint);
        registry.add("aws.s3.access-key", () -> ACCESS_KEY);
        registry.add("aws.s3.secret-key", () -> SECRET_KEY);
        registry.add("aws.s3.region", () -> REGION);
        registry.add("aws.s3.bucket", () -> BUCKET);
    }

    public static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(9000);
    }

    private static void createBucket() {
        try (S3Client client = S3Client.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(REGION))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(ACCESS_KEY, SECRET_KEY)))
                .forcePathStyle(true)
                .build()) {
            client.createBucket(b -> b.bucket(BUCKET));
        }
    }
}
