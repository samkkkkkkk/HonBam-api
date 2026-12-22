package com.example.HonBam.upload;

import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.MediaAccessException;
import com.example.HonBam.upload.dto.UploadCompleteRequest;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.upload.service.UploadService;
import com.example.HonBam.userapi.dto.request.UserRequestSignUpDTO;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import com.example.HonBam.userapi.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** S3 확인과 저장을 분리한 뒤에도 업로드 완료와 회원가입이 모두 저장되거나 모두 취소되는지 확인한다. */
@ActiveProfiles("test")
class UploadRegistrationTest extends TestContainerConfig {

    @MockBean
    S3Client s3Client;
    @SpyBean
    UserProfileMediaRepository userProfileMediaRepository;
    @Autowired
    UploadService uploadService;
    @Autowired
    UserService userService;
    @Autowired
    MediaRepository mediaRepository;
    @Autowired
    UserRepository userRepository;
    @Autowired
    TransactionTemplate transactionTemplate;

    private final String imageKey = "test/" + UUID.randomUUID() + ".png";
    private final String textKey = "test/" + UUID.randomUUID() + ".txt";
    private final String largeKey = "test/" + UUID.randomUUID() + ".png";
    private final String missingKey = "test/" + UUID.randomUUID() + ".png";
    private final String email = UUID.randomUUID() + "@test.com";

    @BeforeEach
    void setUp() {
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenAnswer(invocation -> {
            String key = invocation.<HeadObjectRequest>getArgument(0).key();
            if (key.equals(missingKey)) {
                throw NoSuchKeyException.builder().message("없는 파일").build();
            }
            return HeadObjectResponse.builder()
                    .contentType(key.equals(textKey) ? "text/plain" : "image/png")
                    .contentLength(key.equals(largeKey) ? 10 * 1024 * 1024 + 1L : 1024L)
                    .build();
        });
    }

    @Test
    @DisplayName("여러 파일 중 하나라도 검증에 실패하면 아무 파일도 저장하지 않는다")
    void savesNothingWhenAnyFileIsInvalid() {
        for (String invalidKey : List.of(textKey, largeKey, missingKey)) {
            assertThatThrownBy(() -> uploadService.completeUpload("uploader", List.of(post(imageKey), post(invalidKey))));
            assertThat(mediaRepository.existsByFileKey(imageKey)).isFalse();
        }
    }

    @Test
    @DisplayName("이미 등록한 파일을 다시 완료 처리하면 S3를 조회하지 않고 저장된 Media를 반환한다")
    void returnsExistingMediaForRegisteredFile() {
        Media first = uploadService.completeUpload("uploader", List.of(post(imageKey))).get(0);
        Media second = uploadService.completeUpload("uploader", List.of(post(imageKey))).get(0);

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(first.getContentType()).isEqualTo("image/png");
        assertThat(first.getFileSize()).isEqualTo(1024L);
        verify(s3Client, times(1)).headObject(any(HeadObjectRequest.class));
    }

    @Test
    @DisplayName("다른 사람이 등록한 파일을 완료 처리하면 거부하고, 함께 요청한 파일도 저장하지 않는다")
    void rejectsFileRegisteredByAnotherUser() {
        uploadService.completeUpload("owner", List.of(post(imageKey)));
        String myKey = "test/" + UUID.randomUUID() + ".png";

        assertThatThrownBy(() -> uploadService.completeUpload("other", List.of(post(myKey), post(imageKey))))
                .isInstanceOf(MediaAccessException.class);
        assertThat(mediaRepository.existsByFileKey(myKey)).isFalse();
    }

    @Test
    @DisplayName("다른 사람이 등록한 파일로는 프로필 이미지를 설정해 가입할 수 없다")
    void signUpRejectsFileRegisteredByAnotherUser() {
        uploadService.completeUpload("owner", List.of(post(imageKey)));

        assertThatThrownBy(() -> userService.create(signUpRequest(imageKey)))
                .hasMessage("프로필 설정 중 오류 발생");
        assertThat(userRepository.existsByEmail(email)).isFalse();
    }

    @Test
    @DisplayName("트랜잭션 안에서 S3 확인을 호출하면 거부한다")
    void rejectsS3VerificationInsideTransaction() {
        assertThatThrownBy(() -> transactionTemplate.execute(status ->
                uploadService.verify(imageKey, MediaPurpose.POST)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("회원가입하면 프로필 이미지가 연결된다")
    void signUpLinksProfileImage() {
        userService.create(signUpRequest(imageKey));

        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(userProfileMediaRepository.findByUser(user)).isPresent();
        assertThat(mediaRepository.findByFileKey(imageKey).orElseThrow().getUploaderId()).isEqualTo(user.getId());
    }

    @Test
    @DisplayName("프로필 이미지 확인에 실패하면 회원을 저장하지 않는다")
    void signUpFailsWhenProfileImageIsInvalid() {
        for (String invalidKey : List.of(textKey, largeKey, missingKey)) {
            assertThatThrownBy(() -> userService.create(signUpRequest(invalidKey)))
                    .hasMessage("프로필 설정 중 오류 발생");
            assertThat(userRepository.existsByEmail(email)).isFalse();
        }
    }

    @Test
    @DisplayName("프로필 이미지 연결에 실패하면 회원과 Media 저장을 모두 취소한다")
    void signUpRollsBackWhenLinkFails() {
        doThrow(new IllegalStateException("저장 실패")).when(userProfileMediaRepository).save(any());

        assertThatThrownBy(() -> userService.create(signUpRequest(imageKey)))
                .hasMessage("프로필 설정 중 오류 발생");
        assertThat(userRepository.existsByEmail(email)).isFalse();
        assertThat(mediaRepository.existsByFileKey(imageKey)).isFalse();
    }

    private static UploadCompleteRequest post(String fileKey) {
        return new UploadCompleteRequest(fileKey, MediaPurpose.POST);
    }

    private UserRequestSignUpDTO signUpRequest(String profileImageKey) {
        return UserRequestSignUpDTO.builder()
                .email(email)
                .password("password1!")
                .userName("테스트")
                .nickname(email) // 다른 테스트가 만든 닉네임과 겹치지 않게 한다
                .profileImageKey(profileImageKey)
                .build();
    }
}
