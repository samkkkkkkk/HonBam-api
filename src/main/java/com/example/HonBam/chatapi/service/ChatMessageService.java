package com.example.HonBam.chatapi.service;

import com.example.HonBam.chatapi.dto.UnreadCountProjection;
import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.dto.response.ChatMessageResponseDTO;
import com.example.HonBam.chatapi.entity.ChatMedia;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.event.ChatMessageSavedEvent;
import com.example.HonBam.chatapi.repository.ChatMediaRepository;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.exception.ChatRoomNotFoundException;
import com.example.HonBam.upload.service.PresignedUrlService;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChatMessageService {

    private final ChatMessageRepository chatMessageRepository;
    private final ChatRoomUserRepository chatRoomUserRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final PresignedUrlService presignedUrlService;
    private final ChatRoomUpdateService chatRoomUpdateService;
    private final MessageSaveCoreService messageSaveCoreService;
    private final ChatMediaRepository chatMediaRepository;
    private final UserRepository userRepository;

    @Transactional
    public void saveMessage(ChatMessageRequest request, String senderId, String senderName) {

        // 메시지 저장
        ChatMessage saved = messageSaveCoreService.saveCore(request, senderId, senderName);

        // 비동기 처리 이벤트 발생
        eventPublisher.publishEvent(ChatMessageSavedEvent.of(saved));
    }

    // Cursor Before 방식
    @Transactional(readOnly = true)
    public List<ChatMessageResponseDTO> getMessagesCursor(String roomUuid, String userId, Long cursorId, int limit) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("채팅방을 찾을 수 없습니다."));
        validateParticipant(room, userId);

        List<ChatMessage> messages = chatMessageRepository.findMessagesBefore(room.getId(), cursorId, limit);
        return mapMessageWithDetails(messages, room.getId(), room.getRoomUuid());
    }

    private List<ChatMessageResponseDTO> mapMessageWithDetails(List<ChatMessage> messages, Long roomId, String roomUuid) {
        if (messages.isEmpty()) {
            return Collections.emptyList();
        }

        // 안읽음 카운트 조회
        Map<Long, Long> unreadMap = getUnreadCountMap(roomId, messages);

        // 미디어 파일 일괄 조회
        List<ChatMedia> allMedias = chatMediaRepository.findByMessageIn(messages);

        Map<Long, List<ChatMedia>> mediaMap = allMedias.stream()
                .collect(Collectors.groupingBy(cm -> cm.getMessage().getId()));

        Map<String, String> senderNames = getSenderNames(messages);

        // 4. DTO 변환 및 조립
        return messages.stream()
                .map(message -> {
                    long unreadCount = unreadMap.getOrDefault(message.getId(), 0L);
                    // 해당 메시지의 미디어 리스트를 가져옴 (없으면 빈 리스트)
                    List<ChatMedia> medias = mediaMap.getOrDefault(message.getId(), Collections.emptyList());

                    String senderName = senderNames.getOrDefault(message.getSenderId(), message.getSenderName());

                    return convertToDTO(message, senderName, roomUuid, unreadCount, medias);
                })
                .collect(Collectors.toList());
    }
    @Transactional(readOnly = true)
    public List<ChatMessageResponseDTO> getMessagesByRoom(String roomUuid, String userId) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("해당 채팅방을 찾을 수 없습니다."));
        validateParticipant(room, userId);

        Long roomId = room.getId();

        // 최근 메시지 50개만
        List<ChatMessage> messages = chatMessageRepository.findMessageWithPaging(roomId, 50, 0);

        return mapMessageWithDetails(messages, roomId, roomUuid);
    }

    // 채팅방 참여자만 메시지·첨부파일(Presigned GET URL) 조회 가능
    private void validateParticipant(ChatRoom room, String userId) {
        if (userId == null || !chatRoomUserRepository.existsByRoom_IdAndUser_Id(room.getId(), userId)) {
            throw new ChatRoomAccessException("채팅방 참여자만 메시지를 조회할 수 있습니다.");
        }
    }

    // 닉네임을 바꾸기 전에 보낸 메시지에도 지금 닉네임을 보여 준다. 탈퇴한 회원은 메시지에 저장된 이름을 쓴다.
    private Map<String, String> getSenderNames(List<ChatMessage> messages) {
        Set<String> senderIds = messages.stream().map(ChatMessage::getSenderId).collect(Collectors.toSet());

        return userRepository.findAllById(senderIds).stream()
                .filter(user -> user.getNickname() != null)
                .collect(Collectors.toMap(User::getId, User::getNickname));
    }

    // 안읽음 카운트 Map 생성 헬퍼
    private Map<Long, Long> getUnreadCountMap(Long roomId, List<ChatMessage> messages) {
        List<Long> messageIds = messages.stream()
                .map(ChatMessage::getId)
                .collect(Collectors.toList());

        return chatRoomUserRepository.countUnreadUsersForMessages(roomId, messageIds).stream()
                .collect(Collectors.toMap(
                        UnreadCountProjection::getMessageId,
                        UnreadCountProjection::getUnreadCount
                ));
    }

    // 단일 메시지 DTO 변환 (Presigned URL 생성 포함)
    private ChatMessageResponseDTO convertToDTO(ChatMessage message, String senderName, String roomUuid, long unreadCount, List<ChatMedia> medias) {

        // ChatMedia -> FileInfoDTO 변환 (여기서 Presigned URL을 생성합니다)
        List<ChatMessageResponseDTO.FileInfoDTO> fileDtos = medias.stream()
                .map(cm -> ChatMessageResponseDTO.FileInfoDTO.builder()
                        .mediaId(cm.getMedia().getId())
                        .fileUrl(presignedUrlService.generatePresignedGetUrl(cm.getMedia().getFileKey())) // URL 생성
                        .fileName(cm.getMedia().getFileKey())
                        .contentType(cm.getMedia().getContentType())
                        .fileSize(cm.getMedia().getFileSize())
                        .build())
                .collect(Collectors.toList());

        return ChatMessageResponseDTO.builder()
                .id(message.getId())
                .roomUuid(roomUuid)
                .senderId(message.getSenderId())
                .senderName(senderName)
                .messageType(message.getMessageType())
                .content(message.getContent())
                .timestamp(message.getTimestamp())
                .unReadUserCount(unreadCount)
                .files(fileDtos) // [중요] 파일 리스트 세팅
                .build();
    }


}
