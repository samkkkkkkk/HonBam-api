package com.example.HonBam.auth.entity;

import lombok.*;
import org.hibernate.annotations.GenericGenerator;

import javax.persistence.*;
import java.time.LocalDateTime;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode(of = "id")
@Builder
@Table(
        name = "refresh_token",
        indexes = {
                // 재발급 시 token_hash로 행을 잠근다. 인덱스가 없으면 다른 사용자의 행까지 잠겨 대기와 Deadlock이 생긴다.
                @Index(name = "idx_refresh_token_hash",
                        columnList = "token_hash")
        }
)
public class RefreshToken {
    @Id
    @GeneratedValue(generator = "uuid2")
    @GenericGenerator(name = "uuid2", strategy = "uuid2")
    @Column(length = 36, updatable = false, nullable = false)
    private String id;


    @Column(nullable = false, length = 36)
    private String userId;

    @Column(name = "token_hash", nullable = false, length = 512)
    private String tokenHash;

    @Column(nullable = false)
    @Builder.Default
    private boolean revoked = false;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime expiredAt;

    private String deviceInfo;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        if (this.expiredAt == null) {
            this.expiredAt = LocalDateTime.now().plusDays(14); // 기본 만료일 14일 (예시)
        }
    }


    public void revoke() {
        this.revoked = true;
    }


}
