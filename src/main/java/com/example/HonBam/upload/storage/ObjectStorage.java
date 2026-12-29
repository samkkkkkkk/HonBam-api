package com.example.HonBam.upload.storage;

import java.time.Duration;
import java.util.Optional;

/** 파일 저장소. 서비스가 특정 회사의 SDK에 의존하지 않도록 필요한 기능만 정의한다. */
public interface ObjectStorage {

    /**
     * 클라이언트가 파일을 직접 PUT할 주소를 만든다.
     *
     * <p>형식과 크기를 서명에 포함해, 알린 것과 다른 파일을 올리면 저장소가 거절하게 해야 한다.
     */
    String createUploadUrl(String key, String contentType, long size, Duration expiry);

    /** 비공개 파일을 정해진 시간 동안 조회할 수 있는 주소를 만든다. 저장소에 요청을 보내지 않는다. */
    String createDownloadUrl(String key, Duration expiry);

    /** 저장된 파일의 정보를 조회한다. 파일이 없을 때만 비어 있고, 권한 오류나 장애는 예외로 알린다. */
    Optional<StoredObject> find(String key);
}
