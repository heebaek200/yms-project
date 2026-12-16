#!/usr/bin/env bash
# 실제 Docker나 운영 경로에 접근하지 않고 백업 보존과 배포 중단 조건을 검증한다.
set -euo pipefail
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export trace="$tmp/calls"
export api="ghcr.io/heebaek200/yms-backend@sha256:$(printf '%064d' 1)"
export web="ghcr.io/heebaek200/yms-frontend@sha256:$(printf '%064d' 2)"

# sudo 호출만 대체하고 테스트가 모르는 명령은 실패시킨다.
sudo() {
  echo "$*" >> "$trace"
  case "$*" in
    *mysqldump*) echo "fixture $fixture"; [[ $failure != dump ]] ;;
    *'config -q') return 0 ;;
    *'config --images') printf '%s\n' "$api" "$web" ;;
    *'pull api web') [[ $failure != pull ]] ;;
    *'up -d '*) [[ $failure != up ]] ;;
    *'ps -q api') echo api ;;
    *'ps -q web') echo web ;;
    'docker inspect '*' api') echo "$api" ;;
    'docker inspect '*' web') if [[ $failure == digest ]]; then echo old; else echo "$web"; fi ;;
    *'/health/readiness') echo '{"status":"UP"}' ;;
    *flyway_schema_history*) echo 1 ;;
    *) return 1 ;;
  esac
}
export -f sudo
export failure=none fixture=first
for day in {1..7}; do echo old | gzip > "$tmp/yms-2000-01-0$day.sql.gz"; done
daily=$(bash backup.sh "$tmp" daily)
first=$(bash backup.sh "$tmp" release)
fixture=second
second=$(bash backup.sh "$tmp" release)
bash backup.sh "$tmp" daily >/dev/null
[[ $(gzip -dc "$daily") == 'fixture first' && $(gzip -dc "$first") == 'fixture first' ]]
[[ $(gzip -dc "$second") == 'fixture second' ]]
files=("$tmp"/yms-????-??-??.sql.gz)
[[ ${#files[@]} == 7 && ! -e "$tmp/yms-2000-01-01.sql.gz" ]]
if failure=dump bash backup.sh "$tmp" release; then exit 1; fi
files=("$tmp"/yms-release-*.sql.gz)
[[ ${#files[@]} == 2 ]]

for failure in pull up digest; do
  : > "$trace"
  if bash deploy.sh deploy > "$tmp/result" 2>&1; then exit 1; fi
  if grep -q 'health/readiness' "$trace"; then exit 1; fi
  if [[ $failure == pull ]] && grep -q 'up -d' "$trace"; then exit 1; fi
done
failure=none
bash deploy.sh deploy | grep 'deploy 성공'
echo '백업 보존 및 배포 중단 검사 통과'
