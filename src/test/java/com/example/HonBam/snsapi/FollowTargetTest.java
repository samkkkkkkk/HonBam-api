package com.example.HonBam.snsapi;

import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.snsapi.service.FollowService;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 없는 사용자도 팔로우되던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class FollowTargetTest extends TestContainerConfig {

    @Autowired
    FollowService followService;
    @Autowired
    ChatTestFixture fixture;

    @Test
    @DisplayName("없는 사용자는 팔로우할 수 없다")
    void rejectsUnknownUser() {
        String userId = fixture.createUsers(1).get(0).getId();
        String unknownId = UUID.randomUUID().toString();

        assertThatThrownBy(() -> followService.follow(userId, unknownId)).isInstanceOf(UserNotFoundException.class);

        assertThat(followService.getFollowingCount(userId)).isZero();
    }

    @Test
    @DisplayName("있는 사용자는 여러 번 요청해도 한 번만 팔로우한다")
    void followsOnce() {
        List<User> users = fixture.createUsers(2);
        String userId = users.get(0).getId();
        String targetId = users.get(1).getId();

        followService.follow(userId, targetId);
        followService.follow(userId, targetId);

        assertThat(followService.isFollowing(userId, targetId)).isTrue();
        assertThat(followService.getFollowerCount(targetId)).isEqualTo(1);
    }
}
