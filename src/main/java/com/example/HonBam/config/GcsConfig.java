package com.example.HonBam.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

@Configuration
@ConditionalOnProperty(name = "storage.provider", havingValue = "gcs")
public class GcsConfig {

    // 서비스 계정 키(JSON) 파일의 경로. 비어 있으면 실행 환경의 기본 인증 정보를 사용한다.
    @Value("${storage.gcs.credentials-path:}")
    private String credentialsPath;

    @Bean
    public Storage gcsStorage() throws IOException {
        return StorageOptions.newBuilder()
                .setCredentials(credentials())
                .build()
                .getService();
    }

    private GoogleCredentials credentials() throws IOException {
        if (credentialsPath.isBlank()) {
            return GoogleCredentials.getApplicationDefault();
        }
        try (InputStream key = Files.newInputStream(Path.of(credentialsPath))) {
            return GoogleCredentials.fromStream(key);
        }
    }
}
