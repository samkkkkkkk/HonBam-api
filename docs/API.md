# API 문서

[← README로 돌아가기](../README.md)

서버를 실행하면 http://localhost:8181/swagger-ui/index.html 에서 직접 호출할 수 있습니다.

[계정](#계정) · [채팅](#채팅) · [SNS](#sns) · [미디어](#미디어) · [결제](#결제) · [레시피](#레시피) · [실시간](#실시간-stomp)

## 인증

| 체계 | 전달 방식 | 적용 대상 |
|---|---|---|
| 로그인 | `access_token` 쿠키 또는 `Authorization: Bearer <JWT>` | 아래를 제외한 모든 API |
| 없음 | | `POST /api/auth/login`, `POST /api/auth/refresh`, `GET /api/recipe`, `GET /api/recipe/search`, `GET /api/sns/feed/explore`, `GET /api/sns/feed/today-shots`, `POST /api/upload/presigned/profile`, `GET /api/users/check`, `POST /api/users` |
| 소셜 로그인 | 브라우저 이동 | `/oauth2/authorization/kakao`, `/oauth2/authorization/naver` |

## 공통 오류

```json
{ "errorCode": "POST_NOT_FOUND", "message": "게시글을 찾을 수 없습니다." }
```

| 상태 | 의미 | errorCode |
|---|---|---|
| 400 | 입력값이 올바르지 않음 | 문자열로 응답 (채팅방 생성만 `CHAT_ROOM_NOT_VALIDATED`) |
| 401 | 인증 정보가 없거나 유효하지 않음 | `UNAUTHORIZED`, `ACCESS_TOKEN_EXPIRED`, `INVALID_JWT`, `INVALID_TOKEN_TYPE`, `INVALID_REFRESH_TOKEN` |
| 403 | 본인 소유가 아니거나 권한이 없음 | `NOT_OWNER`, `CHAT_ROOM_ACCESS_DENIED`, `MEDIA_ACCESS_DENIED`, `PAYMENT_ACCESS_DENIED` |
| 404 | 대상이 없음 | `USER_NOT_FOUND`, `CHAT_ROOM_NOT_FOUND`, `POST_NOT_FOUND`, `COMMENT_NOT_FOUND` |
| 500, 502 | 서버 오류, 외부 서비스 오류 | 문자열로 응답 |

## 계정

### 로그인

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/auth/login` | 로그인 | 200 (Set-Cookie: access_token, refresh_token), 400 비밀번호 오류, 404 사용자 없음 |
| POST | `/api/auth/logout` | 로그아웃 | 200 |
| POST | `/api/auth/refresh` | 토큰 재발급 (쿠키: refresh_token) | 200 (Set-Cookie: access_token, refresh_token), 401 유효하지 않은 Refresh Token, 404 사용자 없음 |
| GET | `/api/auth/verify` | 로그인 상태 확인 | 200 |

**요청: 로그인**

```json
{ "email": "honbam@example.com", "password": "password123" }
```

**응답: 로그아웃**

```json
{ "success": true }
```

**응답: 로그인 상태 확인**

```json
{ "authenticated": true }
```

### 회원

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| GET | `/api/users/check?value={value}&target={target}` | 중복 확인 (target: email, nickname) | 200, 400 지원하지 않는 항목 |
| POST | `/api/users` | 회원가입 | 200, 400 중복된 이메일 또는 닉네임·잘못된 프로필 이미지·잘못된 입력값 |
| GET | `/api/users/profile-image` | 프로필 이미지 조회 | 200 |
| DELETE | `/api/users/delete` | 회원 탈퇴 | 200 |
| GET | `/api/users/userinfo` | 내 정보 조회 | 200, 404 사용자 없음 |
| PATCH | `/api/users/userinfo` | 내 정보 수정 (보낸 항목만 변경) | 200, 400 중복된 닉네임·잘못된 프로필 이미지·잘못된 입력값, 404 사용자 없음 |

**응답: 중복 확인**

```json
true
```

**요청: 회원가입** (선택: nickname, phoneNumber, profileImageKey, address)

```json
{
  "email": "honbam@example.com",
  "nickname": "혼술러",
  "phoneNumber": "010-0000-0000",
  "password": "password123",
  "userName": "홍길동",
  "profileImageKey": "profile/2026-12-24/0c4e7a19-2d5b-4f83-a6c1-9e8d7b6a5f40.jpg",
  "address": "서울시 마포구"
}
```

**응답: 회원가입**

```json
{ "email": "honbam@example.com", "userName": "홍길동", "joinDate": "2026-12-24T21:30:00" }
```

**응답: 프로필 이미지 조회**

```json
{ "profileUrl": "https://..." }
```

**응답: 회원 탈퇴**

```text
회원 탈퇴가 정상적으로 처리되었습니다. {userId}님, 서비스를 이용해 주셔서 감사합니다.
```

**요청: 내 정보 수정** (모두 선택. `removeProfileImage`를 true로 보내면 프로필 사진을 지움)

```json
{
  "nickname": "하이볼한잔",
  "phoneNumber": "01000000000",
  "profileImageKey": "profile/2026-12-29/0c4e7a19-2d5b-4f83-a6c1-9e8d7b6a5f40.jpg",
  "removeProfileImage": false
}
```

**응답: 내 정보 조회, 내 정보 수정**

```json
{
  "id": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
  "userName": "홍길동",
  "address": "서울시 마포구",
  "phoneNumber": "010-0000-0000",
  "nickname": "혼술러",
  "userRole": "COMMON",
  "email": "honbam@example.com"
}
```

## 채팅

### 채팅방

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/chat/rooms` | 채팅방 생성 | 200, 400 참여자 없음·오픈 채팅방 이름 없음·이름 255자 초과, 403 본인을 초대함, 404 사용자 없음 |
| GET | `/api/chat/rooms` | 내 채팅방 목록 조회 | 200 |
| POST | `/api/chat/rooms/join?roomUuid={roomUuid}` | 채팅방 입장 | 200, 403 참여자가 아님, 404 채팅방 없음 |
| POST | `/api/chat/rooms/direct?targetUserId={targetUserId}` | 1대1 채팅 시작 | 200, 403 자기 자신과 채팅, 404 사용자 없음 |
| POST | `/api/chat/rooms/{roomUuid}/invite` | 채팅방 초대 | 200, 400 초대할 사용자 없음, 403 참여자가 아님, 404 채팅방 없음·사용자 없음 |
| GET | `/api/chat/rooms/invitees?keyword={keyword}&roomUuid={roomUuid}` | 초대할 사람 검색 (선택: keyword, roomUuid) | 200, 403 참여자가 아님 |
| GET | `/api/chat/rooms/open?keyword={keyword}` | 오픈 채팅방 목록 조회 (선택: keyword) | 200 |
| POST | `/api/chat/rooms/read?roomUuid={roomUuid}&messageId={messageId}` | 메시지 읽음 처리 | 200 (본문 없음), 400 메시지 없음, 403 참여자가 아님, 404 채팅방 없음 |

**요청: 채팅방 생성** (선택: name, allowJoinAll, isOpen)

```json
{
  "name": "퇴근 후 한잔",
  "allowJoinAll": true,
  "participantIds": ["4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33"],
  "isOpen": true
}
```

**응답: 채팅방**

```json
{
  "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
  "name": "퇴근 후 한잔",
  "ownerId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
  "allowJoinAll": true,
  "createdAt": "2026-12-24T21:30:00",
  "isDirect": false,
  "isOpen": true
}
```

**응답: 내 채팅방 목록 조회**

```json
[
  {
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "customName": null,
    "name": "혼술러",
    "participantCount": 2,
    "ownerId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
    "lastMessage": "오늘 뭐 마셔?",
    "lastMessageTime": "2026-12-24T21:30:00",
    "unReadCount": 3,
    "lastMessageId": 120,
    "lastReadMessageId": 117,
    "allowJoinAll": false,
    "isDirect": true,
    "isOpen": false
  }
]
```

**응답: 채팅방 입장**

```json
{ "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10", "lastReadMessageId": 117 }
```

**요청: 채팅방 초대**

```json
{ "targetUserIds": ["4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33"] }
```

**응답: 채팅방 초대**

```text
초대 성공
```

**응답: 초대할 사람 검색**

```json
[
  {
    "userId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
    "nickname": "혼술러",
    "profileImageUrl": "https://...",
    "joined": false
  }
]
```

**응답: 오픈 채팅방 목록 조회**

```json
[
  {
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "name": "퇴근 후 한잔",
    "participantCount": 8,
    "lastMessageTime": "2026-12-24T21:30:00",
    "allowJoinAll": true,
    "isOpen": true
  }
]
```

### 메시지

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| GET | `/api/chat/messages?roomUuid={roomUuid}` | 최근 메시지 조회 | 200, 403 참여자가 아님, 404 채팅방 없음 |
| GET | `/api/chat/messages/cursor?roomUuid={roomUuid}&cursorId={cursorId}&size=30` | 이전 메시지 조회 (선택: cursorId, size: 1~100) | 200, 400 size 범위 벗어남, 403 참여자가 아님, 404 채팅방 없음 |
| POST | `/api/ws-ticket` | WebSocket 티켓 발급 | 200, 503 티켓 저장 실패 |

**응답: 메시지**

```json
[
  {
    "id": 120,
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "senderId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
    "senderName": "혼술러",
    "messageType": "TEXT",
    "content": "오늘 뭐 마셔?",
    "files": [
      {
        "mediaId": 1,
        "fileUrl": "https://...",
        "fileName": "chat/2026-12-24/5a1d3c52-8f0e-4b7e-9d56-0b6f3f1f8a77.jpg",
        "contentType": "image/jpeg",
        "fileSize": 204800
      }
    ],
    "timestamp": "2026-12-24T21:30:00",
    "unReadUserCount": 1
  }
]
```

**응답: WebSocket 티켓 발급**

```json
{ "ticket": "3f0c1b7e-6a55-4c0e-9d3b-2f1f6f0a9c11" }
```

## SNS

### 게시글

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/sns/feed` | 게시글 등록 | 200, 400 빈 내용·20,000자 초과·첨부 파일 없음, 403 본인의 파일이 아님 |
| GET | `/api/sns/feed/{postId}` | 게시글 상세 조회 | 200, 404 게시글 없음 |
| GET | `/api/sns/feed/my?page=0&size=10` | 내 게시글 조회 (size: 1~100) | 200, 400 page·size 범위 벗어남 |
| GET | `/api/sns/feed?page=0&size=10` | 팔로잉 피드 조회 (size: 1~100) | 200, 400 page·size 범위 벗어남 |
| PUT | `/api/sns/feed/{postId}` | 게시글 수정 | 200, 400 20,000자 초과·첨부 파일 없음, 403 작성자가 아님·본인의 파일이 아님, 404 게시글 없음 |
| GET | `/api/sns/feed/user/{authorId}?page=0&size=10` | 사용자 게시글 조회 (size: 1~100) | 200, 400 page·size 범위 벗어남 |
| GET | `/api/sns/feed/explore?sort=popular&page=0&size=10` | 탐색 피드 조회 (sort: popular, recent, size: 1~100) | 200, 400 page·size 범위 벗어남 |
| DELETE | `/api/sns/feed/{postId}` | 게시글 삭제 (댓글, 좋아요 포함) | 200 (본문 없음), 403 작성자가 아님, 404 게시글 없음 |
| GET | `/api/sns/feed/today-shots?limit=10` | 오늘의 인증샷 조회 (limit: 1~100) | 200, 400 limit 범위 벗어남 |

**요청: 게시글 등록** (선택: mediaIds)

```json
{ "content": "오늘의 하이볼", "mediaIds": [15, 16] }
```

**응답: 게시글** (배열: 내 게시글 조회, 팔로잉 피드 조회, 사용자 게시글 조회, 탐색 피드 조회)

```json
{
  "postId": 7,
  "content": "오늘의 하이볼",
  "likeCount": 12,
  "commentCount": 3,
  "liked": true,
  "authorId": "7c5d9e02-1b4f-4a86-b3c7-52e8f1a0d944",
  "authorNickname": "혼술러",
  "authorProfileUrl": "https://...",
  "medias": [{ "mediaId": 15, "url": "https://...", "contentType": "image/jpeg", "sortOrder": 0 }],
  "createdAt": "2026-12-24T21:30:00"
}
```

**요청: 게시글 수정** (선택: content, mediaIds)

```json
{ "content": "오늘의 하이볼", "mediaIds": [15, 16] }
```

**응답: 오늘의 인증샷 조회**

```json
[
  {
    "postId": 7,
    "firstImageUrl": "https://...",
    "imageUrls": ["https://..."],
    "content": "오늘의 하이볼",
    "likeCount": 12,
    "authorNickname": "혼술러",
    "authorProfileUrl": "https://..."
  }
]
```

### 댓글

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/sns/posts/{postId}/comments` | 댓글 등록 | 200, 400 빈 내용·20,000자 초과·대댓글에 댓글 작성, 404 게시글 없음·댓글 없음 |
| PUT | `/api/sns/posts/{postId}/comments/{commentId}` | 댓글 수정 | 200, 400 빈 내용·20,000자 초과, 403 작성자가 아님, 404 댓글 없음 |
| DELETE | `/api/sns/posts/{postId}/comments/{commentId}` | 댓글 삭제 (대댓글 포함) | 200, 403 작성자가 아님, 404 게시글 없음·댓글 없음 |
| GET | `/api/sns/posts/{postId}/comments` | 댓글 목록 조회 | 200 |
| GET | `/api/sns/posts/{postId}/comments/replies/{parentId}` | 대댓글 목록 조회 | 200 |

**요청: 댓글 등록** (선택: parentId)

```json
{ "content": "맛있어 보여요", "parentId": null }
```

**응답: 댓글** (배열: 댓글 목록 조회, 대댓글 목록 조회)

```json
{
  "id": 31,
  "postId": 7,
  "authorId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
  "authorNickname": "혼술러",
  "authorProfileUrl": "https://...",
  "content": "맛있어 보여요",
  "parentId": null,
  "createdAt": "2026-12-24T21:30:00",
  "updatedAt": "2026-12-24T21:30:00",
  "children": []
}
```

**요청: 댓글 수정**

```json
{ "content": "맛있어 보여요" }
```

**응답: 댓글 삭제**

```text
댓글이 삭제되었습니다.
```

### 좋아요

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/sns/posts/{postId}/like` | 좋아요 등록 | 200, 404 게시글 없음 |
| DELETE | `/api/sns/posts/{postId}/like` | 좋아요 취소 | 200, 404 게시글 없음 |
| GET | `/api/sns/posts/{postId}/like` | 좋아요 여부 확인 | 200 |
| GET | `/api/sns/posts/{postId}/like-count` | 좋아요 수 조회 | 200 |

**응답: 좋아요 등록**

```json
{ "liked": true, "likeCount": 12 }
```

**응답: 좋아요 취소**

```json
{ "liked": false, "likeCount": 11 }
```

**응답: 좋아요 여부 확인**

```json
{ "liked": true }
```

**응답: 좋아요 수 조회**

```json
{ "likeCount": 12 }
```

### 팔로우

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| GET | `/api/sns/users/{userId}/profile` | SNS 프로필 조회 | 200, 404 사용자 없음 |
| POST | `/api/sns/users/{targetId}/follow` | 팔로우 등록 | 200, 400 자기 자신을 팔로우, 404 사용자 없음 |
| DELETE | `/api/sns/users/{targetId}/follow` | 팔로우 취소 | 200 |
| GET | `/api/sns/users/{targetId}/follow` | 팔로우 여부 확인 | 200 |
| GET | `/api/sns/users/{targetId}/followers` | 팔로워 목록 조회 | 200 |
| GET | `/api/sns/users/{targetId}/following` | 팔로잉 목록 조회 | 200 |

**응답: SNS 프로필 조회**

```json
{
  "userId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
  "nickname": "혼술러",
  "profileImageUrl": "https://...",
  "followerCount": 25,
  "followingCount": 18,
  "following": true,
  "postCount": 7
}
```

**응답: 팔로우 등록**

```json
{ "following": true, "followerCount": 25 }
```

**응답: 팔로우 취소**

```json
{ "following": false, "followerCount": 24 }
```

**응답: 팔로우 여부 확인**

```json
{ "following": true }
```

**응답: 팔로워 목록 조회, 팔로잉 목록 조회**

```json
[
  {
    "id": {
      "followerId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
      "followingId": "7c5d9e02-1b4f-4a86-b3c7-52e8f1a0d944"
    },
    "createdAt": "2026-12-24T21:30:00"
  }
]
```

## 미디어

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| POST | `/api/upload/presigned/profile` | 프로필 업로드 URL 발급 | 200, 400 파일 이름 없음·허용하지 않는 형식 또는 크기 |
| POST | `/api/upload/presigned` | 업로드 URL 발급 | 200, 400 파일 이름 없음·허용하지 않는 형식 또는 크기 |
| POST | `/api/upload/complete` | 업로드 완료 등록 | 200, 400 fileKey·purpose 없음·업로드되지 않은 파일·허용하지 않는 형식 또는 크기, 403 본인의 파일이 아님 |

**요청: 프로필 업로드 URL 발급**

```json
{ "fileName": "profile.jpg", "contentType": "image/jpeg", "fileSize": 204800 }
```

**응답: 프로필 업로드 URL 발급**

```json
{
  "uploadUrl": "https://...",
  "fileKey": "profile/2026-12-24/0c4e7a19-2d5b-4f83-a6c1-9e8d7b6a5f40.jpg",
  "fileName": null,
  "purpose": null
}
```

**요청: 업로드 URL 발급** (mediaPurpose: PROFILE, POST, CHAT)

```json
[
  {
    "fileName": "cocktail.jpg",
    "contentType": "image/jpeg",
    "mediaPurpose": "POST",
    "fileSize": 204800
  }
]
```

**응답: 업로드 URL 발급**

```json
[
  {
    "uploadUrl": "https://...",
    "fileKey": "post/2026-12-24/5a1d3c52-8f0e-4b7e-9d56-0b6f3f1f8a77.jpg",
    "fileName": "cocktail.jpg",
    "purpose": "POST"
  }
]
```

**요청: 업로드 완료 등록** (purpose: PROFILE, POST, CHAT)

```json
[{ "fileKey": "post/2026-12-24/5a1d3c52-8f0e-4b7e-9d56-0b6f3f1f8a77.jpg", "purpose": "POST" }]
```

**응답: 업로드 완료 등록**

```json
[
  {
    "mediaId": 15,
    "fileKey": "post/2026-12-24/5a1d3c52-8f0e-4b7e-9d56-0b6f3f1f8a77.jpg",
    "contentType": "image/jpeg",
    "fileSize": 204800
  }
]
```

## 결제

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| GET | `/api/tosspay/subscription` | 구독권 목록 조회 | 200 |
| POST | `/api/tosspay/info` | 결제 정보 저장 | 200, 400 orderId·method 없음·이미 사용한 주문 번호·구독권 없음·구독권 가격 불일치 |
| POST | `/api/tosspay/confirm` | 결제 승인 | 200, 400 주문 없음·주문 금액 불일치·구독권 없음, 403 본인의 결제가 아님, 502 토스 오류 |
| POST | `/api/tosspay/deposits/check` | 가상계좌 입금 확인 | 200 |
| POST | `/api/tosspay/cancel` | 결제 취소 | 200, 400 주문 없음, 403 본인의 결제가 아님, 502 토스 오류 |
| POST | `/api/tosspay/order/{orderKey}` | 주문 조회 | 200, 400 주문 없음, 403 본인의 결제가 아님 |

**응답: 구독권 목록 조회**

```json
[{ "subId": 1, "period": 30, "price": 9900, "orderName": "혼밤 프리미엄 1개월", "description": "한 달 구독권" }]
```

**요청: 결제 정보 저장**

```json
{ "amount": 9900, "orderId": "1c7e0b52-93d4-4f1a-8f0e-5b7a2d6c4e10", "method": "카드", "subId": 1 }
```

**응답: 결제 정보 저장**

```text
ok
```

**요청: 결제 승인** (선택: method)

```json
{
  "orderId": "1c7e0b52-93d4-4f1a-8f0e-5b7a2d6c4e10",
  "amount": 9900,
  "paymentKey": "tgen_20261224213000abcd1",
  "method": "카드"
}
```

**응답: 결제** (배열: 가상계좌 입금 확인)

```json
{
  "orderName": "혼밤 프리미엄 1개월",
  "paidAt": "2026-12-24T21:30:00",
  "method": "카드",
  "amount": 9900,
  "discount": 0,
  "paymentStatus": "DONE",
  "bank": null,
  "accountNumber": null,
  "depositDueAt": null,
  "orderId": "1c7e0b52-93d4-4f1a-8f0e-5b7a2d6c4e10"
}
```

**요청: 결제 취소**

```json
{ "orderId": "1c7e0b52-93d4-4f1a-8f0e-5b7a2d6c4e10" }
```

## 레시피

| 메서드 | 경로 | 설명 | 응답 |
|---|---|---|---|
| GET | `/api/recipe` | 레시피 목록 조회 | 200 |
| GET | `/api/recipe/search?name={name}` | 레시피 검색 | 200 |

**응답: 레시피**

```json
[
  {
    "dataId": 1,
    "cocktailName": "하이볼",
    "cocktailImg": "https://...",
    "recipe": "알콜 도수 13도/제조법 쉐이킹/글라스 칵테일/주재료 화이트럼 : 다크럼 = 30ml : 20ml",
    "recipeDetail": "/만드는 법/1. 얼음을 채운 쉐이커에 재료를 넣어준다."
  }
]
```

## 실시간 (STOMP)

| 구분 | 주소 | 설명 |
|---|---|---|
| CONNECT | `/ws-chat` (SockJS) | 헤더 `ticket: <발급받은 티켓>` |
| SEND | `/app/chat/send` | 메시지 전송 (로그인한 사용자만). `/topic` 등 다른 주소로 보내면 ERROR를 받고 연결이 끊긴다 |
| SUBSCRIBE | `/topic/chat.room.{roomUuid}` | 새 메시지 (참여자만) |
| SUBSCRIBE | `/topic/chat.room.{roomUuid}.read` | 읽음 상태 변경 (참여자만) |
| SUBSCRIBE | `/topic/chat.summary.{userId}` | 채팅방 목록 변경 (본인만) |
| SUBSCRIBE | `/topic/notifications/{userId}` | 알림 (본인만) |

**요청: 메시지 전송** (messageType: TEXT, FILE, IMAGE, VIDEO, SYSTEM)

```json
{
  "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
  "messageType": "TEXT",
  "content": "오늘 뭐 마셔?",
  "mediaIds": []
}
```

**수신: 새 메시지**

```json
{
  "type": "MESSAGE",
  "body": {
    "id": 120,
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "senderId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
    "senderName": "혼술러",
    "messageType": "TEXT",
    "content": "오늘 뭐 마셔?",
    "files": [],
    "timestamp": "2026-12-24T21:30:00",
    "unReadUserCount": 1
  }
}
```

**수신: 읽음 상태 변경**

```json
{
  "type": "READ_UPDATE",
  "body": {
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "previousMessageId": 117,
    "messageId": 120,
    "unReadUserCount": 0,
    "readerId": "7c5d9e02-1b4f-4a86-b3c7-52e8f1a0d944"
  }
}
```

**수신: 채팅방 목록 변경** (새 메시지. 보낸 사람에게는 unReadCount 없음)

```json
{
  "type": "ROOM_SUMMARY_UPDATE",
  "body": {
    "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10",
    "unReadCount": 3,
    "lastMessageId": 120,
    "lastMessage": "오늘 뭐 마셔?",
    "lastMessageTime": "2026-12-24T21:30:00"
  }
}
```

**수신: 채팅방 목록 변경** (메시지를 읽음)

```json
{
  "type": "ROOM_SUMMARY_UPDATE",
  "body": { "roomUuid": "9b2f6c1e-0d3a-4e55-8a57-1f0c2f9f7a10", "unReadCount": 0 }
}
```

**수신: 알림** (type: FOLLOW, LIKE, CHAT_MESSAGE)

```json
{
  "type": "LIKE",
  "data": {
    "type": "LIKE",
    "receiverId": "4028b2a1-6f0e-4c0b-9a51-7d1d0f6f2c33",
    "senderId": "7c5d9e02-1b4f-4a86-b3c7-52e8f1a0d944",
    "postId": 7,
    "commentId": null,
    "chatRoomUuId": null,
    "chatMessageId": null,
    "message": null,
    "timestamp": "2026-12-24T21:30:00",
    "meta": null
  }
}
```
