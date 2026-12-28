package com.example.HonBam.interceptor;

import com.example.HonBam.auth.TokenUserInfo;
import com.example.HonBam.chatapi.dto.WsTicket;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Collections;

@Component
@RequiredArgsConstructor
@Slf4j
public class StompAuthInterceptor implements ChannelInterceptor {

    private static final String TICKET_KEY_PREFIX = "ws:ticket:";

    private static final String APP_PREFIX = "/app/";
    private static final String CHAT_ROOM_PREFIX = "/topic/chat.room.";
    private static final String READ_SUFFIX = ".read";
    private static final String CHAT_SUMMARY_PREFIX = "/topic/chat.summary.";
    private static final String NOTIFICATION_PREFIX = "/topic/notifications/";

    private final RedisTemplate<String, WsTicket> wsTicketRedisTemplate;
    private final ChatRoomUserRepository chatRoomUserRepository;

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            authenticate(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            authorizeSubscribe(accessor);
        } else if (SimpMessageType.MESSAGE.equals(accessor.getMessageType())) {
            // 클라이언트가 MESSAGE 프레임을 보내도 SEND와 똑같이 전달되므로 명령이 아닌 타입으로 확인
            authorizeSend(accessor);
        }

        return message;
    }

    // CONNECT: 1회용 티켓 검증 및 폐기
    private void authenticate(StompHeaderAccessor accessor) {
        String ticket = accessor.getFirstNativeHeader("ticket");

        if (ticket == null || ticket.isBlank()) {
            log.warn("STOMP CONNECT: 티켓 없음");
            throw new SecurityException("No ticket provided");
        }

        // GETDEL로 조회와 삭제를 원자적으로 처리 → 동시 CONNECT 재사용 방지
        WsTicket wsTicket = wsTicketRedisTemplate.opsForValue().getAndDelete(TICKET_KEY_PREFIX + ticket);

        if (wsTicket == null) {
            log.warn("STOMP CONNECT: 유효하지 않거나 만료된 티켓");
            throw new SecurityException("Invalid or expired ticket");
        }

        if (!ticket.equals(wsTicket.getTicket())) {
            log.warn("STOMP CONNECT: 티켓 uuid 불일치");
            throw new SecurityException("Ticket mismatch");
        }

        String userId = wsTicket.getUserId();
        if (userId == null) {
            log.warn("STOMP CONNECT: 티켓에 userId 없음");
            throw new SecurityException("Invalid payload ticket");
        }

        TokenUserInfo userInfo = new TokenUserInfo(userId, null);
        UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                userInfo, null,
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER"))
        );

        accessor.setUser(authentication);
        log.info("STOMP CONNECT 인증 성공: {}", userId);
    }

    // SEND: 로그인한 사용자가 서버의 메시지 처리 주소(/app)로 보내는 것만 허용
    // /topic, /queue로 보내면 서버 검증과 저장 없이 구독자에게 바로 전달됨
    private void authorizeSend(StompHeaderAccessor accessor) {
        String userId = extractUserId(accessor.getUser());
        if (userId == null) {
            log.warn("STOMP SEND 거부: 인증되지 않은 연결 dest={}", accessor.getDestination());
            throw new SecurityException("Unauthenticated send");
        }

        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith(APP_PREFIX)) {
            log.warn("STOMP SEND 거부: 허용되지 않은 목적지 user={}, dest={}", userId, destination);
            throw new SecurityException("Send not allowed");
        }
    }

    // SUBSCRIBE: 구독 대상에 대한 권한 검증
    private void authorizeSubscribe(StompHeaderAccessor accessor) {
        String userId = extractUserId(accessor.getUser());
        if (userId == null) {
            throw new SecurityException("Unauthenticated subscribe");
        }

        String destination = accessor.getDestination();
        if (destination == null) {
            throw new SecurityException("No destination");
        }

        if (destination.startsWith(CHAT_ROOM_PREFIX)) {
            String roomUuid = destination.substring(CHAT_ROOM_PREFIX.length());
            if (roomUuid.endsWith(READ_SUFFIX)) {
                roomUuid = roomUuid.substring(0, roomUuid.length() - READ_SUFFIX.length());
            }
            if (!chatRoomUserRepository.existsByRoom_RoomUuidAndUser_Id(roomUuid, userId)) {
                log.warn("STOMP SUBSCRIBE 거부: 참여자가 아님 user={}, room={}", userId, roomUuid);
                throw new SecurityException("Not a participant of this room");
            }
            return;
        }

        if (destination.startsWith(CHAT_SUMMARY_PREFIX)) {
            requireOwnChannel(userId, destination.substring(CHAT_SUMMARY_PREFIX.length()), destination);
            return;
        }

        if (destination.startsWith(NOTIFICATION_PREFIX)) {
            requireOwnChannel(userId, destination.substring(NOTIFICATION_PREFIX.length()), destination);
            return;
        }

        // 정의되지 않은 목적지는 차단
        log.warn("STOMP SUBSCRIBE 거부: 허용되지 않은 목적지 user={}, dest={}", userId, destination);
        throw new SecurityException("Subscription not allowed");
    }

    private void requireOwnChannel(String userId, String channelOwnerId, String destination) {
        if (!userId.equals(channelOwnerId)) {
            log.warn("STOMP SUBSCRIBE 거부: 타인 채널 user={}, dest={}", userId, destination);
            throw new SecurityException("Cannot subscribe to another user's channel");
        }
    }

    private String extractUserId(Principal principal) {
        if (principal instanceof UsernamePasswordAuthenticationToken) {
            Object p = ((UsernamePasswordAuthenticationToken) principal).getPrincipal();
            if (p instanceof TokenUserInfo) {
                return ((TokenUserInfo) p).getUserId();
            }
        }
        return null;
    }
}
