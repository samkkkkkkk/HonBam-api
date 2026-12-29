package com.example.HonBam.auth.service;

import com.example.HonBam.auth.CustomOAuth2User;
import com.example.HonBam.auth.dto.request.ProviderProfile;
import com.example.HonBam.userapi.entity.LoginProvider;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
@Profile("!test")
public class CustomOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {

    private final UserRepository userRepository;
    private final SocialUserService socialUserService;
    private final ExternalProfileImageService externalProfileImageService;

    // @Transactional을 붙이지 않는다. 동시 가입으로 저장에 실패해도 로그인을 이어가야 하고(SocialUserService 참고),
    // 카카오·네이버의 응답을 기다리는 동안 DB 커넥션을 점유하지 않아야 한다.
    @Override
    public OAuth2User loadUser(OAuth2UserRequest userRequest) throws OAuth2AuthenticationException {
        OAuth2UserService<OAuth2UserRequest, OAuth2User> delegate = new DefaultOAuth2UserService();
        OAuth2User oAuth2User = delegate.loadUser(userRequest);

        String registrationId = userRequest.getClientRegistration().getRegistrationId();
        Map<String, Object> attributes = oAuth2User.getAttributes();

        ProviderProfile profile = mapProfile(registrationId, attributes);

        if (profile.getEmail() == null || profile.getEmail().isBlank()) {
            throw new OAuth2AuthenticationException("email_required");
        }

        LoginProvider provider = LoginProvider.from(registrationId);

        // 이메일 기준 사용자 조회/생성
        User user = socialUserService.findOrCreate(profile.getEmail(), () -> {
            String dummyPassword = "{noop}" + UUID.randomUUID();
            return User.builder()
                    .email(profile.getEmail())
                    .userName(profile.getName())
                    .nickname(profile.getNickname())
                    .password(dummyPassword)
                    .loginProvider(provider)
                    .role(Role.COMMON)
                    .build();
        });

        if (user.getLoginProvider() == null) {
            user.changeLoginProvider(provider);
            userRepository.save(user);
        }

        // 프로필 변경분 반영
        if (profile.getName() != null && !profile.getName().equals(user.getUserName())) {
            user.changeUserName(profile.getName());
            userRepository.save(user);
        }
        // 프로필 이미지 동기화
        if (profile.getImageUrl() != null && !profile.getImageUrl().isBlank()) {
            externalProfileImageService.sync(user, profile.getImageUrl());
        }

        // 권한: 사용자 실제 Role
        Collection<? extends GrantedAuthority> authorities =
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()));

        String nameAttrKey = userRequest.getClientRegistration()
                .getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName();

        return new CustomOAuth2User(
                user,
                profile.getEmail(),
                Optional.ofNullable(user.getNickname()).orElse(profile.getName()),
                profile.getImageUrl(),
                attributes,
                nameAttrKey,
                authorities
        );
    }

    private ProviderProfile mapProfile(String registrationId, Map<String, Object> attrs) {
        switch (registrationId) {
            case "naver": {
                Object body = attrs.get("response");
                if (!(body instanceof Map)) {
                    throw new OAuth2AuthenticationException("Naver UserInfo 응답 형식이 올바르지 않습니다.");
                }
                Map<String, Object> r = (Map<String, Object>) body;
                String id = str(r.get("id"));
                String email = str(r.get("email"));
                String name = str(r.get("name"));
                String image = str(r.get("profile_image"));
                return new ProviderProfile(id, email, name, name, image);
            }
            case "kakao": {
                String id = str(attrs.get("id"));
                // 사용자가 동의하지 않은 항목은 응답에 없다
                Map<String, Object> kakao_account = (Map<String, Object>) attrs.getOrDefault("kakao_account", Map.of());
                String email = str(kakao_account.get("email"));

                Map<String, Object> profile = (Map<String, Object>) kakao_account.getOrDefault("profile", Map.of());
                String nickname = str(profile.getOrDefault("nickname", "혼밤 회원"));
                String image = str(profile.get("profile_image_url"));

                return new ProviderProfile(id, email, nickname, nickname, image);

            }
            default:
                throw new OAuth2AuthenticationException("미지원 OAuth2 공급자: " + registrationId);
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }


}
