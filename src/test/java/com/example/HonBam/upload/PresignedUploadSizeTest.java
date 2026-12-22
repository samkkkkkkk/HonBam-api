package com.example.HonBam.upload;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.upload.dto.FileUploadRequest;
import com.example.HonBam.upload.dto.JoinUploadRequest;
import com.example.HonBam.upload.dto.UploadResponseDTO;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.service.PresignedUrlService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 업로드 크기 제한을 확인한다. 서명에 넣은 크기가 실제로 강제되는지는 S3 호환 서버(MinIO)에 직접 PUT해서 확인한다.
 *
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*PresignedUploadSizeTest'}
 */
class PresignedUploadSizeTest {

    private static final long MB = 1024 * 1024;
    private static final String BUCKET = "test";

    // Docker Hub와 quay.io의 공식 이미지를 받을 수 없어 Chainguard가 빌드한 MinIO를 다이제스트로 고정해 쓴다
    private static final GenericContainer<?> MINIO =
            new GenericContainer<>("cgr.dev/chainguard/minio@sha256:bfa661bc333439608b9b8c84e97db9c9129345c03f200de971f75ab80f97f01b")
                    .withEnv("MINIO_ROOT_USER", "test-access")
                    .withEnv("MINIO_ROOT_PASSWORD", "test-secret")
                    .withCommand("server", "/data")
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/ready").forPort(9000));

    private static S3Client s3Client;
    private static S3Presigner presigner;
    private static PresignedUrlService service;

    @BeforeAll
    static void setUp() {
        MINIO.start();
        URI endpoint = URI.create("http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
        StaticCredentialsProvider credentials = StaticCredentialsProvider.create(
                AwsBasicCredentials.create("test-access", "test-secret"));
        S3Configuration pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        s3Client = S3Client.builder().endpointOverride(endpoint).region(Region.AP_NORTHEAST_2)
                .credentialsProvider(credentials).serviceConfiguration(pathStyle).build();
        presigner = S3Presigner.builder().endpointOverride(endpoint).region(Region.AP_NORTHEAST_2)
                .credentialsProvider(credentials).serviceConfiguration(pathStyle).build();
        s3Client.createBucket(b -> b.bucket(BUCKET));

        service = new PresignedUrlService(presigner);
        ReflectionTestUtils.setField(service, "bucket", BUCKET);
    }

    @AfterAll
    static void tearDown() {
        presigner.close();
        s3Client.close();
        MINIO.stop();
    }

    @Test
    @DisplayName("발급받을 때 알린 크기와 같은 파일만 올릴 수 있다")
    void storageRejectsDifferentSize() throws Exception {
        assertOnlySignedSizeIsAccepted(presign(MediaPurpose.POST, "image/png", 1000L));
        assertOnlySignedSizeIsAccepted(
                service.generateProfileUploadUrl(new JoinUploadRequest("a.png", "image/png", 1000L)));
    }

    @ParameterizedTest(name = "{0} {1} 최대 {2}MB")
    @CsvSource({
            "PROFILE, image/png, 5",
            "POST, image/png, 10",
            "POST, video/mp4, 100",
            "CHAT, image/png, 10",
            "CHAT, application/pdf, 10",
            "CHAT, video/mp4, 100"
    })
    @DisplayName("용도별 최대 크기까지만 URL을 발급한다")
    void limitsSizeByPurpose(MediaPurpose purpose, String contentType, long maxMb) {
        assertThat(presign(purpose, contentType, maxMb * MB).getUploadUrl()).isNotBlank();
        assertThatThrownBy(() -> presign(purpose, contentType, maxMb * MB + 1))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining(maxMb + "MB");
    }

    @Test
    @DisplayName("회원가입용 프로필 URL도 5MB까지만 발급한다")
    void limitsJoinProfileSize() {
        assertThat(service.generateProfileUploadUrl(new JoinUploadRequest("a.png", "image/png", 5 * MB))
                .getUploadUrl()).isNotBlank();
        assertThatThrownBy(() -> service.generateProfileUploadUrl(
                new JoinUploadRequest("a.png", "image/png", 5 * MB + 1)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("크기가 없거나 0 이하면 URL을 발급하지 않는다")
    void rejectsMissingOrNonPositiveSize() {
        for (Long size : new Long[]{null, 0L, -1L}) {
            assertThatThrownBy(() -> presign(MediaPurpose.CHAT, "image/png", size))
                    .isInstanceOf(BadRequestException.class);
        }
    }

    private static void assertOnlySignedSizeIsAccepted(UploadResponseDTO upload) throws Exception {
        for (int wrongSize : new int[]{999, 1001, 5000}) {
            HttpResponse<String> rejected = put(upload.getUploadUrl(), wrongSize);
            assertThat(rejected.statusCode()).isEqualTo(403);
            assertThat(rejected.body()).contains("SignatureDoesNotMatch");
        }
        assertThatThrownBy(() -> storedSize(upload.getFileKey())).isInstanceOf(NoSuchKeyException.class);

        assertThat(put(upload.getUploadUrl(), 1000).statusCode()).isEqualTo(200);
        assertThat(storedSize(upload.getFileKey())).isEqualTo(1000L);
    }

    private static UploadResponseDTO presign(MediaPurpose purpose, String contentType, Long size) {
        return service.generateUploadUrls(List.of(
                new FileUploadRequest("a.png", contentType, purpose, size))).get(0);
    }

    /** 브라우저와 같이 본문 길이로 정해지는 Content-Length를 보낸다. */
    private static HttpResponse<String> put(String url, int size) throws Exception {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "image/png")
                        .PUT(HttpRequest.BodyPublishers.ofByteArray(new byte[size]))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static long storedSize(String key) {
        return s3Client.headObject(b -> b.bucket(BUCKET).key(key)).contentLength();
    }
}
