package com.example.HonBam.chatapi.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import java.util.List;

@Getter @Setter
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Builder
public class CreateRoomRequest {
    @Size(max = 255)
    private String name; // 방 이름

    @JsonProperty("isOpen")
    private boolean open;

    private boolean allowJoinAll;

    private List<@NotBlank String> participantIds;
}
