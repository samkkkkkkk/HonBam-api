package com.example.HonBam.auth.service;

import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.entity.UserProfileMedia;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 소셜 로그인 제공자가 내려준 프로필 이미지 URL을 사용자 프로필로 연결한다.
 * S3에 올리지 않고 Media.fileKey에 외부 URL 전체를 저장한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExternalProfileImageService {

    private final MediaRepository mediaRepository;
    private final UserProfileMediaRepository userProfileMediaRepository;

    public void sync(User user, String imageUrl) {
        try {
            Optional<UserProfileMedia> current = userProfileMediaRepository.findByUser(user);

            if (current.isPresent()) {
                if (imageUrl.equals(current.get().getMedia().getFileKey())) {
                    return;
                }
                userProfileMediaRepository.delete(current.get());
                userProfileMediaRepository.flush();
            }

            // 카카오 기본 이미지처럼 여러 사용자가 같은 URL을 쓸 수 있고 fileKey는 unique이므로 재사용한다.
            Media media = mediaRepository.findByFileKey(imageUrl)
                    .orElseGet(() -> mediaRepository.save(createExternalMedia(user, imageUrl)));

            userProfileMediaRepository.save(UserProfileMedia.builder()
                    .user(user)
                    .media(media)
                    .build());
        } catch (Exception e) {
            log.warn("소셜 프로필 이미지 동기화 실패: {}", e.getMessage());
        }
    }

    private Media createExternalMedia(User user, String imageUrl) {
        return Media.builder()
                .uploaderId(user.getId())
                .fileKey(imageUrl)
                .contentType("IMAGE")
                .mediaPurpose(MediaPurpose.PROFILE)
                .build();
    }
}
