package com.example.HonBam.freeboard;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.common.ChatTestFixture;
import com.example.HonBam.common.TestContainerConfig;
import com.example.HonBam.freeboardapi.dto.request.CommentModifyRequestDTO;
import com.example.HonBam.freeboardapi.dto.request.FreeboardCommentRequestDTO;
import com.example.HonBam.freeboardapi.dto.response.FreeboardCommentResponseDTO;
import com.example.HonBam.freeboardapi.entity.Freeboard;
import com.example.HonBam.freeboardapi.repository.FreeboardRepository;
import com.example.HonBam.freeboardapi.service.FreeboardService;
import com.example.HonBam.userapi.entity.Role;
import com.example.HonBam.userapi.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 자유게시판 댓글. 조회 결과를 DTO로 변환하지 못해 등록 · 조회 · 수정이 모두 실패하던 문제의 회귀 테스트. */
@ActiveProfiles("test")
class FreeboardCommentTest extends TestContainerConfig {

    @Autowired
    FreeboardService freeboardService;
    @Autowired
    FreeboardRepository freeboardRepository;
    @Autowired
    ChatTestFixture fixture;

    private User user;
    private TokenUserInfo login;
    private Long postId;

    @BeforeEach
    void setUp() {
        user = fixture.createUsers(1).get(0);
        login = new TokenUserInfo(user.getId(), Role.COMMON);
        postId = freeboardRepository.save(Freeboard.builder()
                .title("제목").content("내용").userName(user.getUserName()).user(user).build()).getId();
    }

    @Test
    @DisplayName("댓글을 등록하면 저장되고 목록에 모든 필드가 채워진다")
    void registersComment() {
        register("첫 댓글");

        List<FreeboardCommentResponseDTO> comments = freeboardService.commentList(postId);
        assertThat(comments).hasSize(1);
        FreeboardCommentResponseDTO comment = comments.get(0);
        assertThat(comment.getCommentId()).isNotNull();
        assertThat(comment.getComment()).isEqualTo("첫 댓글");
        assertThat(comment.getNickname()).isEqualTo(user.getNickname());
        assertThat(comment.getCreateTime()).isNotNull();
        assertThat(comment.getUpdateTime()).isNotNull();
    }

    @Test
    @DisplayName("댓글을 수정하고 삭제하면 바뀐 목록을 반환한다")
    void modifiesAndDeletesComment() {
        Long first = register("첫 댓글").get(0).getCommentId();
        register("둘째 댓글");

        CommentModifyRequestDTO modify = new CommentModifyRequestDTO();
        ReflectionTestUtils.setField(modify, "id", first);
        ReflectionTestUtils.setField(modify, "comment", "수정한 댓글");
        assertThat(freeboardService.modify(modify, login))
                .extracting(FreeboardCommentResponseDTO::getComment)
                .containsExactlyInAnyOrder("수정한 댓글", "둘째 댓글");

        assertThat(freeboardService.commentDelete(login, first))
                .extracting(FreeboardCommentResponseDTO::getComment)
                .containsExactly("둘째 댓글");
    }

    private List<FreeboardCommentResponseDTO> register(String comment) {
        return freeboardService.commentRegist(new FreeboardCommentRequestDTO(comment, postId), login);
    }
}
