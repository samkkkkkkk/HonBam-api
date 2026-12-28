package com.example.HonBam.snsapi.dto.request;

import com.example.HonBam.snsapi.entity.Post;
import lombok.*;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import java.util.List;

@Getter
@NoArgsConstructor
@AllArgsConstructor
@ToString
@EqualsAndHashCode
@Builder
public class PostCreateRequestDTO {
    @NotBlank
    @Size(max = Post.MAX_CONTENT_LENGTH)
    private String content;
    private List<@NotNull Long> mediaIds;
}
