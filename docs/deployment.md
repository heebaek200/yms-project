# 운영 배포와 복구

## 최초 준비

1. [운영 인스턴스](design/배포%20설계.md#실행-구성)에 연결된 탄력적 IP `yms-prod-eip`로 SSH 접속합니다. 계정은 `ubuntu`, 키 페어는 `yms-prod-key`(ED25519, PEM)입니다. 첫 접속 시 서버 지문을 EC2 시스템 로그와 대조합니다. Duck DNS의 A 레코드가 탄력적 IP와 일치하는지 확인합니다.
   - 설치 확인 환경은 Ubuntu 24.04.5 LTS, Docker Engine 29.10.2, Compose v5.8.1입니다. `sudo docker run --rm hello-world`로 실행을 확인합니다.
2. 운영 계정으로 `sudo install -d -m 700 -o "$USER" /etc/yms`를 실행합니다. 저장소의 `deploy/`에서 아래 파일을 최초 한 번만 복사합니다.

```bash
install -m 600 prod.env.example /etc/yms/prod.env
install -m 600 release.env.example /etc/yms/release.env
```

3. `prod.env`에 호스트명만 프로토콜 없이 입력하고 DB 앱·관리자 비밀번호를 서로 다르게 설정합니다. [연동 설정](design/배포%20설계.md#실행-환경과-설정)을 채우고 특수문자가 있는 값은 작은따옴표로 감쌉니다. HMAC 키는 최초에만 `openssl rand -base64 32`로 생성합니다. 기존 볼륨의 DB 암호는 환경 파일 수정으로 변경되지 않습니다.

## GHCR 최초 등록

1. 로컬 Docker에서 패키지 소유자 계정으로 `docker login ghcr.io -u heebaek200`을 실행합니다. 비밀번호 프롬프트에 최초 등록 전용 `write:packages` 토큰(classic)을 입력합니다.
2. Windows PowerShell에서 아래 명령으로 초기 등록용 이미지를 만듭니다. 빌드 입력은 표준 입력의 Dockerfile뿐입니다.

```powershell
@'
FROM scratch
COPY <<EOF /bootstrap.txt
GHCR initialization
EOF
'@ | docker build --network=none --provenance=false --sbom=false -t yms-ghcr-bootstrap:local -
```

3. 빌드 성공 후 아래 명령을 패키지별로 실행합니다. 첫 패키지의 Private 표시를 확인한 뒤 `$package`를 `yms-backend`로 바꿔 반복합니다. Public으로 표시되거나 확인할 수 없으면 중단합니다.

```powershell
$package = 'yms-frontend'
$target = "ghcr.io/heebaek200/${package}:bootstrap"
docker tag yms-ghcr-bootstrap:local $target
if ($LASTEXITCODE -eq 0) { docker push $target }
```

4. 각 패키지의 **Package settings → Manage Actions access**에서 `heebaek200/yms-project`에 Write를 부여합니다. 두 패키지의 Private 표시를 다시 확인하고 `docker logout ghcr.io` 후 최초 등록용 토큰을 폐기합니다. `bootstrap` 태그는 배포에 사용하지 않습니다.

## 이미지 게시

저장소의 Actions permissions에서 `heebaek200` 소유 액션과 재사용 워크플로, GitHub 공식 액션만 허용합니다. Workflow permissions 기본값은 코드와 패키지 읽기로 제한하고 PR 생성·승인은 허용하지 않습니다.

[Publish YMS images](../.github/workflows/release.yml)의 실행 조건은 다음과 같습니다. `packages: write`는 `publish` 작업에만 부여합니다.

| 실행 | 작업 |
|---|---|
| `main` 대상 PR | `test`만 실행 |
| `main` push 또는 `main` 수동 `publish` | `preflight`와 `test`가 모두 성공하면 `publish` 실행 |
| `main` 수동 `check-only`(기본값) | `preflight`에서 두 패키지의 Private 상태만 확인 |

두 이미지의 공통 태그는 `<커밋 SHA>-<실행 ID>-<시도 번호>`입니다. 같은 커밋을 다시 게시해도 이전 태그는 유지됩니다.

성공한 `publish` 작업의 Summary에서 `release.env` 블록을 복사하거나 같은 실행의 Artifacts에서 `release-<공통 태그>`를 내려받습니다. 파일의 `# image tag`와 실행 정보를 대조하고 복구를 위해 실행 URL과 파일을 함께 보관합니다. 실패한 실행의 태그와 서로 다른 실행의 다이제스트를 조합한 설정은 사용하지 않습니다.

패키지 조회가 실패하면 [두 패키지](../deploy/release.env.example)의 이름, Private 표시와 Actions 접근 권한을 확인합니다. 최초 등록은 로컬에서만 수행합니다.

## EC2 이미지 다운로드 인증

두 패키지를 읽을 수 있는 GitHub 계정으로 `sudo docker login ghcr.io -u <GitHub계정>`을 실행합니다. `Password:` 프롬프트에만 `read:packages` 권한으로 발급한 개인용 액세스 토큰(classic)을 입력합니다. 유효기간은 90일이며 만료 전에 갱신하고 다시 로그인합니다.

## 배포

`deploy/`에서 실행합니다. 재배포 전 기존 `release.env`를 커밋별로 보존하고 아래의 배포 직전 백업을 확보합니다. 배포할 실행의 설정 블록을 `/etc/yms/release.env`에 저장합니다.

```bash
bash deploy.sh deploy
```

- 종료 코드 0과 `deploy 성공`을 확인합니다. 설정 검사, 다운로드, 기동, 두 컨테이너의 다이제스트 대조, readiness, 최신 마이그레이션 확인 중 실패하면 공개 검증을 중지하고 실행 중인 버전을 확인합니다.
- 호스트에 공개된 앱 포트가 80·443인지 확인합니다.
- HTTP 하위 화면이 HTTPS로 전환되고 새로고침 후에도 표시되는지 확인합니다. `/api/auth/policy`는 JSON 200, `/actuator`와 `/actuator/health`는 404, 브라우저의 `/ws` 연결은 101이어야 합니다.
- CI의 [기동 검사](../deploy/smoke.sh)에서 인증 요청의 가짜 쿼리와 토큰이 로그에 남지 않는지 확인합니다. 검증 환경에서 컨테이너 재생성 전후 동일한 업무 레코드와 인증서 지문을 확인합니다. 운영 볼륨은 삭제하지 않습니다.

## 백업과 시험 복원

정기 백업은 [적용 조건](design/배포%20설계.md#릴리스와-운영-상태)을 충족한 뒤 운영 계정의 crontab에 등록합니다. 아래는 전용 마운트 지점이 `/mnt/yms-backup`, 코드가 `/opt/yms`인 예입니다. 운영 계정만 접근할 수 있게 하고 스키마 변경과 겹치지 않게 합니다.

```cron
0 3 * * * mountpoint -q /mnt/yms-backup && bash /opt/yms/deploy/backup.sh /mnt/yms-backup daily
```

등록 전에 운영 계정으로 `sudo -n docker info`와 위 백업 명령을 실행합니다. `daily`는 UTC 날짜별 첫 성공본을 보존합니다. 오늘까지의 유효한 날짜를 가진 `yms-YYYY-MM-DD.sql.gz` 일반 파일만 정리하며 최근 7일분을 유지합니다.

배포 직전에는 쓰기를 중지하고 `release`로 별도 백업합니다. 전용 마운트가 있으면 아래 명령을 사용합니다.

```bash
mountpoint -q /mnt/yms-backup && bash backup.sh /mnt/yms-backup release
```

전용 마운트가 없으면 `deploy/`에서 다음 명령으로 EC2에 임시 저장합니다.

```bash
(
  set -eu
  dir=$(mktemp -d "$HOME/yms-release.XXXXXXXX")
  install -m 600 /etc/yms/release.env "$dir/release.env"
  dump=$(bash backup.sh "$dir" release)
  sha256sum "$dump" "$dir/release.env"
)
```

덤프와 기존 커밋의 `release.env`를 별도 검증 호스트의 Git 저장소 밖에 보관하고 두 파일의 SHA-256을 원본과 대조합니다. 배포 백업은 자동 삭제하지 않으므로 복구 필요성이 끝나면 운영자가 정리합니다.

시험 복원은 운영 DB와 분리된 Docker 검증 호스트에서 실행합니다. GHCR 읽기 인증 후 `BACKUP`과 `PREVIOUS_ENV`에 덤프와 이전 릴리스 설정의 절대 경로를 지정합니다. `USER_CHECK`에는 백업 시점에 존재한 사용자 ID(양의 정수)를 지정합니다. 백업 당시 사용자가 0명이었을 때만 `empty`를 지정합니다.

```bash
bash deploy.sh restore-test "$BACKUP" "$PREVIOUS_ENV" "$USER_CHECK"
```

무작위 이름의 Compose 프로젝트에서 외부 포트와 외부 통신 없이 별도 MySQL에 복원합니다. 이전 API 기동 전후에 지정한 사용자 1건 또는 `empty`인 경우 전체 사용자 0건을 확인합니다. 지표 0건, 두 이미지의 다이제스트와 readiness를 확인하고 시험 컨테이너와 볼륨을 정리합니다. 종료 코드 0과 `restore-test 성공`을 확인합니다.

## 이전 릴리스 복구

1. 장애 시 쓰기를 중지하고 현재 DB를 새 `release` 덤프로 보존합니다. 이 덤프와 이전 릴리스 설정으로 `restore-test`를 실행해 변경된 스키마의 Flyway·Hibernate 호환성을 확인합니다.
2. 호환되면 이전 두 이미지의 설정을 `release.env`로 복원하고 배포 절차를 반복합니다. 검증 환경에서 같은 순서로 복구를 시험합니다.
3. 호환되지 않으면 이전 API를 운영 DB에 연결하지 않습니다. 새 스키마와 호환되는 수정본을 우선 적용합니다. DB 복구가 필요하면 별도 DB에 배포 전 백업을 복원하고 이후 변경분의 처리와 전환 승인을 확인한 뒤 전환합니다.
