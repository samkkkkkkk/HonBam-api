package com.example.HonBam.auth;

import com.example.HonBam.auth.service.ExternalProfileImageService;
import com.example.HonBam.snsapi.entity.Comment;
import com.example.HonBam.snsapi.entity.Post;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.snsapi.service.CommentService;
import com.example.HonBam.snsapi.service.FollowService;
import com.example.HonBam.snsapi.service.PostService;
import com.example.HonBam.upload.entity.Media;
import com.example.HonBam.upload.entity.MediaPurpose;
import com.example.HonBam.upload.repository.MediaRepository;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.userapi.entity.LoginProvider;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.entity.UserProfileMedia;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("test")
@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create",
        "aws.s3.bucket=test-bucket",
        "aws.s3.region=ap-northeast-2"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ExternalProfileImageService.class, PresignedUrlService.class,
        PostService.class, CommentService.class, FollowService.class,
        ExternalProfileImageTest.PresignerConfig.class})
class ExternalProfileImageTest {

    private static final String KAKAO_URL = "http://k.kakaocdn.net/dn/abc/img_640x640.jpg";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @DynamicPropertySource
    static void registerDbProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
    }

    // 서명은 로컬에서 계산되므로 AWS에 접속하지 않는다.
    @TestConfiguration
    static class PresignerConfig {
        @Bean
        S3Presigner s3Presigner() {
            return S3Presigner.builder()
                    .region(Region.AP_NORTHEAST_2)
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("test", "test")))
                    .build();
        }
    }

    @Autowired ExternalProfileImageService externalProfileImageService;
    @Autowired PostService postService;
    @Autowired CommentService commentService;
    @Autowired FollowService followService;
    @Autowired UserRepository userRepository;
    @Autowired MediaRepository mediaRepository;
    @Autowired UserProfileMediaRepository userProfileMediaRepository;
    @Autowired PostRepository postRepository;
    @Autowired CommentRepository commentRepository;
    @Autowired TestEntityManager em;

    @Test
    @DisplayName("소셜 프로필 URL이 저장되고 SNS 응답에 원본 그대로 내려간다")
    void externalUrlIsReturnedAsIs() {
        User user = saveUser("kakao");
        externalProfileImageService.sync(user, KAKAO_URL);

        assertProfileUrl(user).isEqualTo(KAKAO_URL);
    }

    @Test
    @DisplayName("S3에 올린 프로필은 기존처럼 서명된 URL로 내려간다")
    void s3KeyIsPresigned() {
        User user = saveUser("local");
        Media media = mediaRepository.save(Media.builder()
                .uploaderId(user.getId())
                .fileKey("profile/2026-12-20/a.png")
                .contentType("image/png")
                .mediaPurpose(MediaPurpose.PROFILE)
                .build());
        userProfileMediaRepository.save(UserProfileMedia.builder().user(user).media(media).build());

        assertProfileUrl(user)
                .startsWith("https://test-bucket.s3")
                .contains("profile/2026-12-20/a.png", "X-Amz-Signature=");
    }

    @Test
    @DisplayName("프로필이 없으면 null이 내려간다")
    void noProfile() {
        assertProfileUrl(saveUser("none")).isNull();
    }

    @Test
    @DisplayName("카카오 기본 이미지처럼 같은 URL을 여러 사용자가 쓸 수 있다")
    void sameUrlSharedByUsers() {
        User first = saveUser("first");
        User second = saveUser("second");
        externalProfileImageService.sync(first, KAKAO_URL);
        externalProfileImageService.sync(second, KAKAO_URL);

        assertProfileUrl(first).isEqualTo(KAKAO_URL);
        assertProfileUrl(second).isEqualTo(KAKAO_URL);
        assertThat(mediaRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("다시 로그인했을 때 URL이 바뀌었으면 교체하고, 같으면 유지한다")
    void resync() {
        User user = saveUser("kakao");
        externalProfileImageService.sync(user, KAKAO_URL);
        externalProfileImageService.sync(user, KAKAO_URL);
        assertThat(userProfileMediaRepository.count()).isEqualTo(1);

        String changed = "https://k.kakaocdn.net/dn/new/img_640x640.jpg";
        externalProfileImageService.sync(user, changed);

        assertThat(userProfileMediaRepository.count()).isEqualTo(1);
        assertProfileUrl(user).isEqualTo(changed);
    }

    private User saveUser(String name) {
        return userRepository.save(User.builder()
                .email(name + "@test.com")
                .nickname(name)
                .userName(name)
                .password("pw")
                .loginProvider(LoginProvider.KAKAO)
                .build());
    }

    /** 게시물, 댓글, SNS 프로필이 모두 같은 프로필 URL을 내려주는지 확인하고 그 값을 반환한다. */
    private org.assertj.core.api.AbstractStringAssert<?> assertProfileUrl(User user) {
        Post post = postRepository.save(Post.builder().authorId(user.getId()).content("post").build());
        commentRepository.save(Comment.builder().postId(post.getId()).authorId(user.getId()).content("c").build());
        em.flush();
        em.clear();

        String postUrl = postService.getUserPosts(user.getId(), user.getId(), 0, 10).get(0).getAuthorProfileUrl();
        String commentUrl = commentService.getComments(post.getId()).get(0).getAuthorProfileUrl();
        String snsUrl = followService.getSnsProfile(user.getId(), user.getId()).getProfileImageUrl();

        assertThat(stripQuery(commentUrl)).isEqualTo(stripQuery(postUrl));
        assertThat(stripQuery(snsUrl)).isEqualTo(stripQuery(postUrl));
        return assertThat(postUrl);
    }

    private String stripQuery(String url) {
        return url == null ? null : url.split("\\?")[0];
    }
}
