package com.example.HonBam.upload;

import com.example.HonBam.common.MinioServer;
import com.example.HonBam.config.S3Config;
import com.example.HonBam.upload.storage.ObjectStorage;
import com.example.HonBam.upload.storage.S3StorageAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * S3 구현을 S3 호환 서버(MinIO)에서 확인한다.
 *
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*S3StorageAdapterTest'}
 */
@SpringJUnitConfig({S3Config.class, S3StorageAdapter.class})
class S3StorageAdapterTest extends ObjectStorageContract {

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        MinioServer.registerProperties(registry);
    }

    @Autowired
    ObjectStorage storage;

    @Override
    ObjectStorage storage() {
        return storage;
    }

    @Test
    @DisplayName("권한 오류를 파일이 없는 것으로 처리하지 않는다")
    void reportsAccessError() {
        runner("aws.s3.endpoint=" + MinioServer.endpoint(), "aws.s3.secret-key=wrong").run(context ->
                assertThatThrownBy(() -> context.getBean(ObjectStorage.class).find(key))
                        .isInstanceOfSatisfying(S3Exception.class, e -> assertThat(e.statusCode()).isEqualTo(403)));
    }

    @Test
    @DisplayName("endpoint를 설정하지 않으면 AWS S3 주소를, 설정하면 그 주소를 사용한다")
    void choosesAddressByEndpoint() {
        runner().run(context -> assertThat(context.getBean(ObjectStorage.class).createDownloadUrl(key, EXPIRY))
                .startsWith("https://test.s3.ap-northeast-2.amazonaws.com/" + key + "?"));

        runner("aws.s3.endpoint=https://storage.example.com").run(context ->
                assertThat(context.getBean(ObjectStorage.class).createDownloadUrl(key, EXPIRY))
                        .startsWith("https://storage.example.com/test/" + key + "?"));
    }

    private static ApplicationContextRunner runner(String... properties) {
        return new ApplicationContextRunner()
                .withUserConfiguration(S3Config.class, S3StorageAdapter.class)
                .withPropertyValues("aws.s3.access-key=test-access", "aws.s3.secret-key=test-secret",
                        "aws.s3.region=ap-northeast-2", "aws.s3.bucket=" + MinioServer.BUCKET)
                .withPropertyValues(properties);
    }
}
