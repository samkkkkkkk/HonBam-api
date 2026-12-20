package com.example.HonBam.upload.service;

import com.example.HonBam.upload.dto.UploadCompleteRequest;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UploadService {


    private final MediaRepository mediaRepository;
    private final S3Client s3Client;
    private final TransactionTemplate transactionTemplate;

    @Value("${aws.s3.bucket}")
    private String bucket;

    /** 모든 파일을 S3에서 먼저 확인한 뒤, 저장만 하나의 트랜잭션으로 처리한다. */
    public List<Media> completeUpload(String uploaderId, List<UploadCompleteRequest> req) {
        List<VerifiedUpload> uploads = req.stream()
                .map(r -> verify(r.getFileKey(), r.getPurpose()))
                .collect(Collectors.toList());

        return transactionTemplate.execute(status -> uploads.stream()
                .map(upload -> register(uploaderId, upload))
                .collect(Collectors.toList()));
    }

    /**
     * 파일이 S3에 실제로 있는지와 용도별 형식을 확인한다.
     * S3 응답을 기다리는 동안 DB 커넥션을 점유하지 않도록 트랜잭션 밖에서 호출해야 하며, 안에서 호출하면 예외가 발생한다.
     *
     * <p>호출하는 메서드에도 {@code @Transactional(propagation = NEVER 또는 NOT_SUPPORTED)}를 붙이지 않는다.
     * 트랜잭션은 열리지 않지만 동기화 범위가 생겨, 앞서 실행한 조회의 커넥션이 메서드가 끝날 때까지 반환되지 않는다.
     */
    public VerifiedUpload verify(String fileKey, MediaPurpose purpose) {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "S3 확인은 트랜잭션 밖에서 호출해야 합니다.");

        // 이미 등록된 파일이면 S3를 다시 조회하지 않는다 (채팅 재전송 등을 고려)
        if (mediaRepository.existsByFileKey(fileKey)) {
            return new VerifiedUpload(fileKey, purpose, null, 0, true);
        }

        HeadObjectResponse head = s3Client.headObject(
                HeadObjectRequest.builder()
                        .bucket(bucket)
                        .key(fileKey)
                        .build()
        );
        validatePolicy(purpose, head.contentType());

        return new VerifiedUpload(fileKey, purpose, head.contentType(), head.contentLength(), false);
    }

    /** 확인을 마친 파일을 저장한다. 이미 등록된 파일이면 저장된 Media를 반환한다. */
    @Transactional
    public Media register(String uploaderId, VerifiedUpload upload) {
        return mediaRepository.findByFileKey(upload.getFileKey())
                .orElseGet(() -> {
                    if (upload.isAlreadyRegistered()) {
                        throw new IllegalStateException("파일 데이터 불일치");
                    }
                    return mediaRepository.save(Media.builder()
                            .uploaderId(uploaderId)
                            .mediaPurpose(upload.getPurpose())
                            .fileKey(upload.getFileKey())
                            .contentType(upload.getContentType())
                            .fileSize(upload.getFileSize())
                            .build());
                });
    }

    private void validatePolicy(MediaPurpose purpose, String contentType) {
        switch (purpose) {
            case PROFILE:
                if (!contentType.startsWith("image/")) {
                    throw new IllegalArgumentException("프로필은 이미지 파일만 허용");
                }
                break;

            case POST:
                // image/*, video/* 모두 허용
                if (!(contentType.startsWith("image/")
                        || contentType.startsWith("video/"))) {
                    throw new IllegalArgumentException("게시글은 이미지 또는 영상만 허용");
                }
                break;

            case CHAT:
                break;
        }
    }
}
