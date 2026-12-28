package com.example.HonBam.upload.dto;

import com.example.HonBam.upload.entity.MediaPurpose;
import lombok.*;

import javax.validation.constraints.NotBlank;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@ToString
@EqualsAndHashCode
public class FileUploadRequest {
    @NotBlank
    private String fileName;
    private String contentType;
    private MediaPurpose mediaPurpose;
    private Long fileSize;  // 바이트
}
