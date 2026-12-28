package com.example.HonBam.chatapi.scheduler;

import com.example.HonBam.chatapi.repository.ChatReadRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 참여자가 많은 방의 읽음 기록을 Redis에서 꺼내 DB에 저장한다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatReadFlushScheduler {

    // 뒤에 {roomId}:{userId}가 붙고, 값은 읽은 메시지 ID의 Set이다
    public static final String KEY_PREFIX = "chat:read:temp:";

    private final RedisTemplate<String, Object> redisTemplate;
    private final ChatReadRepository chatReadRepository;

    @Scheduled(fixedDelay = 60000)
    public void flushChatReads() {
        Set<String> keys = redisTemplate.keys(KEY_PREFIX + "*");
        if (keys == null) return;

        for (String key : keys) {
            try {
                flush(key);
            } catch (Exception e) {
                log.error("[FLUSH] 읽음 기록 저장 실패. key={}", key, e);
            }
        }
    }

    private void flush(String key) {
        Set<Object> members = redisTemplate.opsForSet().members(key);
        if (members == null || members.isEmpty()) return;

        String userId = key.substring(key.lastIndexOf(':') + 1);
        List<Long> messageIds = members.stream()
                .map(id -> Long.parseLong(id.toString()))
                .collect(Collectors.toList());
        chatReadRepository.saveReads(messageIds, userId, LocalDateTime.now());

        // 키를 통째로 지우면 저장하는 동안 새로 읽은 메시지가 사라지므로, 저장한 것만 지운다
        redisTemplate.opsForSet().remove(key, members.toArray());
        log.info("[FLUSH] chat reads flushed from {}", key);
    }
}
