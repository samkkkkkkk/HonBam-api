package com.example.HonBam.chatapi.repository;

import com.example.HonBam.chatapi.dto.UnreadCountProjection;
import com.example.HonBam.chatapi.dto.UnreadSummaryProjection;
import com.example.HonBam.chatapi.entity.ChatMessage;
import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.ChatRoomUser;
import com.example.HonBam.userapi.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import javax.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public interface ChatRoomUserRepository extends JpaRepository<ChatRoomUser, Long> {
    List<ChatRoomUser> findByRoom(ChatRoom room);

    @Query("SELECT cru FROM ChatRoomUser cru " +
            "JOIN FETCH cru.user u " +
            "WHERE cru.room.id = :roomId")
    List<ChatRoomUser> findWithUserByRoomId(@Param("roomId") Long roomId);

    Optional<ChatRoomUser> findByRoomAndUser(ChatRoom room, User user);


    @Query("SELECT DISTINCT cru FROM ChatRoomUser cru " +
            "JOIN FETCH cru.room r " +
            "LEFT JOIN FETCH r.participants p " +
            "LEFT JOIN FETCH p.user " +
            "WHERE cru.user.id = :userId")
    List<ChatRoomUser> findUserByUserWithParticipants(@Param("userId") String userId);

    @Query("SELECT cru FROM ChatRoomUser cru WHERE cru.room = :room AND cru.user.id = :userId")
    Optional<ChatRoomUser> findByRoomAndUser_Id(@Param("room") ChatRoom room, @Param("userId") String userId);

    // 읽은 위치를 바꾸는 동안 행을 잠가, 같은 사람의 겹친 읽음 요청을 차례로 처리한다
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT cru FROM ChatRoomUser cru WHERE cru.room.id = :roomId AND cru.user.id = :userId")
    Optional<ChatRoomUser> findByRoomIdAndUserIdForUpdate(@Param("roomId") Long roomId, @Param("userId") String userId);

    long countByRoom(ChatRoom room);

    // 채팅방 참여자 여부 확인 (권한 검증용)
    boolean existsByRoom_IdAndUser_Id(Long roomId, String userId);

    boolean existsByRoom_RoomUuidAndUser_Id(String roomUuid, String userId);

    @Query("SELECT cru.user.id FROM ChatRoomUser cru WHERE cru.room.roomUuid = :roomUuid")
    Set<String> findUserIdsByRoomUuid(@Param("roomUuid") String roomUuid);

    @Query(value = "SELECT COUNT(cu.id) " +
            "FROM chat_room_user cu " +
            "WHERE cu.room_id = :roomId " +
            "AND (cu.last_read_message_id IS NULL OR cu.last_read_message_id < :messageId) " +
            "AND cu.user_id != :senderId", nativeQuery = true)
    long countUnreadUsersForMessage(@Param("roomId") Long roomId, @Param("messageId") Long messageId, @Param("senderId") String senderId);


    // 화면에 보여 줄 메시지만 집계한다 (방 전체를 집계하면 메시지 수에 비례해 느려짐)
    @Query(value = "SELECT m.id AS messageId, COUNT(cu.id) AS unreadCount " +
            "FROM chat_message m " +
            "JOIN chat_room_user cu ON cu.room_id = m.room_id " +
            "WHERE m.room_id = :roomId " +
            "AND m.id IN (:messageIds) " +
            "AND (cu.last_read_message_id IS NULL OR cu.last_read_message_id < m.id) " +
            "AND cu.user_id != m.sender_id " +
            "GROUP BY m.id", nativeQuery = true)
    List<UnreadCountProjection> countUnreadUsersForMessages(@Param("roomId") Long roomId,
                                                            @Param("messageIds") List<Long> messageIds);

    @Query(value = "SELECT cru.user_id AS userId, COUNT(m.id) AS unreadCount " +
            "FROM chat_room_user cru " +
            "LEFT JOIN chat_message m " +
            "ON cru.room_id = m.room_id " +
            "AND m.id > COALESCE(cru.last_read_message_id, 0) " +
            "AND m.sender_id <> cru.user_id " +
            "WHERE cru.room_id = :roomId " +
            "GROUP BY cru.user_id ", nativeQuery = true)
    List<UnreadSummaryProjection> countUnreadMessagesForEachUser(@Param("roomId") Long roomId);

    @Modifying
    @Query("UPDATE ChatRoomUser cru " +
            "SET cru.lastReadMessageId = :messageId " +
            "WHERE cru.room.id = :roomId AND cru.user.id = :userId")
    void updateLastReadMessageId(@Param("roomId") Long roomId,
                            @Param("userId") String userId,
                            @Param("messageId") Long messageId);

    @Modifying
    @Query("UPDATE ChatRoomUser cru " +
            "SET cru.lastReadMessageId = :messageId " +
            "WHERE cru.room.id = :roomId " +
            "AND cru.user.id = :userId " +
            "AND (cru.lastReadMessageId IS NULL OR cru.lastReadMessageId < :messageId)")
    void updateLastReadMessageIdIfNewer(@Param("roomId") Long roomId, @Param("userId") String userId, @Param("messageId") Long messageId);
}
