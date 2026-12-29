package com.example.HonBam.upload.service;

import com.example.HonBam.upload.entity.MediaPurpose;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 저장소에서 확인을 마친 업로드. {@link UploadService#verify}로 만들고 {@link UploadService#register}로 저장한다. */
@Getter
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public class VerifiedUpload {
    private final String fileKey;
    private final MediaPurpose purpose;
    private final String contentType;
    private final long fileSize;
    // 이미 등록된 파일이면 저장소를 조회하지 않으므로 contentType과 fileSize가 비어 있다
    private final boolean alreadyRegistered;
}
