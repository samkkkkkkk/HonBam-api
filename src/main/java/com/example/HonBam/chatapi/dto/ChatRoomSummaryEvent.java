package com.example.HonBam.chatapi.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

/** 채팅방 목록에서 바뀐 값. 바뀌지 않은 값은 보내지 않는다. */
@Getter
@Builder
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ChatRoomSummaryEvent {
    private String roomUuid;
    private Long unReadCount;
    private Long lastMessageId;
    private String lastMessage;
    private LocalDateTime lastMessageTime;
}
