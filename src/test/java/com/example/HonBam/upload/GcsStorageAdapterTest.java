package com.example.HonBam.upload;

import com.example.HonBam.config.GcsConfig;
import com.example.HonBam.config.S3Config;
import com.example.HonBam.upload.storage.GcsStorageAdapter;
import com.example.HonBam.upload.storage.ObjectStorage;
import com.example.HonBam.upload.storage.S3StorageAdapter;
import com.example.HonBam.upload.storage.StoredObject;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.storage.StorageException;
import com.google.cloud.storage.StorageOptions;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * GCS 구현이 만드는 주소와 응답 처리, 저장소 선택 설정을 확인한다. 가짜 키와 로컬 서버만 쓰므로 Google에 접속하지 않는다.
 * 서명이 실제로 강제되는지는 {@link GcsBucketTest}에서 확인한다.
 */
class GcsStorageAdapterTest {

    private static final String BUCKET = "test-bucket";
    private static String privateKey;

    @TempDir
    Path tempDir;
    private HttpServer server;
    private ObjectStorage storage;

    @BeforeAll
    static void createKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        privateKey = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
    }

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.start();
        respond("/token", 200, "{\"access_token\":\"test\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");

        storage = new GcsStorageAdapter(StorageOptions.newBuilder()
                .setHost(serverUrl())
                .setCredentials(GoogleCredentials.fromStream(
                        new ByteArrayInputStream(credentialsJson().getBytes(StandardCharsets.UTF_8))))
                .build().getService(), BUCKET);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("업로드 주소의 서명에 파일 크기와 형식, 만료 시간이 들어간다")
    void signsSizeAndContentType() {
        assertThat(storage.createUploadUrl("post/a.png", "image/png", 10, Duration.ofMinutes(10)))
                .contains("/" + BUCKET + "/post/a.png?", "X-Goog-Expires=600&", "X-Goog-Signature=")
                .contains("X-Goog-SignedHeaders=content-length%3Bcontent-type%3Bhost&");
    }

    @Test
    @DisplayName("조회 주소에 만료 시간이 들어간다")
    void signsDownloadUrl() {
        assertThat(storage.createDownloadUrl("post/a.png", Duration.ofMinutes(60)))
                .contains("/" + BUCKET + "/post/a.png?", "X-Goog-Expires=3600&", "X-Goog-Signature=");
    }

    @Test
    @DisplayName("없는 파일은 비어 있는 값으로, 권한 오류는 예외로 알린다")
    void separatesMissingFileFromAccessError() {
        String objects = "/storage/v1/b/" + BUCKET + "/o/";
        respond(objects + "found", 200, "{\"name\":\"found\",\"bucket\":\"" + BUCKET
                + "\",\"contentType\":\"image/png\",\"size\":\"10\"}");
        respond(objects + "missing", 404, "{\"error\":{\"code\":404,\"message\":\"No such object\"}}");
        respond(objects + "denied", 403, "{\"error\":{\"code\":403,\"message\":\"denied\"}}");

        StoredObject found = storage.find("found").orElseThrow();
        assertThat(found.getContentType()).isEqualTo("image/png");
        assertThat(found.getSize()).isEqualTo(10L);
        assertThat(storage.find("missing")).isEmpty();
        assertThatThrownBy(() -> storage.find("denied"))
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.getCode()).isEqualTo(403));
    }

    @Test
    @DisplayName("storage.provider가 gcs면 aws.s3 설정 없이 GCS를 사용한다")
    void usesGcsWhenSelected() throws IOException {
        Path keyFile = Files.writeString(tempDir.resolve("key.json"), credentialsJson());

        runner().withPropertyValues("storage.provider=gcs", "storage.gcs.bucket=" + BUCKET,
                "storage.gcs.credentials-path=" + keyFile).run(context ->
                assertThat(context.getBean(ObjectStorage.class)).isInstanceOf(GcsStorageAdapter.class)
                        .extracting(s -> s.createDownloadUrl("a.png", Duration.ofMinutes(1))).asString()
                        .startsWith("https://storage.googleapis.com/" + BUCKET + "/a.png?"));
    }

    @Test
    @DisplayName("storage.provider가 없으면 S3를 사용한다")
    void usesS3ByDefault() {
        runner().withPropertyValues("aws.s3.access-key=test", "aws.s3.secret-key=test",
                "aws.s3.region=ap-northeast-2", "aws.s3.bucket=test").run(context ->
                assertThat(context.getBean(ObjectStorage.class)).isInstanceOf(S3StorageAdapter.class));
    }

    @Test
    @DisplayName("버킷 이름이 비어 있으면 서버가 시작되지 않는다")
    void failsWithoutBucket() throws IOException {
        Path keyFile = Files.writeString(tempDir.resolve("key.json"), credentialsJson());

        runner().withPropertyValues("storage.provider=gcs", "storage.gcs.bucket=",
                "storage.gcs.credentials-path=" + keyFile).run(context ->
                assertThat(context).getFailure().hasRootCauseMessage("storage.gcs.bucket에 버킷 이름을 설정해야 합니다."));
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(
                S3Config.class, S3StorageAdapter.class, GcsConfig.class, GcsStorageAdapter.class);
    }

    private void respond(String path, int status, String json) {
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }

    private String serverUrl() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private String credentialsJson() {
        return "{\"type\":\"service_account\",\"project_id\":\"test\",\"client_id\":\"1\",\"private_key_id\":\"test\","
                + "\"client_email\":\"test@test.iam.gserviceaccount.com\",\"token_uri\":\"" + serverUrl() + "/token\","
                + "\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n" + privateKey + "\\n-----END PRIVATE KEY-----\\n\"}";
    }
}
