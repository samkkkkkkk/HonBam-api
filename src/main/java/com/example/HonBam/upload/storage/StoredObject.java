package com.example.HonBam.upload.storage;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** 저장소에 실제로 저장된 파일의 정보. */
@Getter
@AllArgsConstructor
public class StoredObject {
    private final String contentType;
    private final Long size;
}
