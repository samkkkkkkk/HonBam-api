package com.example.HonBam.upload;

import com.example.HonBam.config.GcsConfig;
import com.example.HonBam.upload.storage.GcsStorageAdapter;
import com.example.HonBam.upload.storage.ObjectStorage;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.Storage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * GCS 구현을 실제 버킷에서 확인한다. 버킷에 작은 파일을 올리고 끝나면 지우므로 직접 지정했을 때만 실행한다.
 *
 * <p>실행: {@code GCS_TEST_BUCKET=버킷 GCS_TEST_CREDENTIALS=키파일경로 ./gradlew test --tests '*GcsBucketTest'}
 */
@EnabledIfEnvironmentVariable(named = "GCS_TEST_BUCKET", matches = ".+")
@SpringJUnitConfig({GcsConfig.class, GcsStorageAdapter.class})
@TestPropertySource(properties = "storage.provider=gcs") // 빈을 고를 때 필요해 @DynamicPropertySource로는 늦다
class GcsBucketTest extends ObjectStorageContract {

    private static final String BUCKET = System.getenv("GCS_TEST_BUCKET");

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        registry.add("storage.gcs.bucket", () -> BUCKET);
        registry.add("storage.gcs.credentials-path", () -> System.getenv("GCS_TEST_CREDENTIALS"));
    }

    @Autowired
    ObjectStorage storage;
    @Autowired
    Storage gcs;

    @Override
    ObjectStorage storage() {
        return storage;
    }

    @AfterEach
    void deleteUploadedFile() {
        gcs.delete(BlobId.of(BUCKET, key));
    }
}
