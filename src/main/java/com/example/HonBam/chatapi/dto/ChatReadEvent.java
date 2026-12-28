package com.example.HonBam.chatapi.dto;

import lombok.*;
import org.springframework.web.bind.annotation.GetMapping;

@Getter
@Setter
@ToString
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class ChatReadEvent {
    private String roomUuid;
    private Long previousMessageId; // 이 메시지 다음부터 messageId까지 새로 읽었다. 처음 읽었으면 null
    private Long messageId;
    private Long unReadUserCount;
    private String readerId;
}
