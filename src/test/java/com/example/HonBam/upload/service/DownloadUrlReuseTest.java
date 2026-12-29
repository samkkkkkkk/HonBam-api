package com.example.HonBam.upload.service;

import com.example.HonBam.upload.storage.ObjectStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/** 같은 사진을 다시 볼 때 브라우저가 새로 받지 않도록 조회 주소를 재사용하는지 확인한다. */
class DownloadUrlReuseTest {

    private final AtomicLong now = new AtomicLong();
    private final AtomicInteger signed = new AtomicInteger();
    private final ObjectStorage storage = mock(ObjectStorage.class);
    private final PresignedUrlService service = new PresignedUrlService(storage, now::get);

    @BeforeEach
    void setUp() {
        given(storage.createDownloadUrl(anyString(), any())).willAnswer(call ->
                "https://storage/" + call.getArgument(0) + "?signature=" + signed.incrementAndGet());
    }

    @Test
    @DisplayName("같은 파일은 30분 동안 같은 주소를, 그 뒤에는 새 주소를 돌려준다")
    void reusesUrlForThirtyMinutes() {
        String first = service.generatePresignedGetUrl("post/a.png");

        now.set(Duration.ofMinutes(30).minusSeconds(1).toNanos());
        assertThat(service.generatePresignedGetUrl("post/a.png")).isEqualTo(first);

        now.set(Duration.ofMinutes(30).toNanos());
        assertThat(service.generatePresignedGetUrl("post/a.png")).isNotEqualTo(first);
    }

    @Test
    @DisplayName("다른 파일의 주소와 섞이지 않는다")
    void separatesFiles() {
        assertThat(service.generatePresignedGetUrl("post/a.png")).startsWith("https://storage/post/a.png?");
        assertThat(service.generatePresignedGetUrl("post/b.png")).startsWith("https://storage/post/b.png?");
        assertThat(service.resolveProfileImageUrl("post/a.png"))
                .isEqualTo(service.generatePresignedGetUrl("post/a.png"));
    }

    @Test
    @DisplayName("주소를 만들지 못하면 실패를 기억하지 않고 다음에 다시 시도한다")
    void retriesAfterFailure() {
        given(storage.createDownloadUrl(anyString(), any()))
                .willThrow(new IllegalStateException("서명 실패"))
                .willReturn("https://storage/post/a.png");

        assertThatThrownBy(() -> service.generatePresignedGetUrl("post/a.png"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.generatePresignedGetUrl("post/a.png")).isEqualTo("https://storage/post/a.png");
    }
}
