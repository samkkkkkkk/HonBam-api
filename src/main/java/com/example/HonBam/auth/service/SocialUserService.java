package com.example.HonBam.auth.service;

import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.function.Supplier;

/** 소셜 로그인 사용자를 이메일로 찾고, 없으면 가입시킨다. */
@Service
@RequiredArgsConstructor
public class SocialUserService {

    private final UserRepository userRepository;

    /**
     * 같은 이메일의 첫 로그인이 동시에 오면 한 요청만 저장에 성공한다. 나머지는 먼저 가입된 회원을 다시 조회해 사용한다.
     *
     * <p>트랜잭션 안에서 호출하지 않는다. 저장에 실패하면 바깥 트랜잭션까지 롤백 대상이 되어,
     * 예외를 잡아도 커밋할 때 실패한다.
     */
    public User findOrCreate(String email, Supplier<User> newUser) {
        return userRepository.findByEmail(email).orElseGet(() -> {
            try {
                return userRepository.save(newUser.get());
            } catch (DataIntegrityViolationException e) {
                // 회원이 없으면 이메일 중복이 아닌 다른 제약 위반이므로 원래 예외를 던진다
                return userRepository.findByEmail(email).orElseThrow(() -> e);
            }
        });
    }
}
