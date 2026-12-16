#!/usr/bin/env bash
# 두 패키지의 비공개 상태와 원격 다이제스트를 확인한 후에만 배포 설정을 출력한다.
set -euo pipefail
shopt -s inherit_errexit
owner=heebaek200
web=ghcr.io/$owner/yms-frontend
api=ghcr.io/$owner/yms-backend

# 최초 게시 전에는 패키지가 없을 수 있다. 그 밖의 조회 오류는 게시를 중단한다.
check_private() {
  local response status
  response=$(mktemp)
  status=$(curl -sS -o "$response" -w '%{http_code}' \
    -H "Authorization: Bearer $GH_TOKEN" \
    "$GITHUB_API_URL/users/$owner/packages/container/${1##*/}")
  if [[ $status == 404 && $2 == initial ]]; then
    return 0
  fi
  if [[ $status != 200 ]] || ! node -e 'if (JSON.parse(require("fs").readFileSync(0)).visibility !== "private") process.exit(1)' < "$response"; then
    echo "::error::Cannot confirm private visibility for $1 (HTTP $status)" >&2
    exit 1
  fi
}

for image in "$web" "$api"; do
  check_private "$image" initial
done
printf '%s' "$GH_TOKEN" | docker login ghcr.io -u "$GITHUB_ACTOR" --password-stdin
trap 'docker logout ghcr.io' EXIT

# 커밋 태그가 가리키는 원격 매니페스트와 push 결과가 일치해야 한다.
publish() {
  local ref="$1:$GITHUB_SHA" log digest remote
  log=$(mktemp)
  docker push "$ref" | tee "$log" >&2
  digest=$(sed -nE 's/.*digest: sha256:([0-9a-f]{64}).*/\1/p' "$log")
  [[ $digest =~ ^[0-9a-f]{64}$ ]]
  remote=$(docker buildx imagetools inspect "$ref" | awk '/^Digest:/ {print $2}')
  [[ $remote == "sha256:$digest" ]]
  check_private "$1" published
  printf '%s' "$digest"
}

web_sha=$(publish "$web")
api_sha=$(publish "$api")
cat >> "$GITHUB_STEP_SUMMARY" <<EOF
### release.env

\`\`\`dotenv
# commit $GITHUB_SHA
WEB_IMAGE=$web
WEB_SHA256=$web_sha
API_IMAGE=$api
API_SHA256=$api_sha
\`\`\`
EOF
