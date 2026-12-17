#!/usr/bin/env bash
# GHCR과 Docker를 대체하여 비공개 확인이 실패한 단계 이후에는 게시하지 않는지 검사한다.
set -euo pipefail
cd "$(dirname "$0")"
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export fixture GH_TOKEN=fixture GITHUB_ACTOR=fixture GITHUB_SHA=test
export GITHUB_RUN_ID=42 GITHUB_RUN_ATTEMPT=1 RELEASE_TAG=test-42-1
export GITHUB_API_URL=https://api.invalid GITHUB_STEP_SUMMARY="$fixture/summary"
export RUNNER_TEMP="$fixture"
export web_hash api_hash
web_hash=$(printf '%064d' 1)
api_hash=$(printf '%064d' 2)

curl() {
  local package=${!#} output=$3 visibility=private
  package=${package##*/}
  echo "$package" >> "$fixture/queries"
  if [[ $package == yms-backend ]]; then
    case "$scenario" in
      missing) echo 404; return ;;
      denied) echo 403; return ;;
      public) visibility=public ;;
      malformed) echo '{}' > "$output"; echo 200; return ;;
      wrong-package) package=yms-frontend ;;
      changed) if [[ -s $fixture/push ]]; then visibility=public; fi ;;
    esac
  fi
  if [[ $scenario == after-push && $package == yms-frontend && -s $fixture/push ]]; then
    visibility=public
  fi
  printf '{"name":"%s","owner":{"login":"heebaek200"},"package_type":"container","visibility":"%s"}' \
    "$package" "$visibility" > "$output"
  echo 200
}

docker() {
  local hash
  echo "$1" >> "$fixture/docker"
  case "${!#}" in
    ghcr.io/heebaek200/yms-frontend:"$RELEASE_TAG") hash=$web_hash ;;
    ghcr.io/heebaek200/yms-backend:"$RELEASE_TAG") hash=$api_hash ;;
  esac
  case "$1" in
    login) cat >/dev/null ;;
    logout) return 0 ;;
    push)
      echo "$2" >> "$fixture/push"
      if [[ $scenario == missing-digest ]]; then return 0; fi
      echo "test: digest: sha256:$hash size: 100"
      # 다이제스트를 출력해도 push 종료 코드가 실패이면 중단해야 한다.
      if [[ $scenario == push-failed && $hash == "$api_hash" ]]; then return 1; fi ;;
    buildx)
      if [[ $scenario == mismatch && $hash == "$web_hash" ]]; then hash=$api_hash; fi
      echo "Digest: sha256:$hash" ;;
    *) return 1 ;;
  esac
}
export -f curl docker
export scenario
for scenario in missing denied public malformed wrong-package changed after-push missing-digest mismatch push-failed; do
  : > "$fixture/push"
  if bash publish.sh > "$fixture/result" 2>&1; then
    echo "Unexpected success: $scenario" >&2
    exit 1
  fi
  [[ ! -s $GITHUB_STEP_SUMMARY && ! -e $fixture/release.env ]]
  case "$scenario" in
    missing-digest|mismatch)
      [[ $(cat "$fixture/push") == ghcr.io/heebaek200/yms-frontend:test-42-1 ]]
      grep -q '::error::.*digest.*yms-frontend:test' "$fixture/result"
      continue ;;
    push-failed) [[ $(wc -l < "$fixture/push") == 2 ]]; continue ;;
    changed|after-push) [[ $(cat "$fixture/push") == ghcr.io/heebaek200/yms-frontend:test-42-1 ]] ;;
    *) [[ ! -s $fixture/push ]] ;;
  esac
  grep -q 'Cannot confirm private GHCR package' "$fixture/result"
done

scenario=private
: > "$fixture/push"
: > "$fixture/docker"
: > "$fixture/queries"
bash publish.sh --check-only
[[ $(cat "$fixture/queries") == $'yms-frontend\nyms-backend' ]]
[[ ! -s $fixture/docker && ! -s $GITHUB_STEP_SUMMARY && ! -e $fixture/release.env ]]
bash publish.sh
[[ $(cat "$fixture/push") == $'ghcr.io/heebaek200/yms-frontend:test-42-1\nghcr.io/heebaek200/yms-backend:test-42-1' ]]
diff -u - "$fixture/release.env" <<EOF
# commit test
# image tag test-42-1
WEB_IMAGE=ghcr.io/heebaek200/yms-frontend
WEB_SHA256=$web_hash
API_IMAGE=ghcr.io/heebaek200/yms-backend
API_SHA256=$api_hash
EOF
sed -n '/^```dotenv$/,/^```$/p' "$GITHUB_STEP_SUMMARY" | sed '1d;$d' | diff -u "$fixture/release.env" -

# 같은 커밋의 재시도에 이전 태그가 전달되면 첫 push 전에 중단한다.
: > "$fixture/push"
export RUNNER_TEMP="$fixture/retry" GITHUB_STEP_SUMMARY="$fixture/retry/summary"
mkdir "$RUNNER_TEMP"
GITHUB_RUN_ATTEMPT=2
if bash publish.sh > "$fixture/result" 2>&1; then exit 1; fi
grep -q 'Release tag does not match' "$fixture/result"
[[ ! -s $fixture/push ]]

# 두 번째 이미지가 실패해도 첫 실행의 태그와 릴리스 파일은 유지된다.
RELEASE_TAG=test-42-2
if scenario=push-failed bash publish.sh > "$fixture/result" 2>&1; then exit 1; fi
[[ $(cat "$fixture/push") == $'ghcr.io/heebaek200/yms-frontend:test-42-2\nghcr.io/heebaek200/yms-backend:test-42-2' ]]
[[ ! -e $RUNNER_TEMP/release.env && ! -s $GITHUB_STEP_SUMMARY ]]
grep -qx '# image tag test-42-1' "$fixture/release.env"

: > "$fixture/push"
GITHUB_RUN_ID=43 GITHUB_RUN_ATTEMPT=1 RELEASE_TAG=test-43-1 bash publish.sh
[[ $(cat "$fixture/push") == $'ghcr.io/heebaek200/yms-frontend:test-43-1\nghcr.io/heebaek200/yms-backend:test-43-1' ]]
grep -qx '# image tag test-43-1' "$RUNNER_TEMP/release.env"
echo '비공개 패키지 사전 확인 및 게시 중단 검사 통과'
