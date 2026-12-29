package com.example.HonBam.upload;

import com.example.HonBam.common.MinioServer;
import com.example.HonBam.config.S3Config;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.upload.dto.FileUploadRequest;
import com.example.HonBam.upload.dto.JoinUploadRequest;
import com.example.HonBam.upload.dto.UploadResponseDTO;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.upload.storage.ObjectStorage;
import com.example.HonBam.upload.storage.S3StorageAdapter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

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
@SpringJUnitConfig({S3Config.class, S3StorageAdapter.class, PresignedUrlService.class})
class PresignedUploadSizeTest {

    private static final long MB = 1024 * 1024;

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        MinioServer.registerProperties(registry);
    }

    @Autowired
    PresignedUrlService service;
    @Autowired
    ObjectStorage storage;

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

    @Test
    @DisplayName("업로드는 10분, 회원가입용 프로필은 3분, 조회는 60분 동안 유효한 URL을 발급한다")
    void setsExpiryByUse() {
        assertThat(presign(MediaPurpose.POST, "image/png", 1000L).getUploadUrl()).contains("X-Amz-Expires=600&");
        assertThat(service.generateProfileUploadUrl(new JoinUploadRequest("a.png", "image/png", 1000L)).getUploadUrl())
                .contains("X-Amz-Expires=180&");
        assertThat(service.generatePresignedGetUrl("post/a.png")).contains("X-Amz-Expires=3600&");
    }

    private void assertOnlySignedSizeIsAccepted(UploadResponseDTO upload) throws Exception {
        for (int wrongSize : new int[]{999, 1001, 5000}) {
            HttpResponse<String> rejected = put(upload.getUploadUrl(), wrongSize);
            assertThat(rejected.statusCode()).isEqualTo(403);
            assertThat(rejected.body()).contains("SignatureDoesNotMatch");
        }
        assertThat(storage.find(upload.getFileKey())).isEmpty();

        assertThat(put(upload.getUploadUrl(), 1000).statusCode()).isEqualTo(200);
        assertThat(storage.find(upload.getFileKey()).orElseThrow().getSize()).isEqualTo(1000L);
    }

    private UploadResponseDTO presign(MediaPurpose purpose, String contentType, Long size) {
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
}
