package com.example.HonBam.upload.service;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.upload.entity.MediaPurpose;

/** 용도별로 허용하는 파일 형식과 최대 크기. URL을 발급할 때와 업로드 완료를 확인할 때 같은 기준을 적용한다. */
final class UploadPolicy {

    static final long MB = 1024 * 1024;
    static final long MAX_PROFILE_SIZE = 5 * MB;
    static final long MAX_FILE_SIZE = 10 * MB;
    static final long MAX_VIDEO_SIZE = 100 * MB;

    private UploadPolicy() {
    }

    static void validate(MediaPurpose purpose, String contentType, Long fileSize) {
        if (purpose == null) {
            throw new BadRequestException("파일 용도가 필요합니다.");
        }
        String type = contentType == null ? "" : contentType;
        validateContentType(purpose, type);

        if (fileSize == null || fileSize <= 0) {
            throw new BadRequestException("파일 크기가 올바르지 않습니다.");
        }
        long maxSize = maxSize(purpose, type);
        if (fileSize > maxSize) {
            throw new BadRequestException(
                    String.format("파일 크기는 최대 %dMB까지 허용됩니다.", maxSize / MB));
        }
    }

    private static void validateContentType(MediaPurpose purpose, String contentType) {
        switch (purpose) {
            case PROFILE:
                if (!contentType.startsWith("image/")) {
                    throw new BadRequestException("프로필은 이미지 파일만 허용");
                }
                break;

            case POST:
                if (!(contentType.startsWith("image/") || contentType.startsWith("video/"))) {
                    throw new BadRequestException("게시글은 이미지 또는 영상만 허용");
                }
                break;

            case CHAT:
                break;
        }
    }

    private static long maxSize(MediaPurpose purpose, String contentType) {
        if (purpose == MediaPurpose.PROFILE) {
            return MAX_PROFILE_SIZE;
        }
        return contentType.startsWith("video/") ? MAX_VIDEO_SIZE : MAX_FILE_SIZE;
    }
}
