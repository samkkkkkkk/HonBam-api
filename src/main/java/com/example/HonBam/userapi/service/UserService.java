package com.example.HonBam.userapi.service;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.exception.MediaAccessException;
import com.example.HonBam.auth.TokenProvider;
import com.example.HonBam.exception.DuplicateEmailException;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.upload.service.UploadService;
import com.example.HonBam.upload.service.VerifiedUpload;
import com.example.HonBam.userapi.dto.request.UserRequestSignUpDTO;
import com.example.HonBam.auth.dto.response.LoginResponseDTO;
import com.example.HonBam.userapi.dto.response.UserInfoResponseDTO;
import com.example.HonBam.userapi.dto.response.UserSignUpResponseDTO;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.entity.UserProfileMedia;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenProvider tokenProvider;
    private final UploadService uploadService;
    private final UserProfileMediaRepository userProfileMediaRepository;
    private final PresignedUrlService presignedUrlService;
    private final TransactionTemplate transactionTemplate;

    // 회원 가입 처리
    // S3 응답을 기다리는 동안 DB 커넥션을 점유하지 않도록, 프로필 이미지를 먼저 확인하고 저장만 트랜잭션으로 묶는다
    // (이 메서드에는 @Transactional을 붙이지 않는다. UploadService.verify 참고)
    public UserSignUpResponseDTO create(
            final UserRequestSignUpDTO dto
    ) {
        String email = dto.getEmail();

        if (isDuplicate("email", email)) {
            log.warn("이메일이 중복되었습니다. - {}", email);
            throw new DuplicateEmailException("중복된 이메일 입니다.");
        }

        // 닉네임은 DB 고유 제약이 없어 소셜 가입이나 동시 가입으로는 겹칠 수 있다. 식별에는 쓰지 않는다.
        String nickname = dto.getNickname();
        if (nickname != null && !nickname.isBlank() && isDuplicate("nickname", nickname)) {
            throw new BadRequestException("중복된 닉네임입니다.");
        }

        String encoded = passwordEncoder.encode(dto.getPassword());
        dto.setPassword(encoded);

        boolean hasProfileImage = dto.getProfileImageKey() != null && !dto.getProfileImageKey().isBlank();
        VerifiedUpload profileImage = hasProfileImage ? verifyProfileImage(dto.getProfileImageKey()) : null;

        User saved = saveUser(dto, profileImage);
        log.info("회원 가입 정상 수행됨! - userId: {}", saved.getId());

        return new UserSignUpResponseDTO(saved);
    }

    private User saveUser(UserRequestSignUpDTO dto, VerifiedUpload profileImage) {
        try {
            return transactionTemplate.execute(status -> {
                // 제약 위반이 프로필 저장 중이 아니라 여기서 드러나도록 바로 INSERT한다
                User user = userRepository.saveAndFlush(dto.toEntity());
                if (profileImage != null) {
                    linkProfileImage(user, profileImage);
                }
                return user;
            });
        } catch (DataIntegrityViolationException e) {
            // 중복 검사와 저장 사이에 다른 요청이 같은 이메일로 가입한 경우.
            // 제약 이름은 환경마다 다를 수 있으므로(Hibernate 자동 생성), 이메일을 다시 조회해 다른 제약 위반과 구분한다.
            if (isDuplicate("email", dto.getEmail())) {
                throw new DuplicateEmailException("중복된 이메일 입니다.");
            }
            throw e;
        }
    }

    private VerifiedUpload verifyProfileImage(String fileKey) {
        try {
            return uploadService.verify(fileKey, MediaPurpose.PROFILE); // 목적은 PROFILE로 고정
        } catch (BadRequestException e) {
            log.warn("프로필 이미지 확인 실패: {}", e.getMessage());
            throw new BadRequestException("프로필 설정 중 오류 발생");
        } catch (Exception e) {
            // S3 장애 등 서버 오류
            throw new IllegalStateException("프로필 설정 중 오류 발생", e);
        }
    }

    private void linkProfileImage(User user, VerifiedUpload profileImage) {
        try {
            // media 생성, DB에 저장
            Media savedMedia = uploadService.register(user.getId(), profileImage);

            // UserProfileMedia 연결 및 저장
            UserProfileMedia userProfileMedia = UserProfileMedia.builder()
                    .user(user)
                    .media(savedMedia)
                    .build();

            userProfileMediaRepository.save(userProfileMedia);

        } catch (MediaAccessException e) {
            log.warn("프로필 이미지 연결 실패: {}", e.getMessage());
            throw new BadRequestException("프로필 설정 중 오류 발생");
        } catch (Exception e) {
            throw new IllegalStateException("프로필 설정 중 오류 발생", e);
        }
    }

    @Transactional
    public boolean isDuplicate(String target, String value) {
        if (target.equals("nickname")) {
            return userRepository.existsByNickname(value);
        } else if (target.equals("email")) {
            return userRepository.existsByEmail(value);
        }
        // false를 반환하면 검사하지 않은 값이 "사용 가능"으로 보인다
        throw new BadRequestException("지원하지 않는 중복 검사 항목입니다.");
    }


    @Transactional
    public LoginResponseDTO promoteToPayPremium(String userId) {
        User foundUser = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));
        foundUser.changeRole(Role.PREMIUM);
        User saved = userRepository.save(foundUser);
        String token = tokenProvider.createAccessToken(saved);
        return new LoginResponseDTO(saved);
    }


    @Transactional
    public void delete(String userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("해당 사용자를 찾을 수 없습니다."));
        userRepository.delete(user);
    }

    @Transactional
    public UserInfoResponseDTO getUserInfo(String userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));
        return new UserInfoResponseDTO(user);
    }


    @Transactional
    public String getProfileUrl(String userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("유저를 찾을 수 없습니다."));

        return userProfileMediaRepository.findByUser(user)
                .map(profileMedia -> {
                    String fileKey = profileMedia.getMedia().getFileKey();
                    // 1. 카카오 등 외부 URL인 경우
                    if (fileKey.startsWith("http")) {
                        return fileKey;
                    }
                    // 2. S3 파일인 경우 (Presigned URL 생성)
                    return presignedUrlService.generatePresignedGetUrl(fileKey);
                })
                .orElse(null); // 프로필 사진이 없으면 null 반환
    }
}


