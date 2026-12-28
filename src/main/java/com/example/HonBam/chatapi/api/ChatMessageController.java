package com.example.HonBam.chatapi.api;

// import com.example.HonBam.chatapi.component.RedisPublisher; // RabbitMQ 사용으로 RedisPublisher 제거

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.chatapi.dto.request.ChatMessageRequest;
import com.example.HonBam.chatapi.dto.response.ChatMessageResponseDTO;
import com.example.HonBam.chatapi.service.ChatMessageService;
import com.example.HonBam.exception.UserNotFoundException;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import java.security.Principal;
import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("api/chat/messages")
@Validated // 쿼리 파라미터의 @Min, @Max를 검사한다
public class ChatMessageController {

    private final ChatMessageService chatMessageService;
    private final SimpMessagingTemplate messagingTemplate;
    private final UserRepository userRepository; // UserRepository 주입

    // 채팅방 기존 메시지 목록 조회
    @GetMapping
    public ResponseEntity<List<ChatMessageResponseDTO>> getMessages(
            @RequestParam("roomUuid") String roomUuid,
            @AuthenticationPrincipal TokenUserInfo userInfo
    ) {

        if (userInfo == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<ChatMessageResponseDTO> messages = chatMessageService.getMessagesByRoom(roomUuid, userInfo.getUserId());
        return ResponseEntity.ok(messages);

    }

//    // 메시지 목록 페이징 처리
//    @GetMapping("/page")
//    public ResponseEntity<List<ChatMessageResponseDTO>> getMessagesPage(
//            @RequestParam Long roomId,
//            @RequestParam(defaultValue = "1") int page,
//            @RequestParam(defaultValue = "50") int size
//    ) {
//        List<ChatMessageResponseDTO> messages = chatMessageService.getMessageNative(roomId, page, size);
//        return ResponseEntity.ok(messages);
//
//    }


    @GetMapping("/cursor")
    public ResponseEntity<List<ChatMessageResponseDTO>> getMessagesCursor(
            @RequestParam("roomUuid") String roomUuid,
            @RequestParam(value = "cursorId", required = false) Long cursorId,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size,
            @AuthenticationPrincipal TokenUserInfo userInfo
    ) {

        if (userInfo == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<ChatMessageResponseDTO> messages = chatMessageService.getMessagesCursor(roomUuid, userInfo.getUserId(), cursorId, size);
        return ResponseEntity.ok(messages);
    }

    @MessageMapping("/chat/send")
    public void sendMessage(@Payload ChatMessageRequest request,
                            Principal principal) {
        if (!(principal instanceof UsernamePasswordAuthenticationToken)) {
            log.warn("메시지 전송: 인증되지 않은 사용자입니다.");
            return;
        }

        TokenUserInfo user = (TokenUserInfo) ((UsernamePasswordAuthenticationToken) principal).getPrincipal();
        User sender = userRepository.findById(user.getUserId()).orElseThrow(() -> new UserNotFoundException("사용자를 찾을 수 없습니다."));

        chatMessageService.saveMessage(request, sender.getId(), sender.getNickname());
    }
}