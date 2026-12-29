package com.example.HonBam.snsapi.dto.request;

import com.example.HonBam.snsapi.entity.Comment;
import lombok.*;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
@ToString
@Builder
public class CommentCreateRequestDTO {
    @NotBlank
    @Size(max = Comment.MAX_CONTENT_LENGTH)
    private String content;
    private Long parentId;
}
