package com.example.HonBam.chatapi.repository;

import com.example.HonBam.chatapi.entity.ChatRead;
import com.example.HonBam.chatapi.entity.ChatReadId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface ChatReadRepository extends JpaRepository<ChatRead, ChatReadId> {
    boolean existsById(ChatReadId id);

    // 한 번에 넘기는 ID가 너무 많으면 MySQL이 인덱스를 쓰지 않고 메시지 전체를 읽으므로 나눠서 저장한다
    default void saveReads(List<Long> messageIds, String userId, LocalDateTime readAt) {
        for (int from = 0; from < messageIds.size(); from += 1000) {
            insertReads(messageIds.subList(from, Math.min(from + 1000, messageIds.size())), userId, readAt);
        }
    }

    // 이미 저장된 기록과 삭제된 메시지·사용자는 건너뛴다
    @Transactional
    @Modifying
    @Query(value = "INSERT IGNORE INTO chat_read (message_id, user_id, read_at) " +
            "SELECT m.id, :userId, :readAt FROM chat_message m WHERE m.id IN (:messageIds)", nativeQuery = true)
    void insertReads(@Param("messageIds") List<Long> messageIds,
                     @Param("userId") String userId,
                     @Param("readAt") LocalDateTime readAt);

    @Modifying
    @Query("DELETE FROM ChatRead r WHERE r.id.userId = :userId")
    void deleteByUserId(@Param("userId") String userId);
}
