package com.example.HonBam.snsapi.entity;

import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import javax.persistence.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
        name = "sns_post",
        indexes = {
                @Index(name = "idx_sns_post_author_created",
                        columnList = "author_id, created_at"),
                @Index(name = "idx_sns_post_created",
                        columnList = "created_at"),
                @Index(name = "idx_sns_post_like_count",
                        columnList = "like_count")
        }
)
@Getter
@ToString
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Post {

    // TEXT 컬럼은 65,535바이트까지 저장한다. 한 글자가 3바이트인 한글만 써도 들어가는 길이로 제한한다.
    public static final int MAX_CONTENT_LENGTH = 20_000;

    @Id
    @Column(name = "id")
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "author_id", nullable = false, length = 36)
    private String authorId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "like_count", nullable = false)
    private int likeCount;

    @Column(name = "comment_count", nullable = false)
    private int commentCount;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @OneToMany(mappedBy = "post", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    @Builder.Default
    private List<PostMedia> postMedias = new ArrayList<>();

    public void updateContent(String newContent) {
        if (newContent != null && !newContent.isBlank()) {
            this.content = newContent;
        }
    }

    public void addPostMedia(PostMedia postMedia) {
        this.postMedias.add(postMedia);
    }

    public void clearPostMedias() {
        this.postMedias.clear();
    }
}
