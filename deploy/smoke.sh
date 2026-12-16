#!/usr/bin/env bash
# 운영 설정 파일 없이 CI 전용 DB에서 prod 기동과 Caddy 라우팅을 확인한다.
set -euo pipefail
cd "$(dirname "$0")"
# 호스트 환경 변수가 Compose의 시험용 값보다 우선하지 않도록 명시적으로 설정한다.
settings=$(bash test-env.sh)
while IFS= read -r setting; do export "$setting"; done <<< "$settings"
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
    ports: !override ["127.0.0.1:19080:80", "127.0.0.1:19443:443"]
YAML
}
trap 'dc down -v' EXIT
trap 'echo "Smoke check failed at line $LINENO" >&2' ERR
dc up -d --wait --wait-timeout 240
# localhost 인증서는 일회성 Caddy 내부 CA에서 발급된다.
curl -kfsS --retry 10 --retry-all-errors https://localhost:19443/projects | grep -q 'id="root"'
curl -kfsS https://localhost:19443/api/auth/policy | grep -q 'ci-v1'
[[ $(curl -ksS -o /dev/null -w '%{http_code}' https://localhost:19443/actuator/health) == 404 ]]

redirect=$(curl -fsS -o /dev/null -w '%{http_code} %{redirect_url}' http://localhost:19080/projects)
[[ $redirect == '308 https://localhost/projects' ]]

# 업그레이드 후 열린 연결의 대기 시간만 제한한다. 101 응답 이전의 시간 초과는 실패다.
status=$(curl -ks --http1.1 --max-time 3 -o /dev/null -w '%{http_code}' \
  -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Version: 13' \
  -H "Sec-WebSocket-Key: $(openssl rand -base64 16)" -H 'Origin: https://localhost' \
  https://localhost:19443/ws || [[ $? == 28 ]])
[[ $status == 101 ]]

# 실제 인증 정보 대신 요청마다 고유한 표식을 보내고 로그 본문은 CI에 출력하지 않는다.
marker="yms-smoke-$(openssl rand -hex 12)"
curl -kfsS -o /dev/null -H "Authorization: Bearer $marker-header" -H "Cookie: token=$marker-cookie" \
  "https://localhost:19443/api/auth/google/callback?code=$marker-query"
logs=$(dc logs --no-color api web 2>&1)
if [[ $logs == *"$marker"* ]]; then
  echo '인증 요청 값이 로그에 기록됐습니다.' >&2
  exit 1
fi
