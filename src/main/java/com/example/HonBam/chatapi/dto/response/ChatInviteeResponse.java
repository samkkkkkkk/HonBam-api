package com.example.HonBam.chatapi.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** 채팅에 초대할 사람. 다른 회원에게 보이는 값이므로 이름, 이메일, 전화번호는 넣지 않는다. */
@Getter
@Builder
@AllArgsConstructor
public class ChatInviteeResponse {

    private String userId;
    private String nickname;
    private String profileImageUrl;
    private boolean joined; // 초대하려는 방에 이미 참여 중인지
}
