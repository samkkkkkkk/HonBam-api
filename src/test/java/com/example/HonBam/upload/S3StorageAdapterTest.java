package com.example.HonBam.upload;

import com.example.HonBam.common.MinioServer;
import com.example.HonBam.config.S3Config;
import com.example.HonBam.upload.storage.ObjectStorage;
import com.example.HonBam.upload.storage.S3StorageAdapter;
import com.example.HonBam.upload.storage.StoredObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 저장소 구현이 {@link ObjectStorage}의 약속을 지키는지 S3 호환 서버(MinIO)에서 확인한다.
 *
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*S3StorageAdapterTest'}
 */
@SpringJUnitConfig({S3Config.class, S3StorageAdapter.class})
class S3StorageAdapterTest {

    private static final Duration EXPIRY = Duration.ofMinutes(1);

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        MinioServer.registerProperties(registry);
    }

    @Autowired
    ObjectStorage storage;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String key = "test/" + UUID.randomUUID() + ".txt";
    private final byte[] content = "혼밤".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("발급한 주소로 올린 파일을 확인하고 다시 내려받을 수 있다")
    void uploadsFindsAndDownloads() throws Exception {
        assertThat(put(storage.createUploadUrl(key, "text/plain", content.length, EXPIRY), "text/plain")).isEqualTo(200);

        StoredObject stored = storage.find(key).orElseThrow();
        assertThat(stored.getContentType()).isEqualTo("text/plain");
        assertThat(stored.getSize()).isEqualTo(content.length);

        HttpResponse<byte[]> downloaded = get(storage.createDownloadUrl(key, EXPIRY));
        assertThat(downloaded.statusCode()).isEqualTo(200);
        assertThat(downloaded.body()).isEqualTo(content);
    }

    @Test
    @DisplayName("알린 것과 다른 형식의 파일은 올릴 수 없다")
    void rejectsDifferentContentType() throws Exception {
        assertThat(put(storage.createUploadUrl(key, "image/png", content.length, EXPIRY), "text/html")).isEqualTo(403);
        assertThat(storage.find(key)).isEmpty();
    }

    @Test
    @DisplayName("서명이 없으면 파일을 볼 수 없다")
    void rejectsUnsignedDownload() throws Exception {
        put(storage.createUploadUrl(key, "text/plain", content.length, EXPIRY), "text/plain");

        String unsigned = storage.createDownloadUrl(key, EXPIRY).split("\\?")[0];
        assertThat(get(unsigned).statusCode()).isEqualTo(403);
    }

    @Test
    @DisplayName("만료 시간이 지난 주소로는 올릴 수 없다")
    void rejectsExpiredUrl() throws Exception {
        String url = storage.createUploadUrl(key, "text/plain", content.length, Duration.ofSeconds(1));
        Thread.sleep(2500);

        assertThat(put(url, "text/plain")).isEqualTo(403);
    }

    @Test
    @DisplayName("없는 파일은 비어 있는 값으로, 권한 오류는 예외로 알린다")
    void separatesMissingFileFromAccessError() {
        assertThat(storage.find(key)).isEmpty();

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

    private int put(String url, String contentType) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private HttpResponse<byte[]> get(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
