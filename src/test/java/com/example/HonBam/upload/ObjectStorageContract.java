package com.example.HonBam.upload;

import com.example.HonBam.upload.storage.ObjectStorage;
import com.example.HonBam.upload.storage.StoredObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 모든 저장소 구현이 지켜야 하는 {@link ObjectStorage}의 약속. 구현마다 상속해 실제 저장소에서 확인한다. */
abstract class ObjectStorageContract {

    static final Duration EXPIRY = Duration.ofMinutes(1);
    static final String KEY_PREFIX = "storage-test/";

    final HttpClient http = HttpClient.newHttpClient();
    final String key = KEY_PREFIX + UUID.randomUUID() + ".txt";
    final byte[] content = "혼밤".getBytes(StandardCharsets.UTF_8);

    abstract ObjectStorage storage();

    @Test
    @DisplayName("발급한 주소로 올린 파일을 확인하고 다시 내려받을 수 있다")
    void uploadsFindsAndDownloads() throws Exception {
        assertThat(put(uploadUrl(EXPIRY), "text/plain", content)).isEqualTo(200);

        StoredObject stored = storage().find(key).orElseThrow();
        assertThat(stored.getContentType()).isEqualTo("text/plain");
        assertThat(stored.getSize()).isEqualTo(content.length);

        HttpResponse<byte[]> downloaded = get(storage().createDownloadUrl(key, EXPIRY));
        assertThat(downloaded.statusCode()).isEqualTo(200);
        assertThat(downloaded.body()).isEqualTo(content);
    }

    @Test
    @DisplayName("알린 것과 크기나 형식이 다른 파일은 올릴 수 없다")
    void rejectsDifferentFile() throws Exception {
        String url = uploadUrl(EXPIRY);

        assertThat(put(url, "text/plain", Arrays.copyOf(content, content.length - 1))).isEqualTo(403);
        assertThat(put(url, "text/plain", Arrays.copyOf(content, content.length + 1))).isEqualTo(403);
        assertThat(put(url, "text/html", content)).isEqualTo(403);
        assertThat(storage().find(key)).isEmpty();
    }

    @Test
    @DisplayName("서명이 없으면 파일을 볼 수 없다")
    void rejectsUnsignedDownload() throws Exception {
        assertThat(put(uploadUrl(EXPIRY), "text/plain", content)).isEqualTo(200);

        String unsigned = storage().createDownloadUrl(key, EXPIRY).split("\\?")[0];
        assertThat(get(unsigned).statusCode()).isIn(401, 403);
    }

    @Test
    @DisplayName("만료 시간이 지난 주소로는 올릴 수 없다")
    void rejectsExpiredUrl() throws Exception {
        String url = uploadUrl(Duration.ofSeconds(1));
        Thread.sleep(2500);

        assertThat(put(url, "text/plain", content)).isBetween(400, 499); // 저장소마다 상태 코드가 다르다
        assertThat(storage().find(key)).isEmpty();
    }

    private String uploadUrl(Duration expiry) {
        return storage().createUploadUrl(key, "text/plain", content.length, expiry);
    }

    private int put(String url, String contentType, byte[] body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body))
                .build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private HttpResponse<byte[]> get(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
