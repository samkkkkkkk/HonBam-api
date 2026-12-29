package com.example.HonBam.snsapi;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.snsapi.api.LikeController;
import com.example.HonBam.snsapi.dto.request.PostCreateRequestDTO;
import com.example.HonBam.snsapi.dto.response.LikeStatusResponse;
import com.example.HonBam.snsapi.service.PostService;
import com.example.HonBam.userapi.entity.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/** 좋아요를 취소해도 liked: true로 응답해 화면에 하트가 남던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class LikeResponseTest extends TestContainerConfig {

    @Autowired
    LikeController likeController;
    @Autowired
    PostService postService;
    @Autowired
    ChatTestFixture fixture;

    @Test
    @DisplayName("좋아요를 등록하면 liked는 true, 취소하면 false로 응답한다")
    void respondsWithCurrentState() {
        String userId = fixture.createUsers(1).get(0).getId();
        Long postId = postService.createPost(userId,
                PostCreateRequestDTO.builder().content("글").build()).getPostId();
        TokenUserInfo user = new TokenUserInfo(userId, Role.COMMON);

        assertStatus(likeController.addLike(user, postId), true, 1);
        assertStatus(likeController.removeLike(user, postId), false, 0);
    }

    private void assertStatus(ResponseEntity<?> response, boolean liked, long likeCount) {
        LikeStatusResponse body = (LikeStatusResponse) response.getBody();
        assertThat(body.getLiked()).isEqualTo(liked);
        assertThat(body.getLikeCount()).isEqualTo(likeCount);
    }
}
