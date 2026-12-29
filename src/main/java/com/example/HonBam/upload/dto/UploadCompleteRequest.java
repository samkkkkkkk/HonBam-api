package com.example.HonBam.upload.dto;

import com.example.HonBam.upload.entity.MediaPurpose;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UploadCompleteRequest {
    // S3 object key
    @NotBlank
    private String fileKey;
    @NotNull
    private MediaPurpose purpose;
}
