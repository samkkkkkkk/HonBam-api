package com.example.HonBam.chatapi.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatRoomListResponseDTO {
    private String roomUuid;
    private String customName;
    private String name; // 화면에 보여 줄 이름. 정한 이름이 없으면 상대방 닉네임
    private int participantCount;
    private String ownerId;
    private String lastMessage;
    private LocalDateTime lastMessageTime;
    private long unReadCount;
    private Long lastMessageId;
    
    // 사용자별 읽음 커서
    private Long lastReadMessageId;

    @JsonProperty("isDirect")
    private boolean direct;

    @JsonProperty("isOpen")
    private boolean open;

    private boolean allowJoinAll;

}
