#!/usr/bin/env bash
# 지정한 두 이미지가 실제로 실행되고 DB가 준비된 경우에만 배포 성공을 보고한다.
set -euo pipefail
cd "$(dirname "$0")"
mode=${1:?deploy 또는 restore-test를 지정하세요}
case "$mode" in
  deploy)
    compose=(-p yms --env-file /etc/yms/prod.env --env-file /etc/yms/release.env -f compose.yaml)
    ;;
  restore-test)
    backup=${2:?덤프 절대 경로가 필요합니다}
    previous=${3:?이전 release.env 절대 경로가 필요합니다}
    user_check=${4:?백업에 포함된 사용자 ID 또는 empty를 지정하세요}
    [[ $backup == /* && $previous == /* && -s $previous ]]
    # 사용자 유실을 빈 DB로 오인하지 않도록 백업 시점의 기대값을 명시한다.
    if [[ $user_check == empty ]]; then
      user_query='SELECT COUNT(*) FROM users'
      expected_users=0
    elif [[ $user_check =~ ^[1-9][0-9]*$ ]]; then
      user_query="SELECT COUNT(*) FROM users WHERE user_id = $user_check"
      expected_users=1
    else
      echo '양의 정수 사용자 ID 또는 empty를 지정하세요.' >&2
      exit 1
    fi
    gzip -t "$backup"
    # 운영 파일을 읽지 않고 일회성 설정을 Compose에 전달한다.
    test_env=$(mktemp)
    trap 'rm -f -- "$test_env"' EXIT
    bash test-env.sh > "$test_env"
    project="yms-restore-$(openssl rand -hex 8)"
    compose=(-p "$project" --env-file "$previous" --env-file "$test_env" -f compose.yaml -f compose.restore.yaml)
    ;;
  *) echo 'deploy 또는 restore-test를 지정하세요.' >&2; exit 1 ;;
esac

# 모든 명령에 동일한 프로젝트와 설정 파일을 사용한다.
dc() {
  sudo docker compose "${compose[@]}" "$@"
}

# 쿼리 실패와 조회 결과가 없는 경우를 구분한다.
query() {
  dc exec -T db sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -NBu "$MYSQL_USER" yms -e "$1"' sh "$1"
}

# 이전 API 기동 전후에 동일한 사용자 보존 조건을 검사한다.
verify_users() {
  local actual
  actual=$(query "$user_query")
  if [[ $actual != "$expected_users" ]]; then
    echo '복원된 사용자 데이터가 백업 시점의 기대값과 다릅니다.' >&2
    exit 1
  fi
}

trap 'echo "$mode 실패 (줄 $LINENO)" >&2' ERR
dc config -q
images=$(dc config --images)
# 설치 전에 대상 다이제스트를 고정해 기존 컨테이너의 UP 응답을 배포 성공으로 오인하지 않는다.
declare -A expected
for service in api web; do
  package=yms-backend
  if [[ $service == web ]]; then package=yms-frontend; fi
  expected[$service]=$(grep -Ex "ghcr[.]io/heebaek200/$package@sha256:[0-9a-f]{64}" <<< "$images")
done
dc pull api web

if [[ $mode == restore-test ]]; then
  trap 'dc down -v; rm -f -- "$test_env"' EXIT
  dc up -d --wait --wait-timeout 180 db
  gzip -dc "$backup" | dc exec -T db sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u "$MYSQL_USER" yms'
  [[ $(query 'SELECT COUNT(*) FROM video_performances') == 0 ]]
  verify_users
fi

dc up -d --wait --wait-timeout 240
for service in api web; do
  id=$(dc ps -q "$service")
  running=$(sudo docker inspect --format '{{.Config.Image}}' "$id")
  if [[ $running != "${expected[$service]}" ]]; then
    echo "$service 이미지 다이제스트 불일치" >&2
    exit 1
  fi
  echo "$service $running"
done
dc exec -T api wget -qO- http://127.0.0.1:8080/actuator/health/readiness | grep -q '"status":"UP"'
[[ $(query 'SELECT success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1') == 1 ]]
if [[ $mode == restore-test ]]; then
  verify_users
fi
echo "$mode 성공 (readiness UP, Flyway 성공)"
