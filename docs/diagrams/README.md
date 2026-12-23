# 다이어그램

HonBam의 전체 구조와 주요 흐름입니다.

- [전체 구조](#전체-구조)
- [채팅 구조](#채팅-구조)
- [채팅 메시지 전송](#채팅-메시지-전송)
- [WebSocket 연결](#websocket-연결)
- [토큰 재발급](#토큰-재발급)
- [소셜 로그인](#소셜-로그인)

## 전체 구조

![브라우저, HonBam-api, MySQL, Redis, S3, 외부 서비스의 연결](architecture-overview.png)

## 채팅 구조

![채팅 메시지 전송과 WebSocket 티켓 발급에 참여하는 클래스](architecture-chat.png)

## 채팅 메시지 전송

메시지를 커밋한 뒤 나머지 작업을 비동기로 실행합니다. `chat_room` UPDATE는 락을 쥐는 시간을 줄이기 위해 맨 마지막에 실행합니다.

![메시지 저장, 커밋 후 브로드캐스트, 채팅방 갱신 순서](sequence-chat-send.png)

## WebSocket 연결

30초 동안 유효한 티켓을 발급하고, 연결할 때 `GETDEL`로 조회와 폐기를 한 번에 처리합니다. 구독할 때는 본인 채널인지, 채팅방 참여자인지 다시 확인합니다.

![1회용 티켓 발급, STOMP 연결, 구독 권한 확인 순서](sequence-ws-connect.png)

## 토큰 재발급

토큰 행을 잠근 뒤 폐기 여부를 확인하므로, 같은 토큰으로 동시에 요청해도 한 번만 성공합니다. Redis에 장애가 나면 5~7번을 건너뛰고 DB로 검증합니다.

![Access Token 만료부터 Refresh Token 교체, 요청 재시도까지의 순서](sequence-token-refresh.png)

## 소셜 로그인

같은 이메일로 동시에 가입하면 나중 요청은 먼저 저장된 회원을 다시 조회합니다.

![Kakao, Naver 로그인과 회원 생성, 토큰 저장 순서](sequence-oauth-login.png)
