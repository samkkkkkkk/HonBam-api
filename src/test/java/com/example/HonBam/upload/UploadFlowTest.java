package com.example.HonBam.upload;

import com.example.HonBam.common.MinioServer;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.upload.dto.FileUploadRequest;
import com.example.HonBam.upload.dto.UploadCompleteRequest;
import com.example.HonBam.upload.dto.UploadResponseDTO;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.upload.service.UploadService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 주소 발급, 브라우저의 직접 업로드, 완료 처리, 조회가 실제 저장소(MinIO)와 DB에서 이어지는지 확인한다.
 *
 * <p>실행: Docker가 켜진 상태에서 {@code ./gradlew test --tests '*UploadFlowTest'}
 */
@ActiveProfiles("test")
class UploadFlowTest extends TestContainerConfig {

    @DynamicPropertySource
    static void registerStorageProperties(DynamicPropertyRegistry registry) {
        MinioServer.registerProperties(registry);
    }

    @Autowired
    PresignedUrlService presignedUrlService;
    @Autowired
    UploadService uploadService;
    @Autowired
    MediaRepository mediaRepository;

    private final HttpClient http = HttpClient.newHttpClient();
    private final byte[] image = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @Test
    @DisplayName("파일을 직접 올리고 완료 처리하면 정보가 저장되고 조회 주소로 볼 수 있다")
    void uploadsCompletesAndViews() throws Exception {
        UploadResponseDTO upload = issueUploadUrl();
        assertThat(http.send(HttpRequest.newBuilder(URI.create(upload.getUploadUrl()))
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(image))
                .build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);

        Media media = complete(upload).get(0);

        assertThat(media.getContentType()).isEqualTo("image/png");
        assertThat(media.getFileSize()).isEqualTo(image.length);
        HttpResponse<byte[]> viewed = http.send(
                HttpRequest.newBuilder(URI.create(presignedUrlService.generatePresignedGetUrl(media.getFileKey()))).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(viewed.statusCode()).isEqualTo(200);
        assertThat(viewed.body()).isEqualTo(image);
    }

    @Test
    @DisplayName("파일을 올리지 않고 완료 처리하면 거부하고 저장하지 않는다")
    void rejectsCompletionWithoutUpload() {
        UploadResponseDTO upload = issueUploadUrl();

        assertThatThrownBy(() -> complete(upload))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("업로드된 파일을 찾을 수 없습니다.");
        assertThat(mediaRepository.existsByFileKey(upload.getFileKey())).isFalse();
    }

    private UploadResponseDTO issueUploadUrl() {
        return presignedUrlService.generateUploadUrls(List.of(
                new FileUploadRequest("a.png", "image/png", MediaPurpose.POST, (long) image.length))).get(0);
    }

    private List<Media> complete(UploadResponseDTO upload) {
        return uploadService.completeUpload("uploader",
                List.of(new UploadCompleteRequest(upload.getFileKey(), MediaPurpose.POST)));
    }
}
