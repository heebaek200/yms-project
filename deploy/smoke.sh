#!/usr/bin/env bash
# 운영 설정 파일 없이 CI 전용 DB에서 prod 기동과 Caddy 라우팅을 확인한다.
set -euo pipefail
cd "$(dirname "$0")"
export YMS_HOST=localhost DB_PASSWORD=ci-app DB_ROOT_PASSWORD=ci-root
export GOOGLE_OAUTH_CLIENT_ID=ci GOOGLE_OAUTH_CLIENT_SECRET=ci
export SPRING_MAIL_HOST=localhost SPRING_MAIL_PORT=587 SPRING_MAIL_USERNAME=ci SPRING_MAIL_PASSWORD=ci
export YMS_MAIL_FROM=ci@example.invalid YOUTUBE_DATA_API_KEY=ci YMS_POLICY_VERSION=ci-v1
AUTH_RATE_LIMIT_HMAC_KEY=$(openssl rand -base64 32)
export AUTH_RATE_LIMIT_HMAC_KEY
# Compose 보간 후 로컬 태그로 덮어쓴다. CI에서 운영 볼륨과 포트를 사용하지 않는다.
export WEB_IMAGE=unused API_IMAGE=unused WEB_SHA256=unused API_SHA256=unused
export GITHUB_SHA
dc() {
  docker compose -p "yms-ci-${GITHUB_RUN_ID:?}" -f compose.yaml -f - "$@" <<'YAML'
services:
  api:
    image: ghcr.io/heebaek200/yms-backend:${GITHUB_SHA:?}
  web:
    image: ghcr.io/heebaek200/yms-frontend:${GITHUB_SHA:?}
    ports: !override ["127.0.0.1:19443:443"]
YAML
}
trap 'dc down -v' EXIT
dc up -d --wait --wait-timeout 240
# localhost 인증서는 일회성 Caddy 내부 CA에서 발급된다.
curl -kfsS --retry 10 --retry-all-errors https://localhost:19443/projects | grep -q 'id="root"'
curl -kfsS https://localhost:19443/api/auth/policy | grep -q 'ci-v1'
[[ $(curl -ksS -o /dev/null -w '%{http_code}' https://localhost:19443/actuator/health) == 404 ]]
