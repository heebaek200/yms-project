#!/usr/bin/env bash
# 정기 백업과 배포 전 복구 지점을 분리하고 완성된 덤프만 공개한다.
set -euo pipefail
umask 077
dir=${1:?백업 디렉터리를 지정하세요}
mode=${2:-release}
[[ $mode == daily || $mode == release ]] || { echo 'daily 또는 release를 지정하세요.' >&2; exit 1; }
cd "$(dirname "$0")"
[[ $dir = /* && -d $dir ]] || exit 1
day=$(date -u +%F)
daily="$dir/yms-$day.sql.gz"
if [[ $mode == daily && -s $daily ]]; then
  gzip -t "$daily"
  echo "$daily"
  exit 0
fi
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
if [[ $mode == release ]]; then
  target="$dir/yms-release-$(date -u +%FT%H%M%SZ)-${tmp##*.}.sql.gz"
else
  target=$daily
fi
# 같은 날 두 프로세스가 동시에 완료해도 기존 복구 지점을 덮어쓰지 않는다.
mv -nT -- "$tmp" "$target"
[[ ! -e $tmp ]] || { echo "백업 파일이 이미 존재합니다: $target" >&2; exit 1; }
echo "$target"
if [[ $mode == release ]]; then exit 0; fi

# 실패한 날에는 기존 사본을 지우지 않고 최근 성공한 7일분을 유지한다.
export LC_ALL=C
files=()
for file in "$dir"/yms-????-??-??.sql.gz; do
  [[ -f $file && ! -L $file ]] || continue
  [[ ${file##*/} =~ ^yms-([0-9]{4}-[0-9]{2}-[0-9]{2})\.sql\.gz$ ]] || continue
  stamp=${BASH_REMATCH[1]}
  # 유효한 UTC 날짜로 생성한 정기 백업만 집계한다.
  [[ $stamp > $day ]] && continue
  [[ $(date -u -d "$stamp" +%F 2>/dev/null) == "$stamp" ]] || continue
  files+=("$file")
done
if (( ${#files[@]} > 7 )); then
  rm -- "${files[@]:0:${#files[@]}-7}"
fi
