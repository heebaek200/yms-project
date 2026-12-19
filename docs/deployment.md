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

자동 배포는 같은 실행의 `release-<공통 태그>`에서 `release.env`를 내려받아 커밋·태그·패키지·다이제스트를 대조합니다. 최초 설치와 비상 복구 시에만 해당 파일을 직접 사용합니다.

패키지 조회가 실패하면 [두 패키지](../deploy/release.env.example)의 이름, Private 표시와 Actions 접근 권한을 확인합니다. 최초 등록은 로컬에서만 수행합니다.

## EC2 이미지 다운로드 인증

두 패키지를 읽을 수 있는 GitHub 계정으로 `sudo docker login ghcr.io -u <GitHub계정>`을 실행합니다. `Password:` 프롬프트에만 `read:packages` 권한으로 발급한 개인용 액세스 토큰(classic)을 입력합니다. 유효기간은 90일이며 만료 전에 갱신하고 다시 로그인합니다.

## 자동 배포

기존 YMS 서버에서 최초 한 번만 설정합니다. 운영자가 터미널을 열거나 릴리스 파일을 옮길 필요가 없습니다. [배포 설계](design/배포%20설계.md#릴리스와-운영-상태)의 DB 변경 차단·복구 정책을 적용합니다.

### 콘솔 연결

1. 시드니 EC2와 같은 VPC에 `yms-eice-sg`를 만듭니다. 인바운드는 비우고 아웃바운드는 서버 기본 프라이빗 IPv4 한 개(`/32`)의 TCP 22만 허용합니다. 서버 보안 그룹에 이 그룹을 SSH 소스로 추가합니다. 기존 운영자 규칙은 유지합니다.
2. VPC → 엔드포인트에서 **EC2 Instance Connect 엔드포인트**를 EC2와 같은 서브넷에 생성합니다. IPv4, 클라이언트 IP 보존 해제, `yms-eice-sg`만 선택합니다. 서버에는 EC2 Instance Connect, 비대화형 sudo, systemd, Python 3.11 이상과 root의 GHCR 읽기 인증이 필요합니다.
3. Actions → Publish YMS images → 검증된 실행 → Artifacts의 `yms-console-<시도 번호>`에서 `permissions.json`을 엽니다. IAM → 정책 생성 → JSON에서 `ACCOUNT_ID`(12자리), `INSTANCE_ID`(`i-…`), `EICE_ID`(`eice-…`), `PRIVATE_IP`(서버 기본 프라이빗 IPv4)를 치환합니다. 콘솔 로그인이 없는 전용 사용자 `yms-deploy`에 이 정책만 연결합니다.
4. GitHub → Settings → Environments → `production`의 Deployment branches and tags에서 Selected branches and tags를 선택하고 Branch `main`만 허용합니다. 전용 사용자 액세스 키를 **Environment secrets** `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`에 등록합니다. 이 키로 서버의 `ubuntu` 계정과 sudo를 사용할 수 있으므로 저장소 전체에 공유하지 않습니다. 노출 시 즉시 비활성화하고 교체합니다.
5. 같은 환경의 Variables에 `YMS_INSTANCE_ID`, `YMS_EICE_ID`, `YMS_PRIVATE_IP`(주소만), `YMS_SSH_HOST_KEY`를 등록합니다. 호스트 키는 EC2 시스템 로그의 서버 공개 키 또는 지문을 검증한 기존 known_hosts에서 대상 서버의 `ssh-ed25519 AAAA…` 두 필드만 사용합니다. 개인 키는 등록하지 않습니다.
6. Settings → Secrets and variables → Actions → **Repository variables**에서 `YMS_DEPLOY_MODE`를 `check`로 설정합니다. 병합 후 Actions → Publish YMS images → Run workflow → `main` → `publish`로 점검합니다. Summary의 사전 점검 통과를 확인한 뒤 `auto`로 바꾸고 동일 메뉴에서 새 `publish`를 실행합니다.

### 평상시 배포와 복구

- 이후 `main` 병합 시 Actions의 `deploy`에서 자동 반영합니다. Summary에서 커밋, 다이제스트와 결과를 확인합니다. 모드 미설정 또는 `off`는 게시까지만 실행합니다. SSH 연결이 끊겨도 시작한 systemd 작업은 계속될 수 있습니다.
- 이미지 다운로드·검사 후 API를 중단하고 `/var/lib/yms-release/<공통 태그>/`에 설정 두 파일과 DB 덤프, SHA256SUMS를 보관합니다. gzip과 체크섬 검사 후 API와 웹만 교체합니다. 호스트의 TLS·React·정책 API·readiness·Flyway 확인 후 Actions에서도 공개 HTTPS를 확인합니다.
- 호스트 여유 공간이 2 GiB 미만이거나 기존 Compose·백업 파일이 기준과 다르면 배포를 중지합니다. 체크섬 비교 시 `compose.yaml`의 CRLF만 LF로 환산하고 `backup.sh`는 원본 그대로 검사합니다. EC2 내부 백업은 자동 삭제하지 않으며 인스턴스 유실에 대비한 외부 백업을 대체하지 않습니다.
- 이전 릴리스 복구 성공도 배포 실패로 표시합니다. 원인 해소 후 최신 `main`에서 새 `publish`를 실행합니다. 외부 HTTPS만 실패하면 자동 복구하지 않으므로 서비스와 DNS를 확인합니다.
- 명령 결과 불명 또는 복구 차단 시 모드를 `off`로 바꾸고 진행 중인 작업과 서버 상태를 확인합니다. 동일 명령을 재전송하지 않습니다. [비상 복구](#이전-릴리스-복구) 후 운영 이미지와 DB 상태를 확인한 경우에만 관리자가 `/var/lib/yms-release/pending` 표시를 해제합니다.

## 최초 설치와 비상 배포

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

수동 복구 작업에서는 쓰기를 중지하고 `release`로 별도 백업합니다. 전용 마운트가 있으면 아래 명령을 사용합니다.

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
