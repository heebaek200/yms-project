#!/usr/bin/env bash
# CI와 복구 시험에서 외부 연동 없이 prod 프로필을 기동하는 일회성 설정을 출력한다.
set -euo pipefail
password=$(openssl rand -hex 24)
root_password=$(openssl rand -hex 24)
hmac=$(openssl rand -base64 32)
cat <<EOF
YMS_HOST=localhost
DB_PASSWORD=$password
DB_ROOT_PASSWORD=$root_password
GOOGLE_OAUTH_CLIENT_ID=ci
GOOGLE_OAUTH_CLIENT_SECRET=ci
SPRING_MAIL_HOST=localhost
SPRING_MAIL_PORT=587
SPRING_MAIL_USERNAME=ci
SPRING_MAIL_PASSWORD=ci
YMS_MAIL_FROM=ci@example.invalid
YOUTUBE_DATA_API_KEY=ci
YMS_POLICY_VERSION=ci-v1
AUTH_RATE_LIMIT_HMAC_KEY=$hmac
EOF
