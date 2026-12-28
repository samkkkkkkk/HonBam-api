package com.example.HonBam.chatapi.repository;

import com.example.HonBam.chatapi.dto.OpenChatRoomProjection;
import com.example.HonBam.chatapi.entity.ChatRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {
    Optional<ChatRoom> findByRoomUuid(String roomUuid);

    // 공개 채팅방 목록 (keyword가 null이면 전체). 참여자를 불러오지 않고 인원수만 집계한다 (N+1 방지)
    @Query("SELECT r.roomUuid AS roomUuid, r.customName AS name, COUNT(p) AS participantCount, " +
            "r.lastMessageTime AS lastMessageTime, r.open AS open, r.allowJoinAll AS allowJoinAll " +
            "FROM ChatRoom r LEFT JOIN r.participants p " +
            "WHERE r.open = true " +
            "AND (:keyword IS NULL OR r.customName LIKE CONCAT('%', :keyword, '%')) " +
            "GROUP BY r.id " +
            "ORDER BY r.id")
    List<OpenChatRoomProjection> findOpenRooms(@Param("keyword") String keyword);

    @Query("SELECT r FROM ChatRoom r " +
            "JOIN r.participants u1 " +
            "JOIN r.participants u2 " +
            "WHERE u1.user.id = :firstId " +
            "AND u2.user.id = :secondId " +
            "AND r.direct = true")
    Optional<ChatRoom> findDirectRoom(@Param("firstId") String firstId,
                                      @Param("secondId") String secondId);

    @Modifying
    @Query("UPDATE ChatRoom c " +
            "SET c.lastMessage = :msg, " +
            "c.lastMessageId = :messageId," +
            "c.lastMessageTime = :time " +
            "WHERE c.id = :roomId " +
           "AND (c.lastMessageId IS NULL OR c.lastMessageId < :messageId)")
    int updateLastMessage(@Param("roomId") Long roomId,
                          @Param("msg") String msg,
                          @Param("time") LocalDateTime time,
                          @Param("messageId") Long messageId);

}
