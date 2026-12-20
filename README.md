# HonBam API

홈텐딩(Home-tending)을 즐기는 사람들이 게시물을 공유하고 실시간으로 대화하는 소셜 플랫폼 **혼밤**의 API 서버입니다.

![Java](https://img.shields.io/badge/Java-11-007396?style=flat-square)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-2.7-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat-square&logo=mysql&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-DC382D?style=flat-square&logo=redis&logoColor=white)
![AWS S3](https://img.shields.io/badge/AWS%20S3-569A31?style=flat-square)

개인 프로젝트 · 1인 개발 · 2024.11 ~ 2026.12 · [프론트엔드 저장소](https://github.com/samkkkkkkk/HonBamProject)

> **현재 상태:** 로컬 환경에서 실행할 수 있으며, 공개 데모는 운영하지 않습니다. 실시간 채팅은 서버 한 대를 기준으로 동작합니다.

<!--
화면 자료: 아래 파일을 추가한 뒤 이 주석을 해제합니다.

## 화면

| 실시간 채팅 | SNS 피드 |
|---|---|
| ![실시간 채팅](assets/readme/chat.gif) | ![SNS 피드](assets/readme/feed.png) |

| 칵테일 레시피 | 구독 결제 |
|---|---|
| ![칵테일 레시피](assets/readme/recipe.png) | ![구독 결제](assets/readme/payment.png) |
-->

---

## 핵심 성과: 동시 메시지 저장 6건 → 100건

한 채팅방에 메시지 100건을 동시에 보내면 6건만 저장되던 문제를, 트랜잭션 경계를 다시 나눠 해결했습니다.

| 구조 | 저장된 메시지 | 결과 |
|---|---|---|
| 한 트랜잭션에서 메시지 INSERT + 채팅방 UPDATE | 6 / 100 | Deadlock (1213) |
| 채팅방 UPDATE만 `REQUIRES_NEW`로 분리 | 0 / 100 | Lock wait timeout (1205) |
| **메시지 INSERT를 먼저 커밋한 뒤 채팅방 UPDATE** | **100 / 100** | 교착 없음 |

- 6건과 100건은 당시 커밋을 스레드 20개로 20회씩 다시 측정한 중앙값입니다(6건은 5~7건 범위). 0건은 개발 당시의 기록입니다.
- 세 구조의 락 동작은 [`ChatRoomLockEvidenceTest`](src/test/java/com/example/HonBam/Chat/room/ChatRoomLockEvidenceTest.java)로 언제든 재현할 수 있습니다. MySQL 8.0 컨테이너에서 실행 순서를 고정하고 `performance_schema`의 락 정보를 확인합니다.

이후 같은 조건에서 전후를 측정하며 응답 시간도 줄였습니다.

| 항목 | 개선 전 | 개선 후 |
|---|---|---|
| 채팅 저장 p95 (참여자 50명, 동시 요청 20개) | 361ms (비동기 전환 직후) | **75ms** |
| 채팅 내역 조회 p50 (메시지 10만 건인 방) | 435ms | **5ms** |
| 팔로잉 피드 조회 p50 (게시물 10만 건) | 124ms · 쿼리 104회 | **15ms · 쿼리 5회** |

로컬 환경에서 서비스 계층을 직접 호출한 값입니다.

→ [원인과 해결 과정](#트러블슈팅) · [테스트 실행 방법](#테스트)

---

## 설계 결정

**WebSocket은 1회용 티켓으로 인증합니다.** 토큰이 HttpOnly 쿠키에 있어 JavaScript가 STOMP 헤더에 담을 수 없습니다. 그래서 쿠키로 인증하는 REST API에서 30초짜리 티켓을 발급하고, 연결할 때 Redis `GETDEL`로 조회와 폐기를 한 번에 처리합니다. 구독할 때는 채팅방 참여자인지, 본인 채널인지 다시 확인합니다.

→ [`StompAuthInterceptor`](src/main/java/com/example/HonBam/interceptor/StompAuthInterceptor.java) · [`WsTicketController`](src/main/java/com/example/HonBam/chatapi/api/WsTicketController.java)

**메시지 저장만 동기로 처리하고, 나머지는 커밋 이후로 미룹니다.** 안 읽은 수 집계, 브로드캐스트, 알림, 채팅방 갱신은 `@TransactionalEventListener(AFTER_COMMIT)`와 `@Async`로 실행합니다. 채팅방 UPDATE는 락을 쥐는 시간을 줄이기 위해 맨 마지막에 실행하고, 조건부 UPDATE를 써서 작업 순서가 뒤바뀌어도 마지막 메시지가 과거로 돌아가지 않습니다.

→ [`ChatMessageAsyncHandler`](src/main/java/com/example/HonBam/chatapi/event/ChatMessageAsyncHandler.java) · [`AsyncConfig`](src/main/java/com/example/HonBam/config/AsyncConfig.java) · [`ChatRoomRepository`](src/main/java/com/example/HonBam/chatapi/repository/ChatRoomRepository.java)

**Refresh Token은 한 번만 쓸 수 있습니다.** 원문 대신 SHA-256 해시만 저장하고, 재발급할 때 토큰 행을 잠가 같은 토큰이 동시에 쓰이는 것을 막습니다. 같은 토큰으로 20건을 동시에 요청하면 1건만 성공합니다. 이 잠금이 다른 사용자의 행까지 번지지 않도록 토큰 해시에 인덱스를 두었습니다. Redis에 키가 없으면 바로 거부하고, Redis에 장애가 났을 때만 DB로 검증합니다.

→ [`AuthService`](src/main/java/com/example/HonBam/auth/service/AuthService.java) · [`RefreshTokenRepository`](src/main/java/com/example/HonBam/auth/repository/RefreshTokenRepository.java)

**좋아요와 팔로우의 중복 요청은 행 잠금으로 순서대로 처리합니다.** 좋아요는 게시글 행, 팔로우는 요청자 행을 잠근 뒤 중복을 확인합니다. 같은 사용자의 좋아요 20건이 동시에 들어올 때 95%였던 오류율이 0%가 됐습니다.

**피드는 두 번에 나눠 조회합니다.** 게시글 ID를 먼저 페이징하고 미디어를 fetch join으로 다시 조회합니다. N+1이 사라지고, 컬렉션 fetch join과 페이징을 함께 쓸 때 생기는 메모리 페이징도 피할 수 있습니다. 목록 정렬에 맞는 인덱스도 추가했습니다.

→ [`LikeService`](src/main/java/com/example/HonBam/snsapi/service/LikeService.java) · [`FollowService`](src/main/java/com/example/HonBam/snsapi/service/FollowService.java) · [`PostService`](src/main/java/com/example/HonBam/snsapi/service/PostService.java)

**파일은 서버를 거치지 않고 S3로 바로 올립니다.** 서버는 10분간 유효한 Presigned URL만 발급합니다. 업로드 완료 요청을 받으면 `HeadObject`로 실제 파일이 있는지 확인하고, 용도별 허용 형식을 검사한 뒤 메타데이터를 저장합니다.

→ [`PresignedUrlService`](src/main/java/com/example/HonBam/upload/service/PresignedUrlService.java) · [`UploadService`](src/main/java/com/example/HonBam/upload/service/UploadService.java)

---

## 아키텍처

```mermaid
flowchart LR
    C["웹 클라이언트<br/>React · Vite"]

    subgraph APP["Spring Boot API 서버"]
        REST["REST API<br/>Spring Security · JWT"]
        WS["STOMP / SockJS<br/>내장 Simple Broker"]
        ASYNC["커밋 이후 비동기 처리<br/>전용 스레드 풀"]
    end

    DB[("MySQL 8.0")]
    R[("Redis")]
    S3[("AWS S3")]
    EXT["Kakao · Naver 로그인<br/>Toss Payments"]

    C <-->|"HTTP · HttpOnly 쿠키"| REST
    C <-->|"WebSocket · 1회용 티켓"| WS
    C <-->|"Presigned URL 업로드 · 조회"| S3
    REST --> DB
    REST -->|"Refresh Token · WS 티켓"| R
    REST -->|"업로드 확인"| S3
    REST <--> EXT
    WS -->|"메시지 저장"| DB
    WS -->|"티켓 확인 · 폐기"| R
    WS -.->|"커밋 후 이벤트"| ASYNC
    ASYNC -->|"채팅방 갱신"| DB
    ASYNC -->|"메시지 브로드캐스트"| WS
    ASYNC -->|"알림 발행"| R
    R -->|"알림 구독"| WS
```

Redis Pub/Sub은 알림 전달에 사용합니다. 채팅 메시지는 Spring 내장 브로커로 전달합니다.

---

## 주요 기능

| 기능 | 내용 | 패키지 |
|---|---|---|
| 인증 | 이메일 로그인, Kakao · Naver OAuth2, 토큰 재발급 | `auth` |
| 사용자 | 회원가입, 중복 확인, 프로필 | `userapi` |
| 채팅 | 1:1 · 그룹 · 오픈 채팅, 파일 전송, 커서 페이징, 안 읽은 수와 읽음 상태 | `chatapi` |
| SNS | 게시물, 댓글 · 대댓글, 좋아요, 팔로우, 오늘의 인증샷 | `snsapi` |
| 레시피 | 칵테일 레시피 조회 · 검색 | `recipeapi` |
| 결제 | Toss Payments 구독 결제 | `paymentsapi` |
| 알림 | 채팅 · 좋아요 · 팔로우 실시간 알림 | `notification` |
| 미디어 | Presigned URL 발급, 업로드 확인 | `upload` |
| 문의 게시판 | 게시글과 댓글 | `freeboardapi` |

서버를 실행하면 Swagger UI에서 전체 API를 볼 수 있습니다.

---

## 시작하기

**준비물**: JDK 17(소스 호환 버전은 11), Docker와 Docker Compose

### 1. 저장소 받기

```bash
git clone https://github.com/samkkkkkkk/HonBam-api.git
cd HonBam-api
chmod +x gradlew init/02_import.sh
```

macOS와 Linux에서는 레시피 초기 데이터의 줄바꿈이 LF이므로, 가져오기 스크립트도 맞춰 줍니다.

```bash
perl -pi -e 's/\\r\\n/\\n/' init/02_import.sh
```

### 2. MySQL과 Redis 실행

프로젝트 루트에 `.env` 파일을 만듭니다. `MYSQL_DATABASE`는 초기화 스크립트와 맞춰 `honbam`으로 둡니다.

```dotenv
MYSQL_DATABASE=honbam
MYSQL_USER=honbam
MYSQL_PASSWORD=원하는_비밀번호
MYSQL_ROOT_PASSWORD=원하는_비밀번호
```

```bash
docker compose up -d mysql redis
```

### 3. 애플리케이션 설정

`src/main/resources/application.yml`을 만듭니다. 비밀값이 들어가므로 저장소에는 포함하지 않습니다. 아래 예시에서 DB 비밀번호와 `jwt.secret`만 바꾸면 서버가 실행됩니다.

<details>
<summary><b>application.yml 예시 펼치기</b></summary>

```yaml
server:
  port: 8181

spring:
  datasource:
    url: jdbc:mysql://localhost:3307/honbam?serverTimezone=Asia/Seoul&characterEncoding=UTF-8
    username: honbam
    password: 원하는_비밀번호
  jpa:
    hibernate:
      ddl-auto: update
  data:
    redis:
      host: localhost
      port: 6379
  security:
    oauth2:
      client:
        registration:
          kakao:
            client-id: dummy
            client-secret: dummy
            authorization-grant-type: authorization_code
            client-authentication-method: client_secret_post
            redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
          naver:
            client-id: dummy
            client-secret: dummy
            authorization-grant-type: authorization_code
            redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
        provider:
          kakao:
            authorization-uri: https://kauth.kakao.com/oauth/authorize
            token-uri: https://kauth.kakao.com/oauth/token
            user-info-uri: https://kapi.kakao.com/v2/user/me
            user-name-attribute: id
          naver:
            authorization-uri: https://nid.naver.com/oauth2.0/authorize
            token-uri: https://nid.naver.com/oauth2.0/token
            user-info-uri: https://openapi.naver.com/v1/nid/me
            user-name-attribute: response

jwt:
  secret: BASE64_비밀키

auth:
  token:
    access-expire-minutes: 30
    refresh-expire-days: 14
  cookie:
    access:
      max-age-minutes: 30
      http-only: true
      secure: false # HTTPS 환경에서는 true
      same-site: Lax
      path: /
    refresh:
      max-age-days: 14
      http-only: true
      secure: false # HTTPS 환경에서는 true
      same-site: Lax
      path: /

app:
  oauth2:
    redirect:
      success: http://localhost:3000/oauth2/success
      failure: http://localhost:3000/oauth2/failure
  rabbitmq: # 현재 사용하지 않지만 값이 없으면 서버가 실행되지 않습니다
    stomp:
      host: localhost
      port: 61613
      username: guest
      password: guest
      virtual-host: /

kakao:
  client_id: dummy
  client_secret: dummy
  redirect_url: http://localhost:3000/oauth/redirected/HonBam

aws:
  s3:
    access-key: dummy
    secret-key: dummy
    region: ap-northeast-2
    bucket: dummy

payment:
  toss:
    test_client_api_key: dummy
    test_secret_api_key: dummy
    success_url: http://localhost:3000/success
    fail_url: http://localhost:3000/fail

upload:
  path: ./honbam_upload
```

</details>

`jwt.secret`에는 64바이트 이상의 값을 Base64로 인코딩해 넣습니다.

```bash
openssl rand -base64 64 | tr -d '\n'
```

아래 기능을 쓰려면 `dummy` 대신 직접 발급받은 값이 필요합니다.

| 기능 | 설정 |
|---|---|
| 소셜 로그인 | `spring.security.oauth2.client.registration.*`, `kakao.*` |
| 파일 업로드 | `aws.s3.*` |
| 구독 결제 | `payment.toss.*` |

### 4. 서버 실행

```bash
./gradlew bootRun
```

http://localhost:8181/swagger-ui/index.html 이 열리면 정상입니다. 화면까지 함께 보려면 [프론트엔드](https://github.com/samkkkkkkk/HonBamProject)를 실행하세요.

---

## 테스트

Docker만 켜져 있으면 실행할 수 있습니다. MySQL과 Redis는 Testcontainers가 띄우고 설정은 `src/test/resources/application.yml`을 쓰므로, 로컬 DB와 `application.yml`은 필요하지 않습니다.

```bash
./gradlew test
```

락 재현 테스트만 실행할 수도 있습니다.

```bash
./gradlew test --tests '*ChatRoomLockEvidenceTest'
```

실행이 끝나면 `build/lock-evidence/`에 락 상태와 InnoDB 교착 기록이 저장됩니다.

<details>
<summary><b>Docker 환경을 찾지 못한다는 오류가 날 때</b></summary>

Docker 29 이상에서는 Testcontainers가 사용할 API 버전을 지정합니다.

```bash
JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew test
```

Colima를 쓴다면 소켓 위치도 알려 줍니다.

```bash
export DOCKER_HOST=unix://$HOME/.colima/default/docker.sock
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

</details>

벤치마크는 기본으로 건너뜁니다. 실행하려면 Docker를 켜고 `BENCHMARK=true`를 지정합니다. 결과는 `build/benchmark/`에 저장됩니다.

```bash
BENCHMARK=true BENCH_OUT=$PWD/build/benchmark \
  ./gradlew test --rerun-tasks --tests '*ChatReadBenchmark'
```

JAR만 빌드하려면 `./gradlew build -x test`를 사용하세요.

---

## 트러블슈팅

<details>
<summary><b>1. 메시지를 동시에 보내면 Deadlock으로 저장에 실패하고, 해결 후에도 락 대기가 남음</b></summary>

**원인**

메시지를 INSERT하면 외래 키 검사 때문에 부모인 `chat_room` 행에 공유 락(S)이 걸립니다. 같은 트랜잭션이 이어서 그 행을 UPDATE하려면 배타 락(X)이 필요합니다. 두 트랜잭션이 모두 S 락을 쥔 채 서로의 해제를 기다리면서 교착 상태가 됐습니다.

**해결 과정**

1. 채팅방 UPDATE만 `REQUIRES_NEW`로 분리했지만 한 건도 저장되지 않았습니다. 바깥 트랜잭션이 S 락을 쥔 채 멈추고, 새 트랜잭션은 그 락이 풀리기를 기다렸기 때문입니다.
2. 메시지 INSERT를 먼저 커밋한 뒤 채팅방을 갱신하도록 바꿔 100건을 모두 저장했습니다.
3. 채팅방 갱신, 안 읽은 수 집계, 브로드캐스트, 알림을 커밋 이후의 비동기 작업으로 옮겼습니다. `last_message_id`가 더 클 때만 갱신해 순서가 뒤바뀌는 문제도 막았습니다.
4. 참여자 50명 기준으로 요청당 쿼리는 55회에서 3회로 줄었지만, 동시 요청의 p95는 399ms에서 361ms로 거의 줄지 않았습니다. 비동기 핸들러가 채팅방을 먼저 UPDATE하고 트랜잭션이 끝날 때까지 X 락을 쥐어, 다음 메시지의 INSERT가 기다렸기 때문입니다. UPDATE를 핸들러의 마지막으로 옮겨 p95를 75ms로 줄였습니다.
5. 비동기 큐가 가득 차면 요청 스레드가 후처리를 대신 실행했는데, 이미 커밋된 트랜잭션에 참여하면서 실패해 알림이 유실됐습니다. `REQUIRES_NEW`는 커넥션 풀이 10개일 때 커넥션을 쥔 채 하나를 더 기다리다 30초간 멈춰서 제외했습니다. 큐 크기 제한을 없애 작업이 거부되지 않게 했습니다.

</details>

<details>
<summary><b>2. Redis에 저장한 WebSocket 티켓의 검증이 항상 실패</b></summary>

**원인**

티켓의 `Instant` 필드를 직렬화하려고 직접 만든 `ObjectMapper`를 넣자 JSON에서 타입 정보(`@class`)가 빠졌습니다. 그 결과 티켓이 `WsTicket`이 아닌 `LinkedHashMap`으로 복원됐습니다.

**해결**

`JavaTimeModule`을 등록한 `Jackson2JsonRedisSerializer<WsTicket>`을 쓰는 티켓 전용 `RedisTemplate`을 분리했습니다. → [`RedisConfig`](src/main/java/com/example/HonBam/config/RedisConfig.java)

</details>

<details>
<summary><b>3. 비동기 핸들러에서 LazyInitializationException 발생</b></summary>

**원인**

핸들러에 트랜잭션이 없어서 Repository 호출이 끝나자마자 영속성 컨텍스트가 닫혔습니다. 그 뒤 지연 로딩 대상인 첨부파일(`Media`)에 접근하면서 예외가 났습니다.

**해결**

핸들러에 트랜잭션을 적용하고, `ChatMedia`와 `Media`를 fetch join으로 함께 조회합니다. 트랜잭션이 길어지면서 생긴 채팅방 락 대기는 1번의 4단계에서 해결했습니다. 다만 후처리 전체가 한 트랜잭션에 들어가 DB 커넥션을 더 오래 점유하므로, 조회 구간만 트랜잭션으로 좁히는 개선이 남아 있습니다. → [`ChatMediaRepository`](src/main/java/com/example/HonBam/chatapi/repository/ChatMediaRepository.java)

</details>

---

## 한계와 다음 단계

- **후처리 유실 가능성:** 밀린 후처리는 메모리에만 있어, 서버가 종료되면 이미 저장된 메시지의 브로드캐스트와 알림이 유실될 수 있습니다. Transactional Outbox 패턴을 검토하고 있습니다.
- **다중 서버 채팅:** 채팅 메시지는 서버 안의 내장 브로커로만 전달됩니다. 서버를 늘리려면 외부 메시지 브로커나 Redis Pub/Sub으로 메시지를 공유해야 합니다.
- **결제 트랜잭션:** Toss 승인 API 호출이 DB 트랜잭션 안에 있습니다. 호출과 저장을 분리하는 작업은 [`refactor/payment`](https://github.com/samkkkkkkk/HonBam-api/tree/refactor/payment) 브랜치에 있으며 아직 병합하지 않았습니다.
