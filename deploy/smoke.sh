#!/usr/bin/env bash
# 운영 설정 파일 없이 CI 전용 DB에서 prod 기동과 Caddy 라우팅을 확인한다.
set -euo pipefail
cd "$(dirname "$0")"
# 호스트 환경 변수가 Compose의 시험용 값보다 우선하지 않도록 명시적으로 설정한다.
settings=$(bash test-env.sh)
while IFS= read -r setting; do export "$setting"; done <<< "$settings"
# Compose 보간 후 로컬 태그로 덮어쓴다. CI에서 운영 볼륨과 포트를 사용하지 않는다.
export WEB_IMAGE=unused API_IMAGE=unused WEB_SHA256=unused API_SHA256=unused
: "${RELEASE_TAG:?}"
dc() {
  docker compose -p "yms-ci-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}" -f compose.yaml -f - "$@" <<'YAML'
services:
  api:
    image: ghcr.io/heebaek200/yms-backend:${RELEASE_TAG:?}
  web:
    image: ghcr.io/heebaek200/yms-frontend:${RELEASE_TAG:?}
    ports: !override ["127.0.0.1:19080:80", "127.0.0.1:19443:443"]
YAML
}
# 응답 본문, 리디렉션 URL, 요청 헤더는 진단 로그에 포함하지 않는다.
fail() {
  echo "::error::Smoke check failed: $1" >&2
  exit 1
}

body=$(mktemp)
trap 'rm -f -- "$body"; dc down -v' EXIT

# 업그레이드 뒤 열린 연결에서 발생하는 curl 시간 초과만 허용한다.
check_http() {
  local label=$1 expected=$2 status code=0
  shift 2
  status=$(curl -ks --max-time 10 -o "$body" -w '%{http_code}' "$@") || code=$?
  if [[ $code != 0 && ! ($code == 28 && $expected == 101 && $status == 101) ]]; then
    fail "$label: expected HTTP $expected, curl exit $code (HTTP $status)"
  fi
  [[ $status == "$expected" ]] || fail "$label: expected HTTP $expected, got $status"
}

dc up -d --wait --wait-timeout 240 || fail 'Compose startup: services not ready'
# localhost 인증서는 일회성 Caddy 내부 CA에서 발급된다.
check_http 'React entry' 200 --retry 10 --retry-all-errors --fail https://localhost:19443/projects
grep -q 'id="root"' "$body" || fail 'React entry: HTTP 200 but root element missing'
check_http 'Policy API' 200 https://localhost:19443/api/auth/policy
# 파싱 오류에 응답 원문이 노출되지 않도록 종료 코드만 전달한다.
node -e '
  const body = require("node:fs").readFileSync(0, "utf8");
  let response;
  try { response = JSON.parse(body); } catch { process.exit(10); }
  if (response?.success !== true) process.exit(11);
  if (response.data?.policyVersion !== process.argv[1]) process.exit(12);
' "${YMS_POLICY_VERSION:?}" < "$body" || case $? in
  10) fail 'Policy API: HTTP 200 but invalid JSON' ;;
  11) fail 'Policy API: HTTP 200 but expected success=true' ;;
  12) fail "Policy API: HTTP 200 but expected data.policyVersion=$YMS_POLICY_VERSION" ;;
  *) fail 'Policy API: response validation could not run' ;;
esac
check_http 'Actuator' 404 https://localhost:19443/actuator/health

redirect=$(curl -s --max-time 10 -o /dev/null -w '%{http_code} %{redirect_url}' http://localhost:19080/projects) ||
  fail "HTTPS redirect: expected HTTP 308, curl exit $?"
[[ ${redirect%% *} == 308 ]] || fail "HTTPS redirect: expected HTTP 308, got ${redirect%% *}"
[[ $redirect == '308 https://localhost/projects' ]] || fail 'HTTPS redirect: unexpected Location for /projects'

# 업그레이드 후 열린 연결의 대기 시간만 제한한다. 101 응답 이전의 시간 초과는 실패다.
check_http 'WebSocket' 101 --http1.1 --max-time 3 \
  -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Version: 13' \
  -H "Sec-WebSocket-Key: $(openssl rand -base64 16)" -H 'Origin: https://localhost' \
  https://localhost:19443/ws

# 실제 인증 정보 대신 요청마다 고유한 표식을 보내고 로그 본문은 CI에 출력하지 않는다.
marker="yms-smoke-$(openssl rand -hex 12)"
check_http 'Google callback' 303 -H "Authorization: Bearer $marker-header" -H "Cookie: token=$marker-cookie" \
  "https://localhost:19443/api/auth/google/callback?code=$marker-query"
logs=$(dc logs --no-color api web 2>&1) || fail 'Cannot read API and web logs'
if [[ $logs == *"$marker"* ]]; then
  fail '인증 요청 값이 로그에 기록됐습니다.'
fi
