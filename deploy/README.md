# 배포

VM 한 대에 nginx, 백엔드, MySQL, Redis를 Docker Compose로 실행합니다. 이미지 파일은 Google Cloud Storage에 저장합니다.

| 파일 | 역할 |
|---|---|
| `docker-compose.yml` | 전체 구성. 외부에는 80, 443 포트만 엽니다 |
| `.env.example` | 비밀값 양식. `.env`로 복사해 채웁니다 |
| `application.yml` | 백엔드 운영 설정. 비밀값은 `.env`에서 받습니다 |
| `nginx/default.conf.template` | HTTPS, 프론트엔드 화면, 백엔드 연결 |
| `init-certificate.sh` | HTTPS 인증서 첫 발급. 이후에는 자동으로 갱신합니다 |

## 시작하기 전에

- Ubuntu 24.04 이상, 메모리 4GB VM
- 방화벽에서 80, 443 포트 허용
- 도메인의 A 레코드가 VM의 고정 IP를 가리킬 것

## 처음 배포하기

### 1. Docker 설치

```bash
sudo apt-get update
sudo apt-get install -y git docker.io docker-compose-v2 docker-buildx
sudo usermod -aG docker $USER
```

SSH 창을 닫고 다시 접속해야 `sudo` 없이 `docker`를 쓸 수 있습니다.

### 2. 저장소 받기

두 저장소가 같은 폴더에 나란히 있어야 합니다.

```bash
git clone https://github.com/samkkkkkkk/HonBam-api.git
git clone https://github.com/samkkkkkkk/HonBamProject.git
cd HonBam-api/deploy
```

### 3. 비밀값 넣기

```bash
cp .env.example .env
chmod 600 .env
nano .env
```

Cloud Storage 서비스 계정의 JSON 키는 브라우저 SSH의 **파일 업로드**로 올린 뒤 옮깁니다.

```bash
mkdir -p secrets
mv ~/올린_파일_이름.json secrets/gcs-key.json
chmod 600 secrets/gcs-key.json
```

### 4. 인증서 발급하고 실행

```bash
./init-certificate.sh
docker compose up -d --build
```

`docker compose ps`에서 모든 서비스가 `Up`이고 `https://도메인`이 열리면 정상입니다.

### 5. 이용권 상품 등록

백엔드가 처음 실행되면서 테이블을 만든 뒤 한 번만 실행합니다.

```bash
docker compose exec -T mysql sh -c \
  'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" --default-character-set=utf8mb4 "$MYSQL_DATABASE"' <<'SQL'
INSERT INTO hb_subscription (period, price, order_name)
VALUES (30, 10000, '1개월 구독권'), (180, 50000, '6개월 구독권'), (365, 90000, '1년 구독권');
SQL
```

## 운영

명령은 모두 `HonBam-api/deploy`에서 실행합니다.

| 할 일 | 명령 |
|---|---|
| 새 코드 반영 | `git pull && git -C ../../HonBamProject pull && docker compose up -d --build` |
| `.env` 값 반영 | `docker compose up -d --build` |
| `application.yml` 반영 | `docker compose restart api` |
| nginx 설정 반영 | `docker compose restart nginx` |
| 백엔드 로그 보기 | `docker compose logs -f --tail 200 api` |
| 메모리 사용량 보기 | `docker stats --no-stream` |

- `docker compose down -v`는 DB와 인증서까지 삭제합니다. 멈출 때는 `docker compose stop`을 사용합니다.
- `MYSQL_*` 비밀번호는 DB를 처음 만들 때만 적용됩니다. 나중에 `.env`만 바꾸면 백엔드가 DB에 접속하지 못합니다.

### 도메인 바꾸기

회원과 게시물은 그대로 남습니다. 로그인 쿠키는 도메인마다 따로라 사용자는 다시 로그인해야 합니다.

1. 새 도메인의 A 레코드를 VM의 고정 IP로 등록합니다.
2. 카카오의 콜백 주소와 JavaScript SDK 도메인, 버킷 CORS에 새 도메인을 **추가**합니다.
3. `.env`의 `DOMAIN`을 바꾸고 실행합니다. nginx가 80번 포트를 쓰고 있으면 인증서를 발급할 수 없어 잠시 멈춥니다.

```bash
docker compose build nginx
docker compose stop nginx
./init-certificate.sh
docker compose up -d
```

4. 새 도메인을 확인한 뒤 외부 서비스에서 예전 도메인을 지우고, 예전 인증서도 삭제합니다.

```bash
docker compose exec certbot certbot delete --cert-name 예전_도메인
```

## 문제가 생기면

| 증상 | 확인할 것 |
|---|---|
| 인증서 발급 실패 | 도메인이 VM IP를 가리키는지, 80번 포트가 열려 있고 다른 프로그램이 쓰고 있지 않은지 |
| 화면은 열리는데 API가 502 | `docker compose logs api`에서 백엔드가 시작됐는지 |
| 카카오 로그인 실패 | 콜백 주소가 `https://도메인/login/oauth2/code/kakao`와 똑같은지 |
| 이미지 업로드 실패 | 버킷 CORS 출처에 `https://도메인`이 있는지 |
| 맛집 지도가 나오지 않음 | 카카오 JavaScript SDK 도메인에 `https://도메인`이 있는지 |
