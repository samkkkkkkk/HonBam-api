package com.example.HonBam.userapi.entity;

import com.example.HonBam.chatapi.entity.ChatRoomUser;
import lombok.*;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.GenericGenerator;

import javax.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@ToString
@EqualsAndHashCode(of = "id")
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "hb_user")
public class User {

    @Id
    @Column(name = "id")
    @GeneratedValue(generator = "system-uuid")
    @GenericGenerator(name = "system-uuid", strategy = "uuid")
    private String id; // 계정명이 아니라 식별 코드

    @Column(nullable = false, unique = true)
    private String email;

    private String nickname;

    private String phoneNumber;

    @ToString.Exclude
    @Column(nullable = false)
    private String password;

    @Column(nullable = false)
    private String userName;

    private String address;

    @Setter
    @Builder.Default
    @Enumerated(EnumType.STRING)
    private SubscriptionStatus subscriptionStatus = SubscriptionStatus.EXPIRED;

    @CreationTimestamp
    private LocalDateTime joinDate;

    @Enumerated(EnumType.STRING)
    @Builder.Default
    private Role role = Role.COMMON; // 유저 권한

    @ToString.Exclude
    private String accessToken; // 카카오 로그인시 발급받는 accessToken을 저장 -> 로그아웃 때 필요

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private LoginProvider loginProvider = LoginProvider.LOCAL;

    // 프로필 사진을 직접 올리거나 지운 회원. 소셜 로그인 때 제공자의 사진으로 덮어쓰지 않는다.
    @Column(nullable = false)
    @ColumnDefault("0")
    private boolean customProfileImage;

    @ToString.Exclude
    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ChatRoomUser> chatRoomUsers = new ArrayList<>();


    // 등급 수정 메서드
    public void changeRole(Role role) {
        this.role = role;
    }

    public void changeUserName(String name) {
        this.userName = name;
    }

    public void changeNickname(String nickname) {
        this.nickname = nickname;
    }

    public void changePhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public void changeLoginProvider(LoginProvider provider) {
        this.loginProvider = provider;
    }

    public void useCustomProfileImage() {
        this.customProfileImage = true;
    }
}













