package com.example.HonBam.upload.dto;

import lombok.*;

import javax.validation.constraints.NotBlank;

@Getter
@AllArgsConstructor
@NoArgsConstructor
@ToString
@EqualsAndHashCode
public class JoinUploadRequest {
    @NotBlank
    private String fileName;
    private String contentType;
    private Long fileSize;  // 바이트
}
