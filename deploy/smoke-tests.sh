#!/usr/bin/env bash
# 실제 서버 없이 기동 검사 실패의 원인 표시와 요청·응답 값 비노출을 확인한다.
set -euo pipefail
cd "$(dirname "$0")"
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export fixture RELEASE_TAG=test-42-1 GITHUB_RUN_ID=42 GITHUB_RUN_ATTEMPT=1

docker() {
  case "$*" in
    *'up -d'*) [[ $scenario != startup ]] ;;
    *'down -v') echo done > "$fixture/cleanup" ;;
    *'logs --no-color'*) if [[ $scenario == log ]]; then cat "$fixture/marker"; fi ;;
    *) return 1 ;;
  esac
}

curl() {
  local url=${!#} output
  while [[ $1 != -o ]]; do shift; done
  output=$2
  case "$url" in
    */projects)
      if [[ $url == http:* ]]; then
        if [[ $scenario == redirect ]]; then echo '308 https://localhost/?code=private-fixture'
        else echo '308 https://localhost/projects'; fi
        return
      fi
      echo 'private-fixture' > "$output"
      if [[ $scenario != root ]]; then echo 'id="root"' >> "$output"; fi
      echo 200 ;;
    */api/auth/policy)
      echo 'private-fixture' > "$output"
      if [[ $scenario != policy ]]; then echo ci-v1 >> "$output"; fi
      echo 200 ;;
    */actuator/health) if [[ $scenario == actuator ]]; then echo 200; else echo 404; fi ;;
    */ws)
      case "$scenario" in
        timeout) echo 000; return 28 ;;
        websocket) echo 403 ;;
        *) echo 101; return 28 ;;
      esac ;;
    */google/callback*)
      echo "${url##*code=}" > "$fixture/marker"
      if [[ $scenario == callback ]]; then echo 500; else echo 303; fi ;;
    *) return 1 ;;
  esac
}
export -f docker curl

expect_failure() {
  : > "$fixture/cleanup"
  if scenario=$1 bash smoke.sh > "$fixture/result" 2>&1; then
    echo "Unexpected smoke success: $1" >&2
    exit 1
  fi
  grep -Fq "$2" "$fixture/result" || { echo "Missing diagnostic: $1" >&2; exit 1; }
  if grep -Eq 'private-fixture|yms-smoke-' "$fixture/result"; then exit 1; fi
  [[ -s $fixture/cleanup ]]
}

scenario=success bash smoke.sh
expect_failure startup 'Compose startup'
expect_failure root 'root element missing'
expect_failure policy 'expected policy ci-v1 missing'
expect_failure actuator 'Actuator: expected HTTP 404, got 200'
expect_failure redirect 'unexpected Location'
expect_failure timeout 'WebSocket: expected HTTP 101, curl exit 28 (HTTP 000)'
expect_failure websocket 'WebSocket: expected HTTP 101, got 403'
expect_failure callback 'Google callback: expected HTTP 303, got 500'
expect_failure log '인증 요청 값이 로그에 기록됐습니다.'
echo '기동 검사 진단 및 로그 비노출 검증 통과'
