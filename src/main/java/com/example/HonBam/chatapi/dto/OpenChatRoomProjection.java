package com.example.HonBam.chatapi.dto;

import java.time.LocalDateTime;

public interface OpenChatRoomProjection {
    String getRoomUuid();
    String getName();
    Long getParticipantCount();
    LocalDateTime getLastMessageTime();
    Boolean getOpen();
    Boolean getAllowJoinAll();
}
