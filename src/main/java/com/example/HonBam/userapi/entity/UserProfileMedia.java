package com.example.HonBam.userapi.entity;

import com.example.HonBam.upload.entity.Media;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import javax.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "user_profile_media")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserProfileMedia {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "media_id", nullable = false)
    private Media media;

    @CreationTimestamp
    private LocalDateTime createdAt;

    public void changeMedia(Media media) {
        this.media = media;
    }
}
