# YMS 백엔드

Java 21과 MySQL 8.4를 사용합니다. Windows에서는 `.\gradlew.bat`, macOS·Linux에서는 `./gradlew`로 아래 명령을 실행합니다.

## 검증

Docker의 Linux 엔진을 실행한 뒤 백엔드 디렉터리에서 실행합니다.

~~~sh
./gradlew check
~~~

Testcontainers는 검증 전용 MySQL 컨테이너를 시작합니다. 자동 테스트는 Google·SMTP·YouTube의 실제 자격증명을 사용하지 않습니다.

## 로컬 실행

1. 루프백 MySQL에 `yms_local` 데이터베이스와 이 DB에서만 권한을 갖는 사용자 계정을 준비합니다.
2. [.env.example](.env.example)의 로컬 설정을 프로세스 환경에 주입합니다. 인증 요청 제한 키는 32바이트 난수의 패딩 포함 표준 Base64 값을 사용하고 같은 DB에서 재시작할 때도 유지합니다.
3. `./gradlew bootRun`을 실행합니다. `http://127.0.0.1:8081/actuator/health/readiness`에서 준비 상태를 확인합니다.

로컬 가상 데이터는 `YMS_LOCAL_SEED_ENABLED=true`를 지정할 때만 적용합니다. 외부 서비스 환경 변수와 공개 환경 구성은 [배포 설계](../docs/design/배포%20설계.md)를 따릅니다.
