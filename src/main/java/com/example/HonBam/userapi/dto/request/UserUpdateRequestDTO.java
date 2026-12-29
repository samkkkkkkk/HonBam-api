package com.example.HonBam.userapi.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import javax.validation.constraints.Pattern;

/** 바꿀 항목만 보낸다. 보내지 않은(null) 항목은 그대로 둔다. */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserUpdateRequestDTO {

    @Pattern(regexp = "^[가-힣a-zA-Z][가-힣a-zA-Z0-9!@#_]{4,9}$")
    private String nickname;

    @Pattern(regexp = "^01[016789]\\d{7,8}$")
    private String phoneNumber;

    /** 저장소에 올린 새 프로필 사진 */
    private String profileImageKey;

    /** 프로필 사진을 지울 때 true. 새 사진을 함께 보내면 새 사진으로 바꾼다. */
    private boolean removeProfileImage;
}
