package com.example.HonBam.chatapi.component;

import com.example.HonBam.chatapi.dto.ChatReadEvent;
import com.example.HonBam.chatapi.dto.ChatRoomSummaryEvent;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoomUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class ChatEventBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;

    // 메시지 본문 전송 (방 내부)
    public void sendChatMessage(String roomUuid, Object body) {
        messagingTemplate.convertAndSend("/topic/chat.room." + roomUuid, Map.of(
                "type", "MESSAGE",
                "body", body
        ));
        log.debug("[BROADCAST] chat.room.{} MESSAGE", roomUuid);
    }

    // 메시지 읽음 처리 (방 내부)
    public void sendReadUpdate(String roomUuid, ChatReadEvent event) {
        messagingTemplate.convertAndSend("/topic/chat.room." + roomUuid + ".read", Map.of(
                "type", "READ_UPDATE",
                "body", event
        ));
        log.debug("[BROADCAST] chat.room.{}.read READ_UPDATE", roomUuid);
    }

    // 채팅방 목록의 안 읽은 수 업데이트 (유저별)
    public void sendRoomSummaryUpdate(String userId, String roomUuid, long unReadCount) {
        sendRoomSummary(userId, ChatRoomSummaryEvent.builder()
                .roomUuid(roomUuid)
                .unReadCount(unReadCount)
                .build());
    }

    // 새 메시지가 왔을 때 참여자 전체의 채팅방 목록 업데이트
    public void broadcastNewMessageSummary(String roomUuid, List<ChatRoomUser> participants,
                                           Map<String, Long> unreadMap, ChatMessage message) {
        for (ChatRoomUser cru : participants) {
            String userId = cru.getUser().getId();
            // 보낸 사람의 안 읽은 수는 이 메시지로 바뀌지 않으므로 마지막 메시지만 보낸다
            Long unReadCount = userId.equals(message.getSenderId()) ? null : unreadMap.getOrDefault(userId, 0L);

            sendRoomSummary(userId, ChatRoomSummaryEvent.builder()
                    .roomUuid(roomUuid)
                    .unReadCount(unReadCount)
                    .lastMessageId(message.getId())
                    .lastMessage(message.toPreview())
                    .lastMessageTime(message.getTimestamp())
                    .build());
        }
    }

    private void sendRoomSummary(String userId, ChatRoomSummaryEvent event) {
        messagingTemplate.convertAndSend("/topic/chat.summary." + userId, Map.of(
                "type", "ROOM_SUMMARY_UPDATE",
                "body", event
        ));
        log.debug("[BROADCAST] chat.summary.{} ROOM_SUMMARY_UPDATE", userId);
    }
}
