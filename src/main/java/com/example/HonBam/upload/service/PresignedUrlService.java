package com.example.HonBam.upload.service;

import com.example.HonBam.upload.dto.FileUploadRequest;
import com.example.HonBam.upload.dto.JoinUploadRequest;
import com.example.HonBam.upload.dto.UploadResponseDTO;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.storage.ObjectStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PresignedUrlService {

    private static final Duration UPLOAD_EXPIRY = Duration.ofMinutes(10);
    private static final Duration JOIN_UPLOAD_EXPIRY = Duration.ofMinutes(3); // 로그인 없이 받을 수 있어 짧게
    private static final Duration DOWNLOAD_EXPIRY = Duration.ofMinutes(60);

    private final ObjectStorage objectStorage;

    public List<UploadResponseDTO> generateUploadUrls(List<FileUploadRequest> requests) {
        return requests.stream()
                .map(req -> generateUploadUrl(req.getFileName(), req.getContentType(), req.getMediaPurpose(), req.getFileSize()))
                .collect(Collectors.toList());
    }

    public UploadResponseDTO generateUploadUrl(String fileName, String contentType, MediaPurpose mediaPurpose, Long fileSize) {
        UploadPolicy.validate(mediaPurpose, contentType, fileSize);

        // 파일 경로 생성 (예: 2025-12-07/uuid-test.png)
        String objectName = buildFileKey(mediaPurpose.getPrefix(), fileName);

        // 크기도 서명에 포함되므로 다른 크기로 올리면 저장소가 거절한다
        String uploadUrl = objectStorage.createUploadUrl(objectName, contentType, fileSize, UPLOAD_EXPIRY);

        return UploadResponseDTO.builder()
                .uploadUrl(uploadUrl)
                .fileKey(objectName)
                .fileName(fileName)
                .purpose(mediaPurpose)
                .build();
    }

    public String generatePresignedGetUrl(String objectName) {
        return objectStorage.createDownloadUrl(objectName, DOWNLOAD_EXPIRY);
    }


    /**
     * 프로필 이미지 조회 URL을 반환한다.
     * 소셜 로그인 프로필은 fileKey에 외부 URL 전체가 저장되므로 서명 없이 그대로 사용한다.
     */
    public String resolveProfileImageUrl(String fileKey) {
        if (fileKey.startsWith("http://") || fileKey.startsWith("https://")) {
            return fileKey;
        }
        return generatePresignedGetUrl(fileKey);
    }

    public UploadResponseDTO generateProfileUploadUrl(JoinUploadRequest request) {
        UploadPolicy.validate(MediaPurpose.PROFILE, request.getContentType(), request.getFileSize());

        String objectKey = buildFileKey("profile", request.getFileName());

        return UploadResponseDTO.builder()
                .uploadUrl(objectStorage.createUploadUrl(
                        objectKey, request.getContentType(), request.getFileSize(), JOIN_UPLOAD_EXPIRY))
                .fileKey(objectKey)
                .build();

    }

    private String buildFileKey(String prefix, String originalFileName) {
        String ext = extractExtension(originalFileName);
        return String.format(
                "%s/%s/%s%s",
                prefix,
                LocalDate.now(),
                UUID.randomUUID(),
                ext
        );
    }

    private String extractExtension(String fileName) {
        int idx = fileName.lastIndexOf('.');
        return (idx > 0) ? fileName.substring(idx) : "";
    }

}
