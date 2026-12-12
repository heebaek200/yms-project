# 코드 컨벤션

## 코드 문서화와 주석

- 직접 작성한 주요 클래스·메서드와 함수에 Java는 Javadoc, JavaScript·TypeScript는 JSDoc을 작성합니다. 목적과 처리 의도를 적고, 호출자가 알아야 할 입력·반환·예외·부작용을 문서화합니다.
- 직접 작성한 모든 Java `public` 메서드에 Javadoc을 작성합니다. 공개 Getter·Setter와 오버라이드도 적용합니다.
- CSS의 공통 스타일과 구역은 블록 주석으로 목적을 표시합니다. 복잡한 업무 규칙과 외부 연동은 구현 이유를 인라인 주석으로 남깁니다.

## 백엔드

- 백엔드는 Java 21과 Spring Boot 4.x를 사용하는 `yms-backend` 단일 Gradle 모듈입니다. 빌드는 Gradle Wrapper로 실행합니다.
- Java 패키지는 도메인 아래에 계층별 패키지를 둡니다. 예를 들어 사용자 API 컨트롤러는 `user/controller/UserApiController.java`에 둡니다.
- 의존 방향은 `Controller → Service → Repository`입니다. 다른 도메인은 공개 Service를 통해 호출합니다.
- `_core`에는 공통 보안, 예외, 설정과 응답 구조를 둡니다. 업무 규칙은 해당 도메인에 둡니다.
- Java의 `var` 사용을 금지하고 변수의 타입을 명시합니다.
- 필수 의존성은 `final` 필드와 명시적 생성자로 주입합니다.
- 요청과 응답은 `CreateUserRequest`, `UserResponse`처럼 용도를 드러내는 Java `record`로 각각 정의합니다. API 응답은 응답 DTO를 반환합니다.
- 로그에 비밀번호, 인증 토큰, 세션 식별자와 개인정보를 기록하지 않습니다.
- `ERROR`는 처리에 실패한 내부 오류, `WARN`은 재시도·대체 처리가 발생한 장애, `INFO`는 앱 시작·종료와 운영 상태, `DEBUG`는 로컬 진단에 사용합니다. 임시 진단 로그는 변경 완료 전에 제거합니다.

### 영속성과 트랜잭션

- 기본 저장과 조회는 Spring Data의 `JpaRepository`로 처리합니다. 조회 조건을 Repository 선언으로 표현하기 어려울 때는 Repository 구현에서 `EntityManager`를 사용합니다. 직접 작성하는 쿼리는 JPQL을 사용합니다. Native SQL이 필요한 경우 해당 쿼리의 선언부에 필요한 이유를 주석으로 남깁니다.
- Entity에는 JPA용 `protected` 기본 생성자를 두고, 업무 상태는 생성 팩터리와 상태 변경의 의미를 드러내는 메서드로 변경합니다.
- `spring.jpa.open-in-view=false`로 설정하고 연관 로딩은 `LAZY`를 기본으로 합니다. 목록과 집계는 JPQL DTO 프로젝션으로 필요한 데이터를 조회합니다.
- 제작팀·프로젝트 범위를 묶는 복합 FK는 Flyway에서 검증합니다. 참조 대상의 기본키가 전역에서 유일하면 LAZY 연관 조회는 해당 기본키를 사용하고, 쓰기는 명시적으로 매핑한 FK 값으로 처리합니다.
- 업무 단위의 트랜잭션 경계는 Service 메서드에 둡니다. 일반 변경은 JPA 변경 감지를 사용하고, 외부 API 호출은 DB 잠금 구간 밖에서 수행합니다.
- SQL 예약어·내장 함수는 대문자, 테이블·컬럼·별칭은 소문자로 작성합니다. 여러 줄 나열은 선행 콤마를 사용하고, 두 번째 조건부터 `AND`·`OR`를 줄 앞에 둡니다. DDL의 열 이름·타입·제약·코멘트는 스페이스로 정렬합니다.

### 입력 검증과 오류 응답

- 요청·응답 형식, 오류 코드와 인증 요구 사항은 [REST API 및 실시간 통신 명세](design/REST%20API%20명세.md)를 따릅니다.
- Controller에서 Jakarta `@Valid`로 DTO 형식을 검증하고, Service에서 업무 규칙과 권한을 검증합니다. PATCH에서 필드 생략과 명시적 `null`을 구분하며, `null` 허용 범위는 엔드포인트 계약을 따릅니다.
- `@RestControllerAdvice`로 업무 오류를 공통 오류 코드와 응답 형식에 매핑합니다. Spring Security의 `401`·`403`에도 같은 응답 형식을 적용합니다.

## 백엔드 통합 테스트

- Gradle `check`에서 Checkstyle을 실행해 직접 작성한 `public` 메서드의 Javadoc과 자동 검사 대상 코드 스타일을 검증합니다.
- Docker 기반 Testcontainers에서 [배포와 같은 DB 엔진·버전 계열](design/데이터베이스%20설계%20및%20ERD.md#11-db-엔진과-스키마-변경)을 사용합니다. Flyway 마이그레이션을 적용한 DB에서 스키마와 Entity 매핑, 정산 확정 경합, 채팅 메시지 재전송의 중복 저장 방지를 검증합니다.
- 로컬 자동 테스트와 CI에서는 Google·YouTube 응답을 테스트 대역으로 제어합니다. Google 로그인 취소·검증 실패와 YouTube의 연결 실패·할당량 초과·지표 누락을 자동으로 검증합니다.

## 프론트엔드

- React·TypeScript 빌드와 지원 런타임은 [프론트엔드 README](../yms-frontend/README.md)를 따릅니다.
- React 화면은 기존 `.css` 파일과 공통 스타일을 사용합니다. 주소가 일치하는 화면이 없으면 React Router의 공통 `NotFoundPage`를 표시합니다.
