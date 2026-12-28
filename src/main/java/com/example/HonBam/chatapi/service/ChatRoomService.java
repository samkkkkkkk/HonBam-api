package com.example.HonBam.chatapi.service;

import com.example.HonBam.exception.BadRequestException;
import com.example.HonBam.chatapi.component.ChatEventBroadcaster;
import com.example.HonBam.chatapi.dto.ChatReadEvent;
import com.example.HonBam.chatapi.dto.request.CreateRoomRequest;
import com.example.HonBam.chatapi.dto.response.ChatJoinResponse;
import com.example.HonBam.chatapi.dto.response.ChatRoomListResponseDTO;
import com.example.HonBam.chatapi.dto.response.ChatRoomResponse;
import com.example.HonBam.chatapi.dto.response.OpenChatRoomResponseDTO;
import com.example.HonBam.chatapi.entity.*;
import com.example.HonBam.chatapi.repository.ChatMessageRepository;
import com.example.HonBam.chatapi.repository.ChatReadRepository;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.chatapi.scheduler.ChatReadFlushScheduler;
import com.example.HonBam.exception.ChatRoomAccessException;
import com.example.HonBam.exception.ChatRoomNotFoundException;
import com.example.HonBam.exception.ChatRoomValidationException;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static java.util.Comparator.comparing;
import static java.util.Comparator.reverseOrder;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChatRoomService {

    private final ChatRoomRepository chatRoomRepository;
    private final ChatRoomUserRepository chatRoomUserRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatReadRepository chatReadRepository;
    private final UserRepository userRepository;
    private final RedisTemplate<String, Object> redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final ChatEventBroadcaster broadcaster;

    public ChatRoom findByRoomUuid(String uuid) {
        return chatRoomRepository.findByRoomUuid(uuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("존재하지 않는 채팅방입니다."));
    }

    @Transactional
    public ChatRoomResponse createRoom(String requesterId, CreateRoomRequest dto) {

        // 같은 사람을 두 번 보내도 한 번만 추가한다
        List<String> participantIds = dto.getParticipantIds() == null ? List.of()
                : dto.getParticipantIds().stream().distinct().collect(Collectors.toList());

        if (participantIds.contains(requesterId)) {
            throw new ChatRoomAccessException("본인을 채팅방에 초대할 수 없습니다.");
        }
        if (!dto.isOpen() && participantIds.isEmpty()) {
            throw new ChatRoomValidationException("일반 채팅방을 생성할 때 최소 1명 이상의 참여자가 필요합니다.");
        }

        boolean isDirect = !dto.isOpen() && participantIds.size() == 1;

        if (isDirect) {
            String targetId = participantIds.get(0);

            // 락을 걸고 확인, 이미 있으면 그 방을 바로 리턴
            ChatRoom existingRoom = checkDirectRoomExistence(requesterId, targetId);
            if (existingRoom != null) {
                return ChatRoomResponse.builder()
                        .roomUuid(existingRoom.getRoomUuid())
                        .name(resolveDisplayName(existingRoom, requesterId))
                        .ownerId(existingRoom.getOwnerId())
                        .direct(existingRoom.isDirect())
                        .open(existingRoom.isOpen())
                        .createdAt(existingRoom.getCreatedAt())
                        .allowJoinAll(existingRoom.isAllowJoinAll())
                        .build();
            }
        }
        // 오픈 채팅방은 반드시 이름 지정해야 함
        if (dto.isOpen() && (dto.getName() == null || dto.getName().isBlank())) {
            throw new ChatRoomValidationException("오픈 채팅방은 이름을 필수로 입력해야 합니다.");
        }

        ChatRoom room = ChatRoom.builder()
                .ownerId(requesterId)
                .customName(dto.getName() != null && !dto.getName().isBlank() ? dto.getName() : null)
                .direct(isDirect)
                .open(dto.isOpen())
                .allowJoinAll(dto.isOpen() && dto.isAllowJoinAll())
                .build();

        chatRoomRepository.save(room);

        // 생성자 추가
        User requester = userRepository.findById(requesterId)
                .orElseThrow(() -> new UserNotFoundException("요청자를 찾을 수 없습니다."));
        chatRoomUserRepository.save(ChatRoomUser.builder()
                .room(room)
                .user(requester)
                .build());

        // 참여자들 추가
        for (String targetUserId : participantIds) {
            User target = userRepository.findById(targetUserId)
                    .orElseThrow(() -> new UserNotFoundException("대상자가 없습니다: " + targetUserId));

            chatRoomUserRepository.save(ChatRoomUser.builder()
                    .room(room)
                    .user(target)
                    .build());
        }

        // direct -> group 자동 변환
        long count = chatRoomUserRepository.countByRoom(room);
        room.convertToGroup(count, dto.getName());

        return ChatRoomResponse.builder()
                .roomUuid(room.getRoomUuid())
                .name(resolveDisplayName(room, requesterId))
                .ownerId(room.getOwnerId())
                .direct(room.isDirect())
                .open(room.isOpen())
                .createdAt(room.getCreatedAt())
                .allowJoinAll(room.isAllowJoinAll())
                .build();

    }

    @Transactional
    public ChatRoom checkDirectRoomExistence(String user1Id, String user2Id) {
        String firstId = user1Id.compareTo(user2Id) < 0 ? user1Id : user2Id;
        String secondId = user1Id.compareTo(user2Id) < 0 ? user2Id : user1Id;

        userRepository.findByIdWithLock(firstId);
        userRepository.findByIdWithLock(secondId);

        return chatRoomRepository.findDirectRoom(firstId, secondId)
                .orElse(null);
    }

    
    // 기존 채팅방에 유저 초대
    @Transactional
    public void inviteUser(String roomUuid, String requesterId, List<String> targetUserIds) {
        // 대상자 행 락 획득 (같은 사람의 동시 초대 · 입장을 직렬화, 교착을 막기 위해 ID 순서로)
        // ※ 트랜잭션의 첫 조회여야 함 (MySQL REPEATABLE READ에서 이후 조회가 최신 커밋을 보도록)
        targetUserIds.stream().sorted().forEach(userRepository::findByIdWithLock);

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("채팅방 없음"));

        // 방장이나 참여자만 초대 가능
        boolean isParticipant = chatRoomUserRepository.findByRoomAndUser_Id(room, requesterId).isPresent();
        if (!isParticipant) {
            throw new ChatRoomAccessException("참여자만 초대 가능");
        }

        for (String targetUserId : targetUserIds) {
            // 대상 존재 여부 확인
            User target = userRepository.findById(targetUserId)
                    .orElseThrow(() -> new UserNotFoundException("대상자 없음: " + targetUserId));

            // 이미 참여중인지 확인
            if (chatRoomUserRepository.findByRoomAndUser(room, target).isEmpty()) {

                chatRoomUserRepository.save(ChatRoomUser.builder()
                        .room(room)
                        .user(target)
                        .build());
            }
        }

        // 3명 이상이면 direct -> group
        long count = chatRoomUserRepository.countByRoom(room);
        room.convertToGroup(count, room.getCustomName());


    }

    // 내가 참여중인 방 리스트
    public List<ChatRoomListResponseDTO> roomList(String userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        List<ChatRoomUser> joinedRooms = chatRoomUserRepository.findUserByUserWithParticipants(userId);

        return joinedRooms.stream()
                .map(roomUser -> {
                    ChatRoom room = roomUser.getRoom();

                    // 마지막 메시지
                    ChatMessage lastMessage = chatMessageRepository
                            .findTopByRoomOrderByTimestampDesc(room)
                            .orElse(null);

                    // 읽지 않은 메시지 수
                    Long lastReadMessageId = roomUser.getLastReadMessageId();
                    long unreadCount = (lastReadMessageId != null)
                            ? chatMessageRepository.countUnreadMessages(room.getId(), lastReadMessageId, userId)
                            : chatMessageRepository.countByRoomIdAndSenderIdNot(room.getId(), userId);

                    return ChatRoomListResponseDTO.builder()
                            .roomUuid(room.getRoomUuid())
                            .customName(room.getCustomName())
                            .name(resolveDisplayName(room, userId))
                            .participantCount(room.getParticipants().size())
                            .ownerId(room.getOwnerId())
                            .open(room.isOpen())
                            .direct(room.isDirect())
                            .allowJoinAll(room.isAllowJoinAll())
                            .lastMessage(lastMessage != null ? lastMessage.getContent() : null)
                            .lastMessageTime(lastMessage != null ? lastMessage.getTimestamp() : null)
                            .lastMessageId(lastMessage != null ? lastMessage.getId() : null)
                            .lastReadMessageId(lastReadMessageId)
                            .unReadCount(unreadCount)
                            .build();
                })
                .sorted(comparing(
                        (ChatRoomListResponseDTO r) ->
                                Optional.ofNullable(r.getLastMessageTime()).orElse(LocalDateTime.MIN),
                        reverseOrder()))
                .collect(Collectors.toList());
    }

    // 오픈 채팅방 리스트
    public List<OpenChatRoomResponseDTO> findOpenRooms(String keyword) {
        String searchKeyword = (keyword == null || keyword.isBlank()) ? null : keyword;

        return chatRoomRepository.findOpenRooms(searchKeyword).stream()
                .map(r -> OpenChatRoomResponseDTO.builder()
                        .roomUuid(r.getRoomUuid())
                        .name(r.getName())
                        .participantCount(r.getParticipantCount().intValue())
                        .lastMessageTime(r.getLastMessageTime())
                        .open(r.getOpen())
                        .allowJoinAll(r.getAllowJoinAll())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional
    public ChatRoomResponse startDirectChat(String requesterId, String targetUserId) {
        if (requesterId.equals(targetUserId)) {
            throw new ChatRoomAccessException("자기 자신과는 채팅할 수 없습니다.");
        }

        // 1. 기존 1:1 방이 있는지 확인 (두 사용자 행을 잠가, 동시에 시작해도 방이 하나만 생기게 한다)
        ChatRoom room = checkDirectRoomExistence(requesterId, targetUserId);
        if (room != null) {
            return ChatRoomResponse.builder()
                    .roomUuid(room.getRoomUuid())
                    .name(resolveDisplayName(room, requesterId))
                    .ownerId(room.getOwnerId())
                    .direct(true)
                    .createdAt(room.getCreatedAt())
                    .build();
        }

        // 2. 새로운 채팅방 생성
        ChatRoom newRoom = ChatRoom.builder()
                .ownerId(requesterId)
                .direct(true)
                .build();
        chatRoomRepository.save(newRoom);

        // 3. 참여자 추가
        User requester = userRepository.findById(requesterId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));
        User target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new UserNotFoundException("대상자를 찾을 수 없습니다."));

        chatRoomUserRepository.save(ChatRoomUser.builder().room(newRoom).user(requester).build());
        chatRoomUserRepository.save(ChatRoomUser.builder().room(newRoom).user(target).build());

        return ChatRoomResponse.builder()
                .roomUuid(newRoom.getRoomUuid())
                .ownerId(newRoom.getOwnerId())
                .name(target.getNickname())
                .direct(true)
                .createdAt(newRoom.getCreatedAt())
                .build();
    }

    @Transactional
    public void joinOpenRoom(String roomUuid, String userId) {
        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("채팅방이 없음"));
        if (!room.isOpen() || !room.isAllowJoinAll()) {
            throw new ChatRoomAccessException("이 방은 자유입장이 불가능합니다. 초대가 필요합니다.");
        }
        
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자 없음"));

        if (chatRoomUserRepository.findByRoomAndUser(room, user).isPresent()) {
            return; // 이미 참여 중이면 무시
        }

        // 참여 추가
        chatRoomUserRepository.save(ChatRoomUser.builder()
                .room(room)
                .user(user)
                .build());

        // direct + group 자동 전환
        long count = chatRoomUserRepository.countByRoom(room);
        room.convertToGroup(count, room.getCustomName());

    }

    // 채팅방 이름 가공 메서드
    private String resolveDisplayName(ChatRoom room, String requesterId) {
        // 사용자가 지정한 이름이 있으면 그 이름을 우선 사용
        // ("1:1 Chat"은 예전에 1:1 방을 만들 때 자동으로 넣던 값이라 이름으로 보지 않는다)
        if (room.getCustomName() != null && !room.getCustomName().isBlank()
                && !"1:1 Chat".equals(room.getCustomName())) {
            return room.getCustomName();
        }

        // 오픈 채팅
        if (room.isOpen()) {
            return "오픈 채팅방";
        }

        // 다리렉트 -> 상대방 이름
        if (room.isDirect()) {
            return room.getParticipants().stream()
                    .map(ChatRoomUser::getUser)
                    .filter(u -> !u.getId().equals(requesterId))
                    .map(User::getNickname)
                    .findFirst()
                    .orElse("1:1 채팅");
        }

        // 그룹 -> 참여자 전체 이름
        List<String> names = room.getParticipants().stream()
                .map(ChatRoomUser::getUser)
                .filter(u -> !u.getId().equals(requesterId))
                .map(User::getNickname)
                .collect(Collectors.toList());

        if (names.size() > 5) {
            return String.join(", ", names.subList(0, 5)) + " " + names.size();
        }

        return String.join(", ", names);
    }


    @Transactional
    public void updateLastMessage(String roomUuid, String userId, Long messageId) {
        markMessageAsRead(roomUuid, userId, messageId);
        log.info("[READ EVENT BROADCAST] -> STOMP /topic/chat.room.{}.read", roomUuid);
    }
 
    
    @Transactional
    public void markMessageAsRead(String roomUuid, String userId, Long messageId) {

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("채팅방을 찾을 수 없습니다."));

        ChatRoomUser participant = chatRoomUserRepository.findByRoomIdAndUserIdForUpdate(room.getId(), userId)
                .orElseThrow(() -> new ChatRoomAccessException("채팅방 참여자만 읽음 처리할 수 있습니다."));

        // 다른 방의 메시지 ID를 받으면 읽은 위치가 잘못 저장되므로 이 방의 메시지인지 확인한다
        ChatMessage message = chatMessageRepository.findById(messageId)
                .filter(m -> m.getRoom().getId().equals(room.getId()))
                .orElseThrow(() -> new BadRequestException("메시지를 찾을 수 없습니다."));

        if (message.getSenderId().equals(userId)) {
            log.debug("본인 메시지는 읽음 처리가 필요 없습니다. 받은 메시지Id={}", messageId);
            return;
        }

        Long previousMessageId = participant.getLastReadMessageId();
        if (previousMessageId != null && messageId <= previousMessageId) {
            return;
        }

        // lastReadMessageId 갱신
        chatRoomUserRepository.updateLastReadMessageIdIfNewer(room.getId(), userId, messageId);
        recordReads(room, userId, previousMessageId, messageId);

        // 읽지 않은 인원 수 계산
        long unreadUserCount = chatRoomUserRepository.countUnreadUsersForMessage(
                room.getId(), messageId, message.getSenderId());
        ChatReadEvent event = new ChatReadEvent(roomUuid, previousMessageId, messageId, unreadUserCount, userId);
        // 다른 사람의 안 읽은 메시지 수는 그대로이므로 읽은 사람의 목록만 갱신한다
        long unreadMessageCount = chatMessageRepository.countUnreadMessagesForRoomAndUser(room.getId(), userId);

        // 커밋 전에 알리면, 알림을 받고 바로 조회한 화면에 바뀌기 전 값이 보인다
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                broadcaster.sendReadUpdate(roomUuid, event);
                broadcaster.sendRoomSummaryUpdate(userId, roomUuid, unreadMessageCount);
            }
        });
    }

    // 새로 읽은 메시지를 DB에 기록 (소규모 방은 즉시, 대규모는 ChatReadFlushScheduler가 모아서 저장)
    private void recordReads(ChatRoom room, String userId, Long previousMessageId, Long messageId) {
        List<Long> messageIds = chatMessageRepository.findIdsBetweenAndNotSender(
                room.getId(), previousMessageId == null ? 0L : previousMessageId, messageId, userId);

        if (chatRoomUserRepository.countByRoom(room) <= 10) {
            chatReadRepository.saveReads(messageIds, userId, LocalDateTime.now());
            return;
        }

        String tempKey = ChatReadFlushScheduler.KEY_PREFIX + room.getId() + ":" + userId;
        redisTemplate.opsForSet().add(tempKey, messageIds.stream().map(String::valueOf).toArray());
        redisTemplate.expire(tempKey, 5, TimeUnit.MINUTES);
    }

    @Transactional
    public ChatJoinResponse joinRoom(String roomUuid, String userId) {
        // 입장하는 사용자 행 락 획득 (같은 사람의 동시 입장 · 초대를 직렬화)
        // ※ 트랜잭션의 첫 조회여야 함 (MySQL REPEATABLE READ에서 이후 조회가 최신 커밋을 보도록)
        User user = userRepository.findByIdWithLock(userId)
                .orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        ChatRoom room = chatRoomRepository.findByRoomUuid(roomUuid)
                .orElseThrow(() -> new ChatRoomNotFoundException("채팅방이 존재하지 않습니다."));

        Optional<ChatRoomUser> optCru = chatRoomUserRepository.findByRoomAndUser(room, user);

        ChatRoomUser cru;

        if (room.isOpen() && room.isAllowJoinAll()) {
            cru = optCru.orElseGet(() ->
                    chatRoomUserRepository.save(
                            ChatRoomUser.builder()
                                    .room(room)
                                    .user(user)
                                    .build()
                    ));
        } else {
            cru = optCru.orElseThrow(() -> new ChatRoomAccessException("참여자가 아닙니다."));
        }

        // 유저의 마지막 읽은 위치
        Long lastReadMessageId = cru.getLastReadMessageId();

        return ChatJoinResponse.builder()
                .roomUuid(roomUuid)
                .lastReadMessageId(lastReadMessageId)
                .build();

    }
}
