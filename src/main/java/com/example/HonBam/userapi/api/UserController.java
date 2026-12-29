package com.example.HonBam.userapi.api;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.userapi.dto.request.UserRequestSignUpDTO;
import com.example.HonBam.userapi.dto.request.UserUpdateRequestDTO;
import com.example.HonBam.userapi.dto.response.UserInfoResponseDTO;
import com.example.HonBam.userapi.dto.response.UserSignUpResponseDTO;
import com.example.HonBam.userapi.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@Slf4j
@RequiredArgsConstructor
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;

    // 이메일, 닉네임 중복 체크 (target: email 또는 nickname)
    @GetMapping("/check")
    public ResponseEntity<?> check(@RequestParam(value = "value") String value, @RequestParam(value = "target") String target) {
        if (target.trim().isEmpty()) {
            return ResponseEntity.badRequest().body("중복 검사 항목이 없습니다.");
        }
        boolean resultFlag = userService.isDuplicate(target, value);
        log.info("{} 중복?? - {}", target, resultFlag);
        return ResponseEntity.ok().body(resultFlag);
    }

    // 회원가입
    @PostMapping
    public ResponseEntity<?> signUp(@Validated @RequestBody UserRequestSignUpDTO dto) {
        UserSignUpResponseDTO responseDTO = userService.create(dto);
        return ResponseEntity.ok().body(responseDTO);
    }

    // 프로필 이미지 요청
    @GetMapping("/profile-image")
    public ResponseEntity<?> loadFile(@AuthenticationPrincipal TokenUserInfo userInfo) {
        log.info("/api/auth/load-profile - GET!, user: {}", userInfo.getUserId());
        try {
            // 서비스에서 URL 가져오기
            String profileUrl = userService.getProfileUrl(userInfo.getUserId());

            // 프로필 이미지가 없는 경우 처리 (선택 사항)
            if (profileUrl == null) {
                // 프론트엔드와 약속된 기본 이미지 URL을 주거나, null을 리턴
                return ResponseEntity.ok().body(Map.of("profileUrl", ""));
            }

            // JSON 형태로 URL 반환: { "profileUrl": "https://s3..." }
            return ResponseEntity.ok().body(Map.of("profileUrl", profileUrl));

        } catch (Exception e) {
            log.error("프로필 URL 조회 실패", e);
            return ResponseEntity.internalServerError().body("프로필 정보를 불러오는데 실패했습니다.");
        }
    }


    // 회원 탈퇴 요청
    @DeleteMapping("/delete")
    public ResponseEntity<?> deleteUser(@AuthenticationPrincipal TokenUserInfo userInfo) {
        log.info("/api/auth DELETE! - user: {}", userInfo.getUserId());
        try {
            userService.delete(userInfo.getUserId());
            return ResponseEntity.ok().body("회원 탈퇴가 정상적으로 처리되었습니다. " + userInfo.getUserId() + "님, 서비스를 이용해 주셔서 감사합니다.");
        } catch (Exception e) {
            log.warn(userInfo.getUserId() + "님의 회원 탈퇴 처리 중 에러가 발생했습니다!");
            e.printStackTrace();
            return ResponseEntity.internalServerError().body(userInfo.getUserId() + "님의 회원 탈퇴 처리 중 문제가 발생했습니다. 다시 시도해 주세요.");
        }
    }

    // 유저 정보 요청
    @GetMapping("/userinfo")
    public ResponseEntity<?> userInfo(@AuthenticationPrincipal TokenUserInfo userInfo) {
        UserInfoResponseDTO responseDto = userService.getUserInfo(userInfo.getUserId());
        return ResponseEntity.ok().body(responseDto);
    }

    // 회원 정보 수정 (보낸 항목만 변경)
    @PatchMapping("/userinfo")
    public ResponseEntity<UserInfoResponseDTO> updateUserInfo(@AuthenticationPrincipal TokenUserInfo userInfo,
                                                              @Validated @RequestBody UserUpdateRequestDTO dto) {
        return ResponseEntity.ok(userService.update(userInfo.getUserId(), dto));
    }

}