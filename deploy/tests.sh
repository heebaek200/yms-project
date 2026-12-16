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
    *'down -v') return 0 ;;
    *'SELECT COUNT(*) FROM video_performances') echo 0 ;;
    *'SELECT COUNT(*) FROM users WHERE user_id = 901') echo "$users" ;;
    *'SELECT COUNT(*) FROM users')
      if [[ $failure == after-start ]] && grep -q 'health/readiness' "$trace"; then
        echo 1
      else
        echo "$users"
      fi ;;
    *'mysql -u "$MYSQL_USER" yms') cat >/dev/null ;;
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
for other in yms-prod-db-01 yms-1999-02-29 yms-9999-12-31; do
  echo keep > "$tmp/$other.sql.gz"
done
daily=$(bash backup.sh "$tmp" daily)
first=$(bash backup.sh "$tmp" release)
fixture=second
second=$(bash backup.sh "$tmp" release)
bash backup.sh "$tmp" daily >/dev/null
[[ $(gzip -dc "$daily") == 'fixture first' && $(gzip -dc "$first") == 'fixture first' ]]
[[ $(gzip -dc "$second") == 'fixture second' ]]
[[ ! -e "$tmp/yms-2000-01-01.sql.gz" ]]
for day in {2..7}; do [[ -s "$tmp/yms-2000-01-0$day.sql.gz" ]]; done
for other in yms-prod-db-01 yms-1999-02-29 yms-9999-12-31; do
  [[ $(cat "$tmp/$other.sql.gz") == keep ]]
done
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

# 복원 시 명시한 기대값을 API 기동 전후에 모두 확인해야 한다.
restore() {
  : > "$trace"
  bash deploy.sh restore-test "$first" "$PWD/release.env.example" "$@" > "$tmp/result" 2>&1
}
export users=0
restore empty
[[ $(grep -Fc 'SELECT COUNT(*) FROM users' "$trace") == 2 ]]
if restore 901; then exit 1; fi
if failure=after-start restore empty; then exit 1; fi
grep -q 'health/readiness' "$trace"
grep -q 'down -v' "$trace"
users=1
restore 901
[[ $(grep -Fc 'SELECT COUNT(*) FROM users WHERE user_id = 901' "$trace") == 2 ]]
if restore empty; then exit 1; fi
for invalid in '' 0 -1 abc; do
  if restore "$invalid"; then exit 1; fi
  [[ ! -s $trace ]]
done
echo '백업 보존, 배포 중단 및 복구 검증 통과'
