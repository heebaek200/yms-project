#!/usr/bin/env bash
# GHCR과 Docker를 대체하여 비공개 확인이 실패한 단계 이후에는 게시하지 않는지 검사한다.
set -euo pipefail
cd "$(dirname "$0")"
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export fixture GH_TOKEN=fixture GITHUB_ACTOR=fixture GITHUB_SHA=test
export GITHUB_API_URL=https://api.invalid GITHUB_STEP_SUMMARY="$fixture/summary"
export hash
hash=$(printf '%064d' 1)

curl() {
  local package=${!#} output=$3 visibility=private
  package=${package##*/}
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
  case "$1" in
    login) cat >/dev/null ;;
    logout) return 0 ;;
    push)
      echo "$2" >> "$fixture/push"
      echo "test: digest: sha256:$hash size: 100" ;;
    buildx) echo "Digest: sha256:$hash" ;;
    *) return 1 ;;
  esac
}
export -f curl docker
export scenario
for scenario in missing denied public malformed wrong-package changed after-push; do
  : > "$fixture/push"
  if bash publish.sh > "$fixture/result" 2>&1; then
    echo "Unexpected success: $scenario" >&2
    exit 1
  fi
  grep -q 'Cannot confirm private GHCR package' "$fixture/result"
  [[ ! -s $GITHUB_STEP_SUMMARY ]]
  case "$scenario" in
    changed|after-push) [[ $(cat "$fixture/push") == ghcr.io/heebaek200/yms-frontend:test ]] ;;
    *) [[ ! -s $fixture/push ]] ;;
  esac
done

scenario=private
: > "$fixture/push"
bash publish.sh --check-only
[[ ! -s $fixture/push && ! -s $GITHUB_STEP_SUMMARY ]]
bash publish.sh
[[ $(wc -l < "$fixture/push") == 2 ]]
grep -qx "WEB_SHA256=$hash" "$GITHUB_STEP_SUMMARY"
grep -qx "API_SHA256=$hash" "$GITHUB_STEP_SUMMARY"
echo '비공개 패키지 사전 확인 및 게시 중단 검사 통과'
