package com.example.HonBam.snsapi.dto.request;

import com.example.HonBam.snsapi.entity.Comment;
import lombok.*;

import javax.validation.constraints.Size;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@ToString
public class CommentUpdateRequestDTO {
    @Size(max = Comment.MAX_CONTENT_LENGTH)
    private String content;
}
