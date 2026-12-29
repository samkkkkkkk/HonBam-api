package com.example.HonBam.chatapi.dto.request;

import lombok.Getter;
import lombok.Setter;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotEmpty;
import java.util.List;

@Getter
@Setter
public class InviteUserRequest {
    @NotEmpty
    private List<@NotBlank String> targetUserIds;
}
