package com.example.HonBam.snsapi.service;

import com.example.HonBam.exception.CustomUnauthorizedException;
import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.exception.CommentNotFoundException;
import com.example.HonBam.exception.PostNotFoundException;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.snsapi.dto.request.CommentCreateRequestDTO;
import com.example.HonBam.snsapi.dto.request.CommentUpdateRequestDTO;
import com.example.HonBam.snsapi.dto.response.CommentResponseDTO;
import com.example.HonBam.snsapi.entity.Comment;
import com.example.HonBam.snsapi.repository.CommentRepository;
import com.example.HonBam.snsapi.repository.PostRepository;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserProfileMediaRepository;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class CommentService {

    private final CommentRepository commentRepository;
    private final PostRepository postRepository;
    private final UserRepository userRepository;
    private final UserProfileMediaRepository userProfileMediaRepository;
    private final PresignedUrlService presignedUrlService;

    public User getAuthor(String authorId) {
        return userRepository.findById(authorId)
                .orElseThrow(() -> new UserNotFoundException("작성자를 찾을 수 없습니다."));
    }

    // 댓글 작성
    @Transactional
    public CommentResponseDTO createComment(String userId, Long postId, CommentCreateRequestDTO requestDTO) {
        lockPost(postId);

        if (requestDTO.getParentId() != null) {
            Comment parent = commentRepository.findByIdAndPostId(requestDTO.getParentId(), postId)
                    .orElseThrow(() -> new CommentNotFoundException("댓글이 존재하지 않습니다."));

            if (parent.getParentId() != null) {
                throw new BadRequestException("대댓글에 댓글을 작성할 수 없습니다.");
            }
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        Comment comment = Comment.builder()
                .postId(postId)
                .authorId(userId)
                .content(requestDTO.getContent())
                .parentId(requestDTO.getParentId())
                .build();

        Comment saved = commentRepository.save(comment);

        // 게시글 댓글 수 증가
        int updated = postRepository.increaseCommentCount(postId);
        if (updated == 0) {
            throw new IllegalStateException("댓글 증가 처리에 실패했습니다.");
        }

        return convertToCommentDTO(saved);
    }

    // 댓글 수정
    @Transactional
    public CommentResponseDTO updateComment(String userId, Long commentId, CommentUpdateRequestDTO requestDTO) {
        Comment comment = commentRepository.findById(commentId)
                .orElseThrow(() -> new CommentNotFoundException("댓글이 존재하지 않습니다."));

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        if (!comment.getAuthorId().equals(userId)) {
            throw new CustomUnauthorizedException("본인 댓글만 수정할 수 있습니다.");
        }

        comment.editContent(requestDTO.getContent());
        return convertToCommentDTO(comment);
    }

    // 댓글 삭제. 부모가 없는 대댓글은 목록에 나오지 않으므로 대댓글도 함께 삭제한다.
    @Transactional
    public void deleteComment(String userId, Long postId, Long commentId) {
        lockPost(postId);

        Comment comment = commentRepository.findByIdAndPostId(commentId, postId)
                .orElseThrow(() -> new CommentNotFoundException("댓글을 찾을 수 없습니다."));

        if (!comment.getAuthorId().equals(userId)) {
            throw new CustomUnauthorizedException("본인 댓글만 삭제할 수 있습니다.");
        }

        List<Long> ids = commentRepository.findByPostIdAndParentIdOrderByCreatedAt(postId, commentId).stream()
                .map(Comment::getId)
                .collect(Collectors.toList());
        ids.add(commentId);
        commentRepository.deleteAllByIdInBatch(ids);

        postRepository.updateCommentCount(postId, commentRepository.countByPostId(postId).intValue());
    }

    // 같은 게시글의 댓글 등록과 삭제를 한 번에 하나씩 진행시킨다. (삭제하는 댓글에 대댓글이 달리지 않도록)
    // ※ 트랜잭션의 첫 조회여야 이후 조회가 먼저 끝난 요청의 결과를 본다.
    private void lockPost(Long postId) {
        postRepository.findByIdForUpdate(postId)
                .orElseThrow(() -> new PostNotFoundException("게시글이 존재하지 않습니다."));
    }

    // 특정 댓글의 대댓글 목록
    @Transactional(readOnly = true)
    public List<CommentResponseDTO> getReplies(Long postId, Long parentId) {
        return commentRepository.findByPostIdAndParentIdOrderByCreatedAt(postId, parentId)
                .stream()
                .map(comment -> convertToCommentDTO(comment))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<CommentResponseDTO> getComments(Long postId) {
        List<Comment> comments = commentRepository.findByPostIdOrderByCreatedAtAsc(postId);

        Map<Long, CommentResponseDTO> map = new HashMap<>();
        List<CommentResponseDTO> roots = new ArrayList<>();

        for (Comment c : comments) {
            CommentResponseDTO dto = convertToCommentDTO(c);
            map.put(c.getId(), dto);
            if (c.getParentId() == null) {
                roots.add(dto);
            }
        }

        for (Comment c : comments) {
            if (c.getParentId() != null) {
                CommentResponseDTO parent = map.get(c.getParentId());
                CommentResponseDTO child = map.get(c.getId());
                if (parent != null && child != null) {
                    parent.getChildren().add(child);
                }
            }
        }

        return roots;
    }

    private String resolveAuthorProfileUrl(User author) {
        return userProfileMediaRepository.findByUser(author)
                .map(u -> presignedUrlService.resolveProfileImageUrl(u.getMedia().getFileKey()))
                .orElse(null);
    }

    private CommentResponseDTO convertToCommentDTO(Comment comment) {
        User author = userRepository.findById(comment.getAuthorId()).orElse(null);

        // 탈퇴한 회원의 댓글도 남아 있다. 하나 때문에 목록 전체가 실패하지 않도록 이름만 바꿔 보여준다.
        if (author == null) {
            return CommentResponseDTO.from(comment, "탈퇴한 회원", null);
        }

        String authorNickname = author.getNickname();
        String profileUrl = resolveAuthorProfileUrl(author);

        return CommentResponseDTO.from(comment, authorNickname, profileUrl);
    }

}
