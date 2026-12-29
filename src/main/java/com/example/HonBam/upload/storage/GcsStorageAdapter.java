package com.example.HonBam.upload.storage;

import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.HttpMethod;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.Storage.BlobField;
import com.google.cloud.storage.Storage.BlobGetOption;
import com.google.cloud.storage.Storage.SignUrlOption;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Google Cloud Storage를 사용하는 구현. */
@Component
@ConditionalOnProperty(name = "storage.provider", havingValue = "gcs")
public class GcsStorageAdapter implements ObjectStorage {

    private final Storage storage;
    private final String bucket;

    public GcsStorageAdapter(Storage storage, @Value("${storage.gcs.bucket}") String bucket) {
        Assert.hasText(bucket, "storage.gcs.bucket에 버킷 이름을 설정해야 합니다.");
        this.storage = storage;
        this.bucket = bucket;
    }

    @Override
    public String createUploadUrl(String key, String contentType, long size, Duration expiry) {
        return sign(key, expiry,
                SignUrlOption.httpMethod(HttpMethod.PUT),
                // withContentType()은 V4 서명에 형식을 넣지 않으므로 헤더로 직접 지정한다
                SignUrlOption.withExtHeaders(Map.of(
                        "Content-Type", contentType,
                        "Content-Length", String.valueOf(size))),
                SignUrlOption.withV4Signature());
    }

    @Override
    public String createDownloadUrl(String key, Duration expiry) {
        return sign(key, expiry, SignUrlOption.withV4Signature());
    }

    @Override
    public Optional<StoredObject> find(String key) {
        // 파일이 없으면 null을 반환하고, 권한 오류나 장애는 StorageException을 던진다
        Blob blob = storage.get(BlobId.of(bucket, key),
                BlobGetOption.fields(BlobField.CONTENT_TYPE, BlobField.SIZE));
        return Optional.ofNullable(blob)
                .map(b -> new StoredObject(b.getContentType(), b.getSize()));
    }

    private String sign(String key, Duration expiry, SignUrlOption... options) {
        BlobInfo blob = BlobInfo.newBuilder(bucket, key).build();
        return storage.signUrl(blob, expiry.toSeconds(), TimeUnit.SECONDS, options).toString();
    }
}
