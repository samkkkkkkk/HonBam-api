package com.example.HonBam.common;

import com.example.HonBam.chatapi.entity.ChatRoom;
import com.example.HonBam.chatapi.entity.ChatRoomUser;
import com.example.HonBam.chatapi.repository.ChatRoomRepository;
import com.example.HonBam.chatapi.repository.ChatRoomUserRepository;
import com.example.HonBam.userapi.entity.User;
import com.example.HonBam.userapi.repository.UserRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 채팅 테스트 데이터 생성기. 메시지 전송은 참여자만 할 수 있으므로 방과 참여자를 함께 만든다.
 */
@Component
public class ChatTestFixture {

    private final UserRepository userRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatRoomUserRepository chatRoomUserRepository;

    public ChatTestFixture(UserRepository userRepository,
                           ChatRoomRepository chatRoomRepository,
                           ChatRoomUserRepository chatRoomUserRepository) {
        this.userRepository = userRepository;
        this.chatRoomRepository = chatRoomRepository;
        this.chatRoomUserRepository = chatRoomUserRepository;
    }

    public List<User> createUsers(int count) {
        List<User> users = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            users.add(userRepository.save(User.builder()
                    .email(UUID.randomUUID() + "@test.com")
                    .password("test")
                    .userName("테스트" + i)
                    .nickname("테스트" + i)
                    .build()));
        }
        return users;
    }

    /** 첫 번째 사용자를 방장으로 하고 모두를 참여자로 등록한 그룹 채팅방을 만든다. */
    public ChatRoom createRoom(List<User> participants) {
        ChatRoom room = chatRoomRepository.save(ChatRoom.builder()
                .ownerId(participants.get(0).getId())
                .customName("test room")
                .direct(false)
                .open(false)
                .allowJoinAll(false)
                .build());

        for (User user : participants) {
            chatRoomUserRepository.save(ChatRoomUser.builder()
                    .room(room)
                    .user(user)
                    .build());
        }
        return room;
    }
}
