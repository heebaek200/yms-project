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

## 이미지 게시

저장소의 Actions permissions에서 `heebaek200` 소유 액션과 재사용 워크플로, GitHub 공식 액션만 허용합니다. Workflow permissions 기본값은 코드와 패키지 읽기로 제한하고 PR 생성·승인은 허용하지 않습니다.

1. GitHub Actions에서 [Publish YMS images](../.github/workflows/release.yml)를 선택하고 `main`에서 실행합니다. 게시 작업에만 `GITHUB_TOKEN`의 `packages: write` 권한을 부여합니다.
2. 실행이 성공하면 Summary의 `release.env` 블록 전체를 커밋별로 보관합니다. 실패한 실행의 태그는 배포에 사용하지 않습니다.
3. 최초 게시 후 [두 패키지](../deploy/release.env.example)의 공개 범위가 모두 Private인지 확인합니다.

## EC2 이미지 다운로드 인증

두 패키지를 읽을 수 있는 GitHub 계정으로 `sudo docker login ghcr.io -u <GitHub계정>`을 실행합니다. `Password:` 프롬프트에만 `read:packages` 권한으로 발급한 개인용 액세스 토큰(classic)을 입력합니다. 유효기간은 90일이며 만료 전에 갱신하고 다시 로그인합니다.

## 배포

`deploy/`에서 실행합니다. 재배포 전 기존 `release.env`를 별도 이름으로 보존하고 현재 스키마 버전과 백업 복원 가능 여부를 확인합니다. 배포할 실행의 설정 블록을 `/etc/yms/release.env`에 저장합니다.

```bash
dc() {
  sudo docker compose --env-file /etc/yms/prod.env --env-file /etc/yms/release.env "$@"
}
dc config -q && dc pull api web && dc up -d --wait --wait-timeout 240
dc ps
dc exec -T api wget -qO- http://127.0.0.1:8080/actuator/health/readiness
dc exec -T db sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u "$MYSQL_USER" yms -e "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1"'
```

- readiness가 `UP`, 최신 마이그레이션이 성공이고 호스트에 공개된 포트가 80·443인지 확인합니다.
- HTTP 하위 화면이 HTTPS로 전환되고 새로고침 후에도 표시되는지 확인합니다. `/api/auth/policy`는 JSON 200, `/actuator`와 `/actuator/health`는 404, 브라우저의 `/ws` 연결은 101이어야 합니다.
- 검증 환경에서 가짜 쿼리와 토큰을 넣은 인증 요청 후 `dc logs web api`에서 해당 값이 검색되지 않아야 합니다. `dc up -d --force-recreate --wait` 전후 동일한 업무 레코드와 인증서 지문을 확인합니다. 볼륨 삭제 옵션을 사용하지 않습니다.

## 백업과 시험 복원

운영 DB와 분리된 무료 보관 위치가 확보된 경우에만 운영 계정의 crontab에 등록합니다. 아래는 전용 마운트 지점이 `/mnt/yms-backup`, 코드가 `/opt/yms`인 예입니다. 운영 계정만 접근할 수 있게 하고 스키마 변경과 겹치지 않게 합니다.

```cron
0 3 * * * mountpoint -q /mnt/yms-backup && bash /opt/yms/deploy/backup.sh /mnt/yms-backup
```

등록 전에 운영 계정으로 `sudo -n docker info`와 위 백업 명령을 실행해 비대화식 실행과 당일 파일 생성을 확인합니다. 시험 복원은 외부 포트를 열지 않은 별도 MySQL 8.4 컨테이너에서 수행합니다. 아래는 해당 컨테이너 이름이 `yms-restore`이고 빈 DB `yms_restore`를 준비한 경우입니다.

```bash
set -o pipefail
gzip -dc "$BACKUP" | sudo docker exec -i yms-restore sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot yms_restore'
sudo docker exec yms-restore sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot yms_restore -e "SELECT COUNT(*) FROM users; SELECT COUNT(*) FROM video_performances;"'
```

백업 시점의 사용자 수와 업무 레코드를 대조하고 지표 테이블은 0건인지 확인합니다.

## 이전 릴리스 복구

1. 장애 시 쓰기를 중지하고 현재 DB를 보존합니다. 현재 DB 사본에 이전 API를 연결해 Flyway 검증, Hibernate 검증, readiness와 기존 데이터 조회를 확인합니다.
2. 호환되면 이전 두 이미지의 설정을 `release.env`로 복원하고 배포 절차를 반복합니다. 검증 환경에서 같은 순서로 복구를 시험합니다.
3. 호환되지 않으면 이전 API를 운영 DB에 연결하지 않습니다. 새 스키마와 호환되는 수정본을 우선 적용합니다. DB 복구가 필요하면 별도 DB에 배포 전 백업을 복원하고 이후 변경분의 처리와 전환 승인을 확인한 뒤 전환합니다.
