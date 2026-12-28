package com.example.HonBam.userapi;

import com.example.HonBam.auth.dto.request.LoginRequestDTO;
import com.example.HonBam.userapi.dto.request.UserRequestSignUpDTO;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 객체를 통째로 로그에 남겨도 비밀번호와 토큰이 나오지 않는지 확인한다. */
class SensitiveToStringTest {

    @Test
    @DisplayName("비밀번호와 토큰은 toString에 포함하지 않는다")
    void excludesSecrets() {
        assertThat(UserRequestSignUpDTO.builder().password("secret-pw").build().toString()).doesNotContain("secret-pw");
        assertThat(LoginRequestDTO.builder().password("secret-pw").build().toString()).doesNotContain("secret-pw");
        assertThat(User.builder().password("secret-pw").accessToken("secret-token").build().toString())
                .doesNotContain("secret-pw", "secret-token");
    }
}
