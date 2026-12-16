#!/usr/bin/env bash
# 운영 계정만 읽을 수 있는 디렉터리에 UTC 날짜별 덤프를 원자적으로 게시한다.
set -euo pipefail
umask 077
dir=${1:?백업 디렉터리를 지정하세요}
cd "$(dirname "$0")"
[[ $dir = /* && -d $dir ]] || exit 1
tmp=$(mktemp "$dir/.yms.XXXXXXXX")
trap 'rm -f -- "$tmp"' EXIT

# 스키마 변경 중에는 실행하지 않는다. 업무 데이터는 한 트랜잭션으로 읽는다.
sudo -n docker compose --env-file /etc/yms/prod.env --env-file /etc/yms/release.env exec -T db sh -eu -c '
  export MYSQL_PWD="$MYSQL_PASSWORD"
  set -- -u "$MYSQL_USER" --no-tablespaces --set-gtid-purged=OFF --single-transaction --quick --hex-blob
  mysqldump "$@" --no-data yms video_performances
  mysqldump "$@" --ignore-table=yms.video_performances yms
' | gzip > "$tmp"
gzip -t "$tmp"
mv -f -- "$tmp" "$dir/yms-$(date -u +%F).sql.gz"

# 실패한 날에는 기존 사본을 지우지 않고 최근 성공한 7일분을 유지한다.
export LC_ALL=C
files=("$dir"/yms-????-??-??.sql.gz)
if (( ${#files[@]} > 7 )); then
  rm -- "${files[@]:0:${#files[@]}-7}"
fi
