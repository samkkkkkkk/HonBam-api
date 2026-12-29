#!/bin/sh
# HTTPS 인증서를 처음 한 번 발급받는다. 도메인이 이 서버를 가리키고 80번 포트가 비어 있어야 한다.
set -eu
cd "$(dirname "$0")"

DOMAIN=$(sed -n 's/^DOMAIN=//p' .env)
CERTBOT_EMAIL=$(sed -n 's/^CERTBOT_EMAIL=//p' .env)
: "${DOMAIN:?.env에 DOMAIN을 적어 주세요}" "${CERTBOT_EMAIL:?.env에 CERTBOT_EMAIL을 적어 주세요}"

docker compose run --rm --no-deps -p 80:80 --entrypoint certbot certbot \
  certonly --standalone --non-interactive --agree-tos -m "$CERTBOT_EMAIL" -d "$DOMAIN"
