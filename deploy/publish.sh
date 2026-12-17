#!/usr/bin/env bash
# 두 패키지의 비공개 상태와 원격 다이제스트를 확인한 후에만 배포 설정을 출력한다.
set -euo pipefail
shopt -s inherit_errexit
owner=heebaek200
web=ghcr.io/$owner/yms-frontend
api=ghcr.io/$owner/yms-backend
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

# 패키지 부재와 읽기 권한 부족은 모두 404일 수 있다. CI에서는 새 패키지를 만들지 않는다.
check_private() {
  local package=${1##*/} status
  status=$(curl -sS -o "$tmp/response" -w '%{http_code}' \
    -H "Authorization: Bearer $GH_TOKEN" \
    "$GITHUB_API_URL/users/$owner/packages/container/$package")
  if [[ $status != 200 ]] || ! node -e '
    try {
      const pkg = JSON.parse(require("fs").readFileSync(0, "utf8"));
      if (pkg.name !== process.argv[1] || pkg.package_type !== "container" ||
          pkg.owner?.login !== process.argv[2] || pkg.visibility !== "private") process.exit(1);
    } catch { process.exit(1); }
  ' "$package" "$owner" < "$tmp/response"; then
    echo "::error::Cannot confirm private GHCR package $1 (HTTP $status). Check visibility and Actions access." >&2
    exit 1
  fi
}

# 두 대상이 모두 준비되기 전에는 어느 쪽도 게시하지 않는다.
check_private "$web"
check_private "$api"
if [[ ${1:-} == --check-only ]]; then exit 0; fi
[[ $# == 0 ]] || exit 2
[[ ${RELEASE_TAG:?} == "${GITHUB_SHA:?}-${GITHUB_RUN_ID:?}-${GITHUB_RUN_ATTEMPT:?}" ]] || {
  echo '::error::Release tag does not match this workflow attempt' >&2
  exit 1
}
printf '%s' "$GH_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
trap 'rm -rf -- "$tmp"; docker logout ghcr.io' EXIT

# 같은 커밋을 다시 게시해도 이전 실행의 이미지 조합을 덮어쓰지 않는다.
publish() {
  local ref="$1:$RELEASE_TAG" log="$tmp/push" digest remote
  check_private "$1"
  docker push "$ref" | tee "$log" >&2
  digest=$(sed -nE 's/.*digest: sha256:([0-9a-f]{64}).*/\1/p' "$log")
  if [[ ! $digest =~ ^[0-9a-f]{64}$ ]]; then
    echo "::error::Missing or invalid push digest for $ref" >&2
    exit 1
  fi
  remote=$(docker buildx imagetools inspect "$ref" | awk '/^Digest:/ {print $2}')
  if [[ $remote != "sha256:$digest" ]]; then
    echo "::error::Remote digest mismatch for $ref" >&2
    exit 1
  fi
  check_private "$1"
  printf '%s' "$digest"
}

web_sha=$(publish "$web")
api_sha=$(publish "$api")
check_private "$web"
# 운영 환경 파일과 분리하고 검증된 두 이미지의 참조만 산출물에 기록한다.
release="${RUNNER_TEMP:?}/release.env"
cat > "$release" <<EOF
# commit $GITHUB_SHA
# image tag $RELEASE_TAG
WEB_IMAGE=$web
WEB_SHA256=$web_sha
API_IMAGE=$api
API_SHA256=$api_sha
EOF
{
  printf '### release.env\n\n```dotenv\n'
  cat "$release"
  printf '```\n'
} >> "$GITHUB_STEP_SUMMARY"
