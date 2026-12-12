# 데이터베이스 설계 및 ERD

> YMS의 테이블 구조, 관계, 제약조건과 데이터 정책을 정의합니다.  
> 본 문서는 현재 요구사항과 사용자 시나리오를 기준으로 기존 블로그 설계를 전면 재작성한 기준 문서입니다.

> **용어 기준:** 이 문서의 `Workspace` 엔터티는 사용자 화면에서 `제작팀`으로 표시합니다. 테이블명, 컬럼명과 ERD 엔터티명은 기존 `workspaces` / `workspace_*`를 유지합니다.

## 1. 설계 원칙

YMS의 데이터 구조는 `User → Project` 중심의 초기 구조에서 **Workspace를 업무 데이터의 최상위 경계로 사용하는 구조**로 확장합니다.

핵심 관계는 다음과 같습니다.

```text
User
 └─ Workspace Member
      ├─ Channel
      ├─ ProjectGroup
      │    └─ Project (선택적 연결)
      └─ Project
           ├─ Project Member
           ├─ Task
           ├─ Chat
           └─ VideoContent → YouTubePublication → 공개 지표

Workspace
 ├─ Expense
 ├─ Revenue
 └─ Settlement
```

주요 원칙:

- 사용자 전문 역할과 Workspace 권한을 분리합니다.
- ProjectGroup은 Workspace 소속이며 Channel을 직접 소유하지 않습니다.
- Project는 반드시 하나의 Channel에 속하고 ProjectGroup에는 선택적으로 속합니다.
- ProjectGroup과 Project의 관계는 **1:N**이며 하나의 Project가 여러 ProjectGroup에 동시에 속하지 않습니다.
- Project Task의 담당자는 `users`가 아니라 `project_members`를 참조합니다.
- Project 소유자는 `video_projects.owner_member_id`로 명시합니다.
- Expense와 Revenue는 Workspace / Channel / ProjectGroup / Project 중 **한 곳에만 직접 귀속**합니다.
- 재무 합계는 사용자가 입력한 실제 Expense·Revenue와 작업자 지급 금액을 사용합니다. 금액은 `DECIMAL`로 저장합니다.
- 핵심 관계에는 물리 FK를 적용하고, 동일 Workspace 여부처럼 단일 FK만으로 표현하기 어려운 규칙은 애플리케이션 트랜잭션에서도 재검증합니다.

### 1.1. DB 엔진과 스키마 변경

- MySQL 8.4 LTS의 InnoDB를 사용합니다.
- 기본키 컬럼은 각 테이블의 스키마 표에 정의된 이름을 사용합니다. 단일 식별자는 `user_id`, `workspace_id`처럼 대상 도메인을 나타내며, 복합키는 해당 테이블의 컬럼 조합을 사용합니다.
- 최초 스키마 생성과 이후 변경은 Flyway의 버전이 지정된 SQL 마이그레이션으로 관리합니다. Hibernate는 적용된 스키마와 Entity의 매핑을 검증합니다.
- Flyway의 초기 데이터는 공통 기준 데이터로 한정합니다. 가상 사용자·제작팀·작업·정산은 로컬 개발 데이터와 통합 테스트 픽스처로 관리합니다.

### 1.2. 날짜와 시각

- 마감일·예정일·정산 기간·비용과 수익의 발생일은 `DATE`와 Java `LocalDate`로 관리합니다. 오늘과 기간의 달력 기준은 `Asia/Seoul`입니다.
- 생성·발송·완료·확정처럼 실제로 발생한 시각은 `DATETIME`에 UTC로 저장하며 Java에서는 `Instant`를 사용합니다. JDBC 변환도 UTC를 기준으로 합니다. API는 기존 날짜·시각 계약을 따릅니다.
- 기간 양끝의 업무 날짜를 포함하는 실제 시각 조회는 시작일 00:00과 종료일 다음 날 00:00을 서울 시간에서 UTC로 환산해 하한 포함·상한 미포함 범위로 조회합니다.

### 1.3. 트랜잭션과 수정 충돌

- 쓰기는 `READ COMMITTED`를 사용합니다. 여러 행에 걸친 업무 불변조건은 관련 행을 명시적으로 잠근 뒤 최신 상태를 검증하고, 변경과 이력 저장을 같은 트랜잭션에서 처리합니다.
- 여러 쿼리를 합쳐 하나의 재무 응답을 구성하는 조회는 읽기 전용 `REPEATABLE READ` 트랜잭션에서 같은 스냅샷을 사용합니다.
- `video_projects`, `expenses`, `revenues`는 쓰기 요청의 기대 버전을 값 비교 전에 검증합니다. 행이 실제로 바뀌면 `version`을 1 증가시키며 값이 같으면 버전과 수정 시각을 유지합니다. Project의 그룹 연결·해제, 소유권·상태·보관·삭제 변경도 같은 Project 버전에 반영합니다.

---

## 2. 마스터 / 트랜잭션 및 감사 정책

### 2.1. 분류 원칙

YMS에서는 데이터 성격을 다음과 같이 구분합니다.

- **Master**: 비교적 장기간 유지되며 다른 업무 데이터의 기준이 되는 사용자, 조직, 채널, 작업 종류 등의 데이터
- **Transaction**: 초대, 프로젝트 그룹, 프로젝트, 작업, 메시지, 비용, 수익, 정산 등 실제 업무 과정에서 계속 발생하는 데이터

### 2.2. 감사 컬럼 원칙

Master 테이블에는 다음 감사 컬럼을 기본 적용합니다.

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| created_by | BIGINT | 최초 등록 사용자 ID. 시스템 또는 자기 자신이 등록하는 경우 NULL 허용 |
| created_at | DATETIME | 최초 등록 시각 |
| updated_by | BIGINT | 마지막 수정 사용자 ID |
| updated_at | DATETIME | 마지막 수정 시각 |

기존 설계처럼 모든 테이블에 `is_deleted`, `deleted_by`, `deleted_at`을 일괄 추가하지 않습니다.

삭제 또는 비활성화가 실제 업무 의미를 가지는 테이블에서만 다음 중 적절한 방식을 선택합니다.

- `is_active`
- 상태값
- `archived_at`
- `deleted_at` / `deleted_by`

Transaction 테이블에는 일반 감사 컬럼을 기본 적용하지 않습니다.

다만 실제 운용에서 반드시 필요한 행위자와 시각은 일반 감사 컬럼이 아니라 **업무 컬럼**으로 유지합니다.

예:

- Workspace 초대: `invited_by_member_id`, `sent_at`, `responded_at`
- 채팅: `sender_project_member_id`, `sent_at`
- 정산: `created_by_member_id`, `confirmed_by_member_id`, `paid_by_member_id`
- 프로젝트 삭제: `deleted_by_member_id`, `deleted_at`
- Expense / Revenue: `recorded_by_member_id`, `recorded_at`, 수정자 / 수정 시각

### 2.3. 테이블별 감사 컬럼 재검토 결과

| 테이블 | 분류 | 일반 감사 컬럼 | 운용 관점 판단 |
| --- | --- | --- | --- |
| users | Master | 적용 | 계정 정보 변경 추적 필요. 단, 회원 탈퇴 정책은 아직 확정하지 않았으므로 탈퇴 상태 컬럼은 추가하지 않음 |
| user_roles | Master | 적용 | 전문 역할 변경이 담당자 검색과 업무 배정에 영향 |
| google_identities | Mapping | 미적용 | Google 계정과 YMS 사용자의 연결 시각을 보관 |
| signup_tokens | Transaction | 미적용 | 가입 요청·만료 시각을 관리 |
| auth_sessions | Transaction | 미적용 | 로그인 세션의 생성·활동·폐기 시각을 관리 |
| auth_session_issuances | Transaction | 미적용 | 세션 발급 시도의 수명과 종료 결과를 관리 |
| auth_access_tokens | Transaction | 미적용 | 액세스 토큰의 만료 시각을 관리 |
| auth_request_limits | 제한 상태 | 미적용 | 인증 요청의 집계 시각과 만료를 관리 |
| user_policy_consents | Transaction | 미적용 | 정책 버전별 최초 동의 시각을 관리 |
| workspaces | Master | 적용 | 조직 정보 및 관리 주체 변경 추적 필요 |
| workspace_members | Master | 적용 | OWNER / ADMIN / MEMBER 권한 변경은 추적 가치가 큼 |
| channels | Master | 적용 | 채널 ID 및 연동 상태 변경이 Project와 YouTube 연동에 영향 |
| task_types | Master | 적용 | 작업 종류 추가 / 비활성화 이력 확인 필요 |
| workspace_invitations | Transaction | 미적용 | 초대자, 발송 / 응답 시각이 자체 업무 데이터이므로 별도 감사 컬럼 불필요 |
| workspace_invitation_rate_locks | 잠금 | 미적용 | 초대 한도를 검사하는 트랜잭션의 행 잠금 |
| project_groups | Transaction | 미적용 | 범용 Audit은 두지 않되 프로젝트 그룹 생성자 / 생성 시각은 업무 발생 정보로 보존 |
| video_projects | Transaction | 미적용 | 범용 Audit은 두지 않되 최초 생성자 / 생성 시각과 보관 / 삭제 라이프사이클 정보는 보존 |
| project_members | Transaction | 미적용 | 현재 참여 상태를 관리하고 변경 사건은 전용 이력 테이블에 보존 |
| project_member_histories | Transaction | 미적용 | 참여·재참여·권한 변경·종료 사건과 처리자를 보존 |
| project_owner_histories | Transaction | 미적용 | Project 소유권 이전 전후와 처리자를 보존 |
| project_status_histories | Transaction | 미적용 | 변경 전후 상태, 변경자와 변경 시각이 자체 이력 |
| project_tasks | Transaction | 적용 | 일정, 상태, 완료 시각과 논리 삭제·복원이 핵심. 정산 확정 후 금액은 Settlement Item에서 스냅샷 보존 |
| project_task_histories | History | 미적용 | 작업 생성·수정·상태 변경·반려·삭제·복원 이력 보존 |
| chat_messages | Transaction | 미적용 | 발신자와 전송 시각 자체가 감사 정보 역할 |
| chat_room_reads | Transaction | 미적용 | 현재 읽음 위치를 보관하는 상태 데이터 |
| notifications | Transaction | 미적용 | 생성 시각 / 읽음 시각 자체가 업무 데이터 |
| expenses | Transaction | **최소 추적 예외 적용** | 수동 입력 금액이 ROI에 직접 영향하므로 등록자 / 수정자와 시각 유지 |
| revenues | Transaction | **최소 추적 예외 적용** | 실제 수익 수정은 재무 성과에 직접 영향하므로 등록자 / 수정자와 시각 유지 |
| settlements | Transaction | 미적용 | 생성 / 확정 / 지급 단계별 행위자와 시각을 명시적으로 보관 |
| settlement_items | Transaction | 미적용 | CONFIRMED 시점의 불변 스냅샷 성격 |
| video_contents | Transaction | 미적용 | 게시 이력이 없는 단일 연결 초안만 물리 삭제하고 그 밖의 생명주기는 보존 |
| project_video_contents | Mapping | 미적용 | Project와 영상 결과물의 연결 사실만 관리 |
| video_content_primary_project_histories | Transaction | 미적용 | 대표 Project 변경 사건을 보존 |
| youtube_publications | Transaction | 미적용 | 게시물과 대체 관계, 생성 시각을 업무 데이터로 보존 |
| youtube_publication_status_histories | Transaction | 미적용 | 게시물 상태·종료 사유·대체 관계 변경 사건을 보존 |
| video_performances | Transaction | 미적용 | 외부 API 동기화 상태와 마지막 성공 / 시도 시각이 핵심 |

---

## 3. 전체 테이블 목록

| 도메인 | 테이블 | 설명 |
| --- | --- | --- |
| 사용자 | users | 사용자 계정 및 기본 프로필 |
| 사용자 | user_roles | 전역 고정 전문 역할의 사용자별 다중 매핑 |
| 사용자 | google_identities | Google 계정과 YMS 사용자 연결 |
| 사용자 | signup_tokens | 활성 계정 생성 전 이메일 확인 토큰 |
| 사용자 | auth_sessions | 브라우저 로그인 세션 |
| 사용자 | auth_session_issuances | 세션 발급 시도의 종료 결과 |
| 사용자 | auth_access_tokens | 세션에 연결된 액세스 토큰 |
| 사용자 | auth_request_limits | 인증 요청 제한 키별 집계 시각과 만료 |
| 사용자 | user_policy_consents | 사용자의 정책 버전별 동의 이력 |
| Workspace | workspaces | 조직 / 팀 단위 최상위 업무 영역 |
| Workspace | workspace_members | Workspace 참여자 및 권한 |
| Workspace | workspace_invitations | 이메일 기반 Workspace 초대 |
| Workspace | workspace_invitation_rate_locks | 발신 계정·수신 이메일별 초대 한도 검사 잠금 |
| Channel | channels | Workspace가 관리하는 YouTube 채널 |
| ProjectGroup | project_groups | 여러 Project를 묶는 선택적 상위 업무 단위 |
| Project | video_projects | 영상 제작 프로젝트 |
| Project | project_members | Project 참여자 및 EDIT / VIEW 권한 |
| Project | project_member_histories | Project 참여와 권한 변경 감사 이력 |
| Project | project_owner_histories | Project 소유권 이전 감사 이력 |
| Project | project_status_histories | Project 상태 변경 이력 |
| VideoContent | video_contents | 완성된 논리적 영상 결과물 |
| VideoContent | project_video_contents | Project와 영상 결과물의 다대다 연결 |
| VideoContent | video_content_primary_project_histories | 대표 Project 및 ProjectGroup 귀속 변경 이력 |
| Task | task_types | Workspace별 확장 가능한 작업 종류 |
| Task | project_tasks | 실제 세부 작업과 담당자 / 일정 / 지급액 |
| Task | project_task_histories | 작업 생성·수정·상태·삭제·복원 변경 이력 |
| Chat | chat_messages | Project 실시간 채팅 메시지 |
| Chat | chat_room_reads | Project별 사용자 마지막 읽음 위치 |
| Notification | notifications | 작업, 채팅, 초대, 정산 알림 |
| Finance | expenses | 실제 제작 비용 |
| Finance | revenues | 실제 발생 수익 |
| Settlement | settlements | 작업자 단위 정산 Header |
| Settlement | settlement_items | 정산에 포함된 Task 금액 스냅샷 |
| YouTube | youtube_publications | 영상 결과물의 실제 YouTube 게시 이력 |
| YouTube | youtube_publication_status_histories | 게시물 생명주기 변경 이력 |
| YouTube | video_performances | YouTube 게시물별 최신 공개 지표와 동기화 결과 |

---

# 4. 사용자 도메인

## 4.1. users

가입 시 이메일 소유 확인을 완료한 계정과 기본 프로필을 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| user_id | BIGINT | PK | 사용자 ID |
| email | VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin | NOT NULL, UNIQUE | 정규화한 로그인 이메일 |
| password_hash | VARCHAR(255) | NULL 허용 | 단방향 비밀번호 해시. Google로 가입한 경우 NULL |
| name | VARCHAR(50) | NOT NULL | 이름 / 닉네임 |
| profile_setup_completed_at | DATETIME | NULL | 최초 프로필 설정 완료 시각, 가입 시 NULL |
| created_by | BIGINT | NULL | 등록 사용자 ID |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 마지막 수정 사용자 ID |
| updated_at | DATETIME | NULL | 마지막 수정 시각 |

비밀번호 해시가 NULL인 사용자와 대응하는 `google_identities` 행은 같은 트랜잭션에서 생성합니다.

이메일 계정 식별에는 앞뒤 공백 제거 후 `Locale.ROOT` 소문자로 변환한 주소를 사용합니다. 정규화 결과가 255자를 넘으면 입력을 거부합니다. `users`, `signup_tokens`와 `workspace_invitations`는 정규화 결과를 저장하고 비교·중복 판정·토큰 소비에 `utf8mb4_0900_bin`을 사용합니다.

최초 전문 역할 저장과 `profile_setup_completed_at` 기록을 한 트랜잭션에서 처리합니다. `profileSetupRequired`는 완료 시각이 NULL인지로 판단합니다.

> 회원 탈퇴 및 탈퇴 이메일 재사용 정책은 현재 요구사항에서 확정하지 않았으므로 `WITHDRAWN`, `is_deleted` 등의 계정 상태는 이번 설계에 포함하지 않습니다.

## 4.2. user_roles

한 사용자가 여러 전문 역할을 동시에 가질 수 있도록 합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| user_role_id | BIGINT | PK | 역할 매핑 ID |
| user_id | BIGINT | FK → users | 사용자 |
| role_name | VARCHAR(30) | NOT NULL | CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER |
| is_active | BOOLEAN | NOT NULL | 현재 사용 여부 |
| created_by | BIGINT | NULL | 등록 사용자 |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 수정 사용자 |
| updated_at | DATETIME | NULL | 수정 시각 |

제약:

- `UNIQUE(user_id, role_name)`
- 역할을 다시 선택하는 경우 새 행을 만들기보다 `is_active`를 재활성화합니다.
- 역할명은 애플리케이션 Enum으로 관리합니다.
- 모든 전문 역할은 담당자 검색과 필터에 동일하게 사용하며 특정 역할에 기능이나 재무 권한을 부여하지 않습니다.
- 세부 업무 종류는 `task_types`에서 Workspace별로 확장하며 전문 역할을 사용자 정의하지 않습니다.

## 4.3. signup_tokens

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| signup_token_id | BIGINT | PK | 가입 확인 요청 ID |
| email | VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin | NOT NULL | 정규화된 가입 이메일 |
| token_hash | BINARY(32) | NOT NULL, UNIQUE | 가입 토큰의 SHA-256 해시 |
| created_at | DATETIME | NOT NULL | 발급 시각 |
| expires_at | DATETIME | NOT NULL | 만료 시각 |
| google_issuer | VARCHAR(64) | NULL 허용 | Google 흐름의 정규화된 발급자 |
| google_subject | VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin | NULL 허용 | Google 흐름의 `sub` |
| google_browser_hash | BINARY(32) | NULL 허용 | Google 확인 쿠키의 SHA-256 해시 |
| google_auth_revision | BINARY(16) | NULL 허용 | 외부 이메일 확인을 시작한 브라우저의 인증 변경값 |
| google_name | VARCHAR(50) | NULL 허용 | Google 가입에 사용할 표시명 |

`(email, created_at)`, `expires_at`, `google_browser_hash`에 인덱스를 둡니다. 일반 이메일 토큰은 Google 필드가 모두 NULL이며, Google 이메일 확인 토큰은 발급자·`sub`·쿠키 해시·인증 변경값이 모두 있어야 합니다. 이 구분은 CHECK로 검증합니다. 계정 생성에 성공한 트랜잭션에서 같은 이메일의 가입 토큰을 모두 제거합니다. 만료 토큰은 정리 대상입니다.

## 4.4. auth_sessions

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| auth_session_id | BIGINT | PK | 브라우저 로그인 세션 ID |
| user_id | BIGINT | NOT NULL, FK → users | 인증 사용자 |
| session_token_hash | BINARY(32) | NOT NULL, UNIQUE | 세션 쿠키 값의 SHA-256 해시 |
| session_context | BINARY(16) | NOT NULL, UNIQUE | 액세스 토큰 응답에 제공하는 비밀이 아닌 세션 구분값 |
| auth_method | VARCHAR(20) | NOT NULL, CHECK | EMAIL_PASSWORD / GOOGLE |
| created_at | DATETIME | NOT NULL | 최초 인증 시각 |
| last_activity_at | DATETIME | NOT NULL | 마지막 활동 시각, 최초에는 최초 인증 시각 |
| revoked_at | DATETIME | NULL | 로그아웃 또는 새 브라우저 세션 발급으로 폐기한 시각 |

`user_id`와 `created_at`에 인덱스를 둡니다. 세션 만료는 [인증 설계](인증%20설계.md#로그인-세션)의 기준으로 계산합니다. 만료 세션은 정리 대상입니다.

### 4.4.1. auth_session_issuances

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| auth_session_issuance_id | BIGINT | PK | 발급 시도 ID |
| token_hash | BINARY(32) | NOT NULL, UNIQUE | 발급 시도 토큰의 SHA-256 해시 |
| created_at | DATETIME | NOT NULL | 준비 시각 |
| expires_at | DATETIME | NOT NULL | 발급 승인 만료 시각 |
| finalized_at | DATETIME | NULL | 세션 발급, 세션 없는 종료 또는 정리 시각 |
| auth_session_id | BIGINT | NULL, UNIQUE, FK → auth_sessions, ON DELETE SET NULL | 발급 결과에 연결된 세션 |
| session_link_valid | TINYINT | VIRTUAL INVISIBLE 생성 컬럼 | `auth_session_id IS NULL OR finalized_at IS NOT NULL` |

`expires_at`과 `created_at`에 정리용 인덱스를 둡니다. `expires_at`은 준비 시각에서 2분 후이며 새 발급에 적용합니다. 정리 요청은 만료 시각이 지난 시도에도 적용합니다. 세션이 없는 발급 시도는 `expires_at`이 지나면, 세션이 연결된 시도는 `created_at`에서 9시간이 지나면 제거합니다. `auth_session_id`가 있으면 `finalized_at`이 필수입니다. `CHECK (session_link_valid = 1)`로 검증합니다. 동일 시도의 발급·정리는 이 행에 쓰기 잠금을 획득한 뒤 판정합니다.

## 4.5. auth_access_tokens

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| auth_access_token_id | BIGINT | PK | 액세스 토큰 ID |
| auth_session_id | BIGINT | NOT NULL, FK → auth_sessions, ON DELETE CASCADE | 발급에 사용한 서버 세션 |
| token_hash | BINARY(32) | NOT NULL, UNIQUE | 액세스 토큰의 SHA-256 해시 |
| expires_at | DATETIME | NOT NULL | 액세스 토큰 만료 시각 |

`auth_session_id`와 `expires_at`에 인덱스를 둡니다. 토큰으로 인증할 때 상위 세션의 만료와 폐기 여부를 함께 확인합니다. 만료 토큰은 정리 대상입니다.

## 4.6. google_identities

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| google_identity_id | BIGINT | PK | Google 연결 ID |
| user_id | BIGINT | NOT NULL, FK → users | 연결된 YMS 사용자 |
| issuer | VARCHAR(64) | NOT NULL | 정규화된 Google 토큰 발급자 |
| subject | VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin | NOT NULL | Google 토큰의 `sub` |
| created_at | DATETIME | NOT NULL | 연결 시각 |

`UNIQUE(issuer, subject)`와 `UNIQUE(user_id, issuer)`를 적용합니다.

## 4.7. auth_request_limits

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| scope | VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin | PK 일부, CHECK | `SIGNUP_EMAIL` / `SIGNUP_MAIL_IP` / `SIGNUP_MAIL_DAILY` / `SMTP_MAIL_DAILY` / `LOGIN_IP` / `LOGIN_EMAIL_IP` / `SIGNUP_CONFIRM_IP` / `SESSION_ISSUANCE_IP` |
| key_hash | BINARY(32) | PK 일부 | 제한 범위와 정규화한 키를 결합한 HMAC-SHA-256 |
| event_times | JSON | NOT NULL, CHECK | 시간순으로 정렬한 UTC epoch 밀리초 정수 배열. 최대 200개 |
| expires_at | DATETIME(3) | NOT NULL | 마지막 집계 시각에 해당 범위의 제한 기간을 더한 UTC 시각 |

기본키는 `(scope, key_hash)`, 만료 정리 인덱스는 `expires_at`입니다. `CHECK`는 `JSON_TYPE(event_times) = 'ARRAY' AND JSON_LENGTH(event_times) <= 200`을 적용합니다. 같은 밀리초에 기록된 다른 요청도 각각 보존합니다. [인증 요청 제한](인증%20설계.md#인증-요청-제한)과 [공용 SMTP 발송 예산](인증%20설계.md#공용-smtp-발송-예산)의 범위별 한도를 적용합니다.

- 키 입력은 범위 문자열과 `SIGNUP_EMAIL`의 정규화 이메일, `LOGIN_IP`·`SIGNUP_CONFIRM_IP`의 정규화 IP, 또는 `LOGIN_EMAIL_IP`의 정규화 이메일과 정규화 IP입니다. 문자열은 UTF-8, IP는 네트워크 바이트 순서의 4바이트 또는 16바이트를 사용하며 IPv4 매핑 IPv6는 IPv4로 통일합니다. 각 값에 바이트 길이(2바이트 unsigned big-endian)를 앞세워 이어 붙인 뒤 `AUTH_RATE_LIMIT_HMAC_KEY`로 해시합니다. 키는 32바이트 난수의 패딩 포함 표준 Base64로 주입하고 재시작 후에도 같은 값을 사용합니다. 이메일·IP 원문은 이 테이블에 저장하지 않습니다.
- `SIGNUP_MAIL_IP`와 `SESSION_ISSUANCE_IP` 키에는 정규화 IPv4 또는 하위 64비트를 0으로 만든 IPv6 주소를 사용합니다. `SIGNUP_MAIL_DAILY`, `SMTP_MAIL_DAILY`는 각각 범위 문자열만으로 서비스 전체의 키 한 개를 생성합니다. 발급 시도 준비는 `SESSION_ISSUANCE_IP`로 접수를 기록하고 같은 트랜잭션에서 시도를 생성합니다.
- `INSERT ... ON DUPLICATE KEY UPDATE`로 키의 행을 없으면 생성하고 있으면 배타 잠금을 획득합니다. 새 행은 빈 배열과 현재 UTC 시각을 만료값으로 지정합니다. 로그인은 `LOGIN_IP` 다음 `LOGIN_EMAIL_IP` 순서로 잠급니다. 최초 키 생성과 잠금이 같은 SQL에 있어야 하므로 이 연산에는 MySQL 네이티브 SQL을 사용합니다. 첫 키 생성부터 판정·집계 갱신까지 한 트랜잭션으로 처리합니다. [MySQL 8.4 행 잠금](https://dev.mysql.com/doc/refman/8.4/en/innodb-locks-set.html)
- 가입 메일은 `SIGNUP_EMAIL` → `SIGNUP_MAIL_IP` → `SIGNUP_MAIL_DAILY` → `SMTP_MAIL_DAILY` 순서로 잠그고 접수 시각을 모두 기록합니다. 초대 생성은 기존 초대 잠금 뒤 `SMTP_MAIL_DAILY`를 잠그고, 예약 시각과 초대 생성을 같은 트랜잭션에서 기록합니다. 한도별로 가장 오래된 유효한 기록이 범위를 벗어나는 시각의 최댓값을 사용해 `Retry-After`를 계산합니다. 발송 전용 트랜잭션은 SMTP 입출력이나 가입 여부 확인을 포함하지 않습니다.
- 잠금 이후 DB UTC 시각을 읽고 `(현재 시각 − 제한 기간, 현재 시각]`의 기록만 사용합니다. 가입 메일 요청은 접수 시각, 로그인·링크 확인은 해당 실패 판정 시각을 기록합니다. 실패 기록은 에러 응답을 반환하기 전에 확정합니다. 성공 요청은 유효한 실패 기록과 만료 시각을 유지합니다.
- 앱 시작 후 매분 인덱스로 만료 행을 최대 500개씩 조회합니다. 삭제 트랜잭션은 한 기본키만 대상으로 하며 `expires_at <= 현재 UTC 시각` 조건을 다시 확인합니다. 조회에서 만료 기록은 즉시 제외하므로 정리 주기는 한도 해제 시점에 영향을 주지 않습니다.

## 4.8. user_policy_consents

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| user_id | BIGINT | PK 일부, FK → users | 인증 사용자 ID |
| policy_version | VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin | PK 일부 | 이용약관과 개인정보 처리방침의 공통 배포 버전 |
| accepted_at | DATETIME(3) | NOT NULL | 해당 버전 최초 동의 시각(UTC) |

`(user_id, policy_version)` 복합 PK를 사용합니다. 현재 버전의 행이 있을 때만 업무 기능에 접근할 수 있습니다. 동일 버전의 동의를 동시에 등록해도 한 행과 최초 시각을 유지합니다.

---

# 5. Workspace 및 Channel 도메인

## 5.1. workspaces

YMS의 업무 데이터가 속하는 최상위 조직 단위입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| workspace_id | BIGINT | PK | Workspace ID |
| name | VARCHAR(100) | NOT NULL | Workspace명 |
| description | VARCHAR(500) | NULL | 설명 |
| is_deleted | BOOLEAN | NOT NULL | 논리 삭제 여부 |
| created_by | BIGINT | NULL | 등록 사용자 |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 수정 사용자 |
| updated_at | DATETIME | NULL | 수정 시각 |
| deleted_by | BIGINT | NULL | 삭제 사용자 |
| deleted_at | DATETIME | NULL | 삭제 시각 |

Workspace 삭제 시 하위 업무 이력까지 즉시 물리 삭제하지 않습니다.

## 5.2. workspace_members

사용자가 Workspace 안에서 가지는 조직 권한을 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| workspace_member_id | BIGINT | PK | Workspace 멤버 ID |
| workspace_id | BIGINT | FK → workspaces | Workspace |
| user_id | BIGINT | FK → users | 사용자 |
| workspace_role | VARCHAR(20) | NOT NULL | OWNER / ADMIN / MEMBER |
| status | VARCHAR(20) | NOT NULL | ACTIVE / LEFT / REMOVED |
| joined_at | DATETIME | NOT NULL | 참여 시각 |
| left_at | DATETIME | NULL | 탈퇴 / 제외 시각 |
| created_by | BIGINT | NULL | 등록 사용자 |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 수정 사용자 |
| updated_at | DATETIME | NULL | 수정 시각 |

제약:

- `UNIQUE(workspace_id, user_id)`
- Workspace에는 항상 최소 한 명의 ACTIVE OWNER가 존재해야 합니다.
- ACTIVE OWNER 수를 바꾸는 요청은 해당 제작팀의 현재 ACTIVE OWNER와 요청자·변경 대상의 `workspace_members` 행을 같은 ID 순서로 잠그고 최신 상태로 변경 후 ACTIVE OWNER 수를 확인합니다. Project 관련 잠금은 멤버 행 잠금 이후에 획득합니다.
- 복수 OWNER를 허용하며 OWNER만 다른 ACTIVE 멤버에게 OWNER 권한을 부여할 수 있습니다.
- OWNER는 다른 ACTIVE OWNER가 있을 때만 자신의 권한을 ADMIN 또는 MEMBER로 변경할 수 있습니다.
- ADMIN은 일반 MEMBER만 제외할 수 있으며 OWNER·ADMIN 권한 변경과 제외는 허용하지 않습니다.
- Project 생성·소유권 이전, Project Member 변경, Workspace 멤버 제외·탈퇴는 `workspace_members` → `video_projects` → `project_members` 순서로 필요한 행을 잠그고 커밋까지 유지합니다. 같은 종류의 여러 행은 ID 오름차순으로 잠급니다. 생성은 소유자가 될 멤버 행을 잠근 뒤 ACTIVE인지 확인합니다. 제외·탈퇴는 대상 멤버의 행을 잠근 뒤 `deleted_at IS NULL`인 소유 Project가 없는지 다시 확인합니다. 보관 Project도 확인 대상입니다.
- 멤버를 LEFT 또는 REMOVED로 변경할 때 해당 멤버의 ACTIVE `project_members`를 같은 트랜잭션에서 비활성화하고 `left_at`을 기록합니다.
- 재참여 시 중복 행을 만들지 않고 기존 멤버 상태를 ACTIVE, Workspace 권한을 MEMBER로 변경하지만 이전 Project 소유권과 `project_members` 상태를 자동 복구하지 않습니다.
- 현재 사용자의 제작팀 나가기는 해당 Workspace Member를 LEFT로 변경하며, 관리자가 다른 멤버를 제외하는 REMOVED와 구분합니다.
- 마지막 ACTIVE OWNER는 LEFT로 변경할 수 없습니다. 비삭제 Project를 소유한 멤버도 LEFT 또는 REMOVED로 변경할 수 없습니다.
- 제외·탈퇴 영향 화면의 소유 Project, 활성 Project 참여와 미완료 Task 수는 현재 데이터를 집계한 파생 값이며 별도 컬럼으로 저장하지 않습니다.
- 미완료 Task 수는 대상 제작팀 멤버의 ACTIVE `project_members` 행을 담당자로 참조하는 `project_tasks` 중 상태가 COMPLETED가 아닌 행을 집계합니다.
- Workspace Member 상태 변경과 대상의 ACTIVE Project Member 비활성화 및 Project Member 이력 추가는 하나의 트랜잭션에서 처리합니다.

## 5.3. workspace_invitations

Workspace 초대 흐름을 기록합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| workspace_invitation_id | BIGINT | PK | 초대 ID |
| workspace_id | BIGINT | FK → workspaces | 초대 대상 Workspace |
| email | VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin | NOT NULL | 정규화한 초대 이메일 |
| invited_user_id | BIGINT | FK → users, NULL | 이미 가입된 사용자 또는 가입 후 연결된 사용자 |
| invited_by_member_id | BIGINT | FK → workspace_members | 초대한 OWNER / ADMIN |
| status | VARCHAR(20) | NOT NULL | PENDING / ACCEPTED / REJECTED / CANCELLED |
| sent_at | DATETIME | NOT NULL | 초대 생성 시각 |
| expires_at | DATETIME | NULL | 초대 만료 시각 |
| responded_at | DATETIME | NULL | 수락 / 거절 시각 |

초대 생성 트랜잭션은 [초대 한도 잠금](#531-workspace_invitation_rate_locks)의 발신 계정 키와 수신 이메일 키를 차례로 잠근 뒤 요청자와 수신자의 기존 `workspace_members` 행을 ID 오름차순으로 잠급니다. 잠금 후 최신 권한, ACTIVE 멤버 여부 및 같은 제작팀의 유효 PENDING 초대를 확인한 뒤 [4.10의 초대 한도](REST%20API%20명세.md#410-workspace-초대-생성)를 검사하고 공용 SMTP 예약을 같은 트랜잭션에 기록합니다.

한도는 `sent_at`이 `(기준 시각 - 한도 기간, 기준 시각]`에 속하는 초대 행을 셉니다. 잠금 획득 후 초 단위 UTC 기준 시각을 한 번 읽고 새 초대의 `sent_at`에도 같은 값을 사용합니다. 발신 계정은 `invited_by_member_id`로 연결한 `workspace_members.user_id`를 기준으로, 수신 이메일은 `email`의 정확한 일치를 기준으로 집계합니다. `workspace_id`와 `status` 조건은 생략합니다. 각 한도의 해제 시각은 해당 집계에서 최신순으로 한도 번째 초대의 `sent_at`에 해당 기간을 더한 값입니다.

조회 인덱스는 `workspace_invitations(invited_by_member_id, sent_at)`과 `workspace_invitations(email, sent_at)`을 사용합니다. 초대는 삭제 대신 상태를 갱신해 이력을 보존합니다. 기존 회원의 알림과 초대를 함께 커밋하고, 미가입자 메일은 초대 커밋 후 발송합니다.

새 초대에는 `sent_at`부터 7일 후의 만료 시각을 기록합니다. PENDING 초대는 `expires_at`이 NULL이거나 현재보다 이후일 때 유효합니다. EXPIRED는 `status=PENDING AND expires_at <= now`에서 파생합니다.

수락·거절·취소는 대상의 수신 이메일 키, 요청자 또는 수신자의 기존 `workspace_members` 행(ID 오름차순), 대상 `workspace_invitations` 행 순으로 배타 잠금을 획득하고 커밋까지 유지합니다. 수신 이메일 키는 같은 이메일에 대한 초대 중복 검사와 멤버십 최초 생성을 직렬화합니다. 잠금 후 현재 권한, 수신자, `PENDING` 상태와 만료를 다시 검증합니다. `expires_at`이 잠금 후 확인한 UTC 시각과 같거나 그보다 이르면 만료로 처리합니다.

수락은 새 멤버십 생성 또는 LEFT·REMOVED 멤버십의 ACTIVE·MEMBER 복구를 `ACCEPTED` 전이 및 `responded_at` 기록과 함께 한 트랜잭션에서 커밋합니다. 기존 ACTIVE 멤버에게 이미 부여된 권한은 유지하며 해당 수락을 거절합니다. 복구는 [5.2의 재참여 규칙](#52-workspace_members)을 따릅니다. 거절은 `REJECTED`와 `responded_at`만 기록하고 취소는 `CANCELLED`로 전이합니다. 검증이나 DB 변경에 실패하면 멤버십과 초대 상태를 모두 유지합니다.

### 5.3.1. workspace_invitation_rate_locks

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| scope | VARCHAR(9) | PK 일부, CHECK IN (`SENDER`, `RECIPIENT`) | 발신 계정 또는 수신 이메일 구분 |
| key_hash | BINARY(32) | PK 일부 | `SENDER`는 발신 `user_id`를 10진수로 표현한 문자열, `RECIPIENT`는 정규화 이메일을 입력으로 하는 SHA-256. 입력을 UTF-8로 인코딩해 해시한 32바이트 |

기본키는 `(scope, key_hash)`입니다. 초대 생성 트랜잭션 안에서 각 키에 `INSERT ... ON DUPLICATE KEY UPDATE`를 실행해 첫 요청의 키를 생성하고 기존 키는 값 변경 없이 잠급니다. 키 생성과 배타 잠금을 한 문장으로 처리해야 하므로 이 연산에는 MySQL 네이티브 SQL을 사용합니다. 잠금 행은 초대 이력과 함께 보존합니다.

## 5.4. channels

Workspace에서 관리하는 YouTube 채널입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| channel_id | BIGINT | PK | Channel ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| name | VARCHAR(150) | NOT NULL | 채널명 |
| youtube_channel_id | VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin | NULL | 대소문자를 보존하는 YouTube Channel ID |
| youtube_channel_url | VARCHAR(255) | NULL | 채널 URL |
| description | VARCHAR(500) | NULL | 설명 |
| integration_status | VARCHAR(20) | NOT NULL | MANUAL / CONNECTED / DISCONNECTED / ERROR |
| is_active | BOOLEAN | NOT NULL | 신규 Project에서 사용 가능 여부 |
| created_by | BIGINT | NULL | 등록 사용자 |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 수정 사용자 |
| updated_at | DATETIME | NULL | 수정 시각 |

제약:

- `UNIQUE(workspace_id, youtube_channel_id)`를 적용합니다. 조회와 중복 검사는 `ascii_bin` 비교를 사용하며 대소문자 변환을 하지 않습니다.
- 채널명만 필수이며 `youtube_channel_id`, `youtube_channel_url`과 `description`은 입력하지 않을 수 있습니다.
- ID나 URL을 참고 정보로 입력했더라도 실제 연동 절차가 완료되지 않았으면 `integration_status=MANUAL`을 유지합니다.
- Project와 Channel을 직접 참조하는 비용·수익 등 업무 데이터에서 사용하지 않는 Channel만 물리 삭제할 수 있습니다.
- 업무 데이터가 연결된 Channel은 삭제하지 않고 비활성화하며 기존 이력을 유지합니다.

---

# 6. ProjectGroup 및 Project 도메인

## 6.1. project_groups

여러 Project의 실제 비용과 외부 수익을 함께 분석하기 위한 선택적 상위 단위입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_group_id | BIGINT | PK | ProjectGroup ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| name | VARCHAR(150) | NOT NULL | 프로젝트 그룹명 |
| description | TEXT | NULL | 설명 |
| start_date | DATE | NULL | 시작일 |
| end_date | DATE | NULL | 종료일 |
| status | VARCHAR(20) | NOT NULL | PLANNING / ACTIVE / COMPLETED / CANCELLED |
| created_by_member_id | BIGINT | FK → workspace_members | 프로젝트 그룹 생성자 |
| created_at | DATETIME | NOT NULL | 프로젝트 그룹 생성 시각 |

`created_by_member_id`와 `created_at`은 범용 감사 컬럼이 아니라 프로젝트 그룹이 누가 언제 생성했는지를 보존하는 업무 발생 정보입니다.

정책:

- 생성 상태는 PLANNING입니다.
- 같은 Workspace에서는 이름의 앞뒤 공백을 제거하고 영문 대소문자를 구분하지 않은 값으로 중복을 검증합니다.
- ProjectGroup은 Channel FK를 가지지 않으며 서로 다른 Channel의 Project를 포함할 수 있습니다.
- COMPLETED / CANCELLED 상태에는 새 Project를 연결하지 않지만 Expense와 Revenue는 추가하거나 정정할 수 있습니다.
- 연결된 Project, 직접 Expense 또는 직접 Revenue가 하나라도 존재하면 삭제하지 않고 COMPLETED / CANCELLED 상태로 이력을 보존합니다.
- 연결 데이터가 전혀 없는 ProjectGroup만 삭제할 수 있으며 서비스 계층에서 삭제 직전에 다시 검증합니다.

## 6.2. video_projects

영상 제작과 협업의 핵심 Transaction입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_id | BIGINT | PK | Project ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| channel_id | BIGINT | FK → channels | 담당 Channel |
| project_group_id | BIGINT | FK → project_groups, NULL | 선택적 ProjectGroup |
| owner_member_id | BIGINT | FK → workspace_members | Project 소유자 |
| title | VARCHAR(150) | NOT NULL | 프로젝트 제목 |
| content | TEXT | NULL | 기획 내용 |
| default_video_type | VARCHAR(20) | NOT NULL | 새 VideoContent의 초기 LONG / SHORTS 값 |
| status | VARCHAR(20) | NOT NULL | PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 잠금 버전 |
| due_date | DATE | NULL | 제작 마감일 |
| planned_upload_date | DATE | NULL | 업로드 예정일 |
| created_by_member_id | BIGINT | FK → workspace_members | Project 최초 생성자 |
| created_at | DATETIME | NOT NULL | Project 생성 시각 |
| updated_at | DATETIME | NOT NULL | Project 최종 수정 시각과 목록 기본 정렬 기준 |
| archived_by_member_id | BIGINT | FK → workspace_members, NULL | 보관 처리 사용자 |
| archived_at | DATETIME | NULL | 보관 시각 |
| deleted_by_member_id | BIGINT | FK → workspace_members, NULL | 삭제 처리 사용자 |
| deleted_at | DATETIME | NULL | 논리 삭제 시각 |

정책:

- Project는 반드시 하나의 Channel에 속합니다.
- ProjectGroup은 선택값이며 한 Project는 최대 하나의 ProjectGroup에만 속합니다.
- ProjectGroup 연결 생성, 변경과 해제는 Workspace OWNER와 ADMIN만 수행합니다.
- ProjectGroup을 변경하면 Project 직접 Expense, Revenue와 Task 지급 금액은 Project를 따라 새 그룹의 재무 집계에 반영합니다.
- `workspace_id`는 Channel을 통해 유추할 수 있지만 tenant 범위 조회와 권한 검증을 위해 명시적으로 유지합니다.
- 논리 삭제되지 않은 Project의 `owner_member_id`는 동일 Workspace의 ACTIVE 멤버여야 합니다. 논리 삭제 Project는 당시 소유자를 이력으로 유지하므로 LEFT 또는 REMOVED 멤버를 참조할 수 있습니다.
- Owner는 `project_members`에도 EDIT 권한 참여자로 등록하는 것을 애플리케이션 규칙으로 둡니다.
- 현재 Owner에 해당하는 Project Member는 비활성화하거나 VIEW로 낮출 수 없습니다.
- Owner 변경 대상은 같은 Project의 ACTIVE EDIT Project Member여야 하며, 참여자 생성·재활성화 또는 VIEW의 자동 승격과 소유권 이전을 한 동작으로 처리하지 않습니다.
- 이전 Owner가 ACTIVE Workspace Member이면 일반 EDIT Project Member로 남습니다. 이후 제작팀에서 제외·탈퇴하면 다른 Project 참여와 함께 비활성화합니다.
- `created_by_member_id`와 `created_at`은 Owner 변경과 무관하게 최초 생성 정보를 유지합니다.
- 삭제는 하위 Task, Chat, Expense, Revenue 이력을 보존하기 위해 논리 삭제를 사용합니다.
- 보관과 삭제는 Project 진행 상태와 별도입니다.
- 생성 시 status는 PLANNING 또는 EDITING만 허용하며 별도 입력이 없으면 PLANNING을 사용합니다.
- `channel_id`와 `default_video_type`은 새 VideoContent 및 YouTubePublication 입력의 기본값이며 실제 결과물 유형이나 게시 Channel을 확정하지 않습니다.
- UPLOADED / CANCELLED만 보관할 수 있고 활성 상태로 변경하면 `archived_by_member_id`와 `archived_at`을 null로 되돌립니다.
- 삭제된 Project의 재무·정산 이력은 출처와 함께 보존합니다. SCR-12 재무 금액의 포함 기준은 [15장](#15-집계-및-파생-데이터-정책)을 따릅니다.

## 6.3. video_contents

사용자에게 한 편의 콘텐츠로 인식되는 완성 영상 결과물입니다. 제작 과정인 Project와 실제 플랫폼 업로드인 YouTubePublication 사이의 논리적 단위입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| video_content_id | BIGINT | PK | 영상 결과물 ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| primary_project_id | BIGINT | FK → video_projects | 콘텐츠의 대표 Project |
| title | VARCHAR(150) | NOT NULL | 영상 결과물 제목 |
| video_type | VARCHAR(20) | NOT NULL | LONG / SHORTS |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 잠금 버전 |
| created_at | DATETIME | NOT NULL | 생성 시각 |
| deleted_at | DATETIME | NULL | 논리 삭제 시각 |

정책:

- VideoContent는 게시 전에도 생성할 수 있으며 하나 이상의 Project와 연결되어야 합니다.
- `primary_project_id`는 `project_video_contents`에 연결된 Project 중 하나여야 하며 같은 Workspace에 속해야 합니다.
- 연결된 모든 Project 상세에서 결과물과 게시물별 공개 지표를 조회할 수 있습니다.
- 대표를 같은 ProjectGroup 안에서 변경하거나 양쪽 모두 그룹이 없으면 현재·새 Project를 모두 관리할 수 있는 프로젝트 소유자, EDIT 참여자와 Workspace 관리자가 변경할 수 있습니다. ProjectGroup 경계가 달라지는 변경은 OWNER와 ADMIN만 수행합니다.
- 연결된 활성 Project 중 하나의 소유자 또는 ACTIVE EDIT 참여자와 Workspace OWNER·ADMIN은 공유 VideoContent의 제목과 영상 유형을 수정할 수 있습니다.
- 제목·유형·Project 연결·대표 변경은 최신 `version`을 검증한 뒤 변경 시 증가시킵니다. 하위 YouTubePublication은 자체 `version`을 사용합니다.
- Project를 삭제할 때 연결과 결과물 이력을 보존합니다. 다른 활성 연결 Project가 있으면 사용자가 새 대표를 지정한 뒤 삭제하고, 연결된 활성 Project가 없으면 기존 `primary_project_id`를 역사적 대표로 유지합니다.
- YouTubePublication이 한 건도 없고 Project 연결이 하나뿐인 VideoContent는 사용자 확인과 최신 version 검증 후 `video_content_primary_project_histories`, `project_video_contents`, `video_contents` 순서로 한 트랜잭션에서 물리 삭제합니다. 게시 이력이 있거나 여러 Project에 연결된 결과물은 삭제하지 않습니다.

## 6.4. project_video_contents

Project와 VideoContent의 다대다 관계를 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_id | BIGINT | PK, FK → video_projects | 연결 Project |
| video_content_id | BIGINT | PK, FK → video_contents | 연결 영상 결과물 |
| linked_at | DATETIME | NOT NULL | 연결 시각 |

정책:

- 복합 PK `PRIMARY KEY(project_id, video_content_id)`로 중복 연결을 차단합니다.
- 하나의 Project는 0개 이상의 VideoContent와 연결할 수 있고 하나의 VideoContent는 1개 이상의 Project와 연결할 수 있습니다.
- 양쪽 데이터는 반드시 같은 Workspace에 속해야 하며 서비스 계층에서 검증합니다.
- 새 연결은 요청자가 기존 VideoContent를 관리할 수 있고 연결 대상의 논리 삭제되지 않은 활성 Project에서도 소유자 또는 ACTIVE EDIT이거나 Workspace OWNER·ADMIN일 때만 허용합니다. 보관 Project는 복원 전까지 신규 연결·해제·대표 변경 대상에서 제외합니다.
- VideoContent의 마지막 Project 연결은 해제할 수 없습니다. Project 논리 삭제는 연결 행을 제거하지 않으므로 별도로 허용합니다.

## 6.5. video_content_primary_project_histories

VideoContent의 대표 Project 변경 사건을 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| primary_project_history_id | BIGINT | PK | 대표 Project 변경 이력 ID |
| video_content_id | BIGINT | FK → video_contents | 대상 영상 결과물 |
| from_project_id | BIGINT | FK → video_projects, NULL | 이전 대표 Project, 최초 지정이면 NULL |
| to_project_id | BIGINT | FK → video_projects | 새 대표 Project |
| from_project_group_id | BIGINT | NULL | 변경 당시 이전 ProjectGroup ID 스냅샷 |
| to_project_group_id | BIGINT | NULL | 변경 당시 새 ProjectGroup ID 스냅샷 |
| change_reason_type | VARCHAR(40) | NULL | 사용자 대표 변경 사유: MERGED / CONNECTION_CORRECTION / PERFORMANCE_ATTRIBUTION / OTHER, 최초·시스템 이력은 NULL |
| change_reason | VARCHAR(255) | NULL | 변경 사유 |
| changed_by_member_id | BIGINT | FK → workspace_members | 변경 사용자 |
| changed_at | DATETIME | NOT NULL | 변경 시각 |

ProjectGroup ID는 변경 당시 대표 Project가 속한 그룹을 기록한 스냅샷입니다. 대표 변경과 이력 추가는 같은 트랜잭션에서 수행합니다.

## 6.6. project_members

Project에 참여하는 Workspace Member와 프로젝트 권한을 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_member_id | BIGINT | PK | Project 참여자 ID |
| project_id | BIGINT | FK → video_projects | Project |
| workspace_member_id | BIGINT | FK → workspace_members | Workspace 멤버 |
| permission_level | VARCHAR(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin | NOT NULL | EDIT / VIEW |
| is_active | BOOLEAN | NOT NULL | 현재 Project 참여 여부 |
| joined_at | DATETIME | NOT NULL | Project 참여 시각 |
| left_at | DATETIME | NULL | Project 제외 시각 |

제약:

- `UNIQUE(project_id, workspace_member_id)`
- Project와 Workspace Member가 동일 Workspace에 속하는지는 서비스 계층에서 재검증합니다.
- VIEW는 조회 및 채팅 가능, Project / Task 수정 불가입니다.
- 현재 Project Owner에 해당하는 Project Member는 제거하거나 비활성화할 수 없으며 VIEW로 권한을 낮출 수도 없습니다. 소유권 이전을 먼저 완료해야 합니다.
- LEFT 또는 REMOVED 멤버가 Workspace에 재참여해도 기존 Project Member 행을 자동 재활성화하지 않습니다.
- 참여 종료 Project Member를 다시 추가할 때 `UNIQUE(project_id, workspace_member_id)`에 해당하는 기존 행을 재사용합니다. 새 권한과 `joined_at`을 기록하고 `left_at`을 NULL로 되돌리며 이전 권한은 자동 복구하지 않습니다.
- EDIT에서 VIEW로 변경하거나 `is_active=false`로 전환해도 기존 `project_tasks.assignee_project_member_id` 참조는 이력으로 유지합니다.
- ACTIVE EDIT로 재참여하면 여전히 해당 Project Member를 참조하는 미완료 Task의 담당 자격이 자동 회복됩니다. 별도 재지정 상태 컬럼은 두지 않고 Project Member의 현재 활성 상태와 권한으로 계산합니다.
- Project Member와 Workspace 멤버 변경은 [5.2의 잠금 규칙](#52-workspace_members)을 따릅니다.
- 잠금 이후 최신 상태를 다시 검증하고 저장 직전에 현재 `video_projects.owner_member_id`에 해당하는 Project Member가 ACTIVE EDIT인지 확인합니다.

## 6.7. project_member_histories

Project Member의 참여와 권한 변경 사건을 append-only로 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_member_history_id | BIGINT | PK | Project Member 이력 ID |
| project_member_id | BIGINT | FK → project_members | 대상 Project Member |
| event_type | VARCHAR(30) | NOT NULL | BASELINE / JOINED / REJOINED / PERMISSION_CHANGED / LEFT |
| from_permission_level | VARCHAR(10) | NULL | 변경 전 EDIT / VIEW |
| to_permission_level | VARCHAR(10) | NULL | 변경 후 EDIT / VIEW |
| from_is_active | BOOLEAN | NULL | 변경 전 참여 활성 상태 |
| to_is_active | BOOLEAN | NOT NULL | 변경 후 참여 활성 상태 |
| change_source | VARCHAR(30) | NOT NULL | SYSTEM / PROJECT_MEMBER_MANAGEMENT / WORKSPACE_MEMBERSHIP |
| changed_by_member_id | BIGINT | FK → workspace_members, NULL | 처리자. SYSTEM 초기화는 NULL |
| changed_at | DATETIME | NOT NULL | 사건 발생 시각 |

정책:

- 업무 변경과 이력 추가는 같은 트랜잭션에서 처리하며 이력 행은 수정·삭제하지 않습니다.
- Workspace 제외·탈퇴로 Project Member가 비활성화될 때도 LEFT와 `WORKSPACE_MEMBERSHIP` 발생 경로를 기록합니다.
- 기존 Project Member에는 BASELINE을 한 번 생성합니다. 기존 `joined_at`, 현재 권한과 활성 상태만 기록하고 알 수 없는 과거 사건은 추정하지 않습니다.
- 감사 이력 도입 후 재참여할 때 `project_members.joined_at`은 현재 참여 시작 시각으로 갱신하지만 과거 참여 기간과 권한은 이 테이블에서 복원합니다.

## 6.8. project_owner_histories

Project 소유권 이전을 Project Member 권한 이력과 분리하여 append-only로 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_owner_history_id | BIGINT | PK | Project 소유권 이력 ID |
| project_id | BIGINT | FK → video_projects | 대상 Project |
| from_project_member_id | BIGINT | FK → project_members | 이전 Owner |
| to_project_member_id | BIGINT | FK → project_members | 새 Owner |
| changed_by_member_id | BIGINT | FK → workspace_members | 처리자 |
| changed_at | DATETIME | NOT NULL | 이전 시각 |

소유권 변경과 이력 추가는 같은 트랜잭션에서 처리합니다. 기존 데이터에 대해 과거 이전 사건을 추정하지 않으며, 감사 이력 도입 이후 발생한 이전부터 기록합니다.

## 6.9. project_status_histories

Project 상태 변경을 감사 가능한 업무 이력으로 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_status_history_id | BIGINT | PK | 상태 변경 이력 ID |
| project_id | BIGINT | FK → video_projects | 대상 Project |
| from_status | VARCHAR(20) | NULL | 생성 전에는 NULL, 그 외 변경 전 상태 |
| to_status | VARCHAR(20) | NOT NULL | 변경 후 상태 |
| changed_by_member_id | BIGINT | FK → workspace_members | 변경 사용자 |
| changed_at | DATETIME | NOT NULL | 변경 시각 |

Project 생성 시 최초 상태도 `from_status=NULL`로 기록합니다. 상태는 양방향 변경을 허용하며 CANCELLED에서 재개하는 경우도 같은 이력으로 남깁니다.

---

# 7. Task 도메인

## 7.1. task_types

Workspace별 확장 가능한 작업 종류입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| task_type_id | BIGINT | PK | 작업 종류 ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| name | VARCHAR(100) | NOT NULL | 가편집, 종합 편집, 자막, 썸네일 등 |
| name_key | VARCHAR(100) COLLATE utf8mb4_0900_bin | NOT NULL, VIRTUAL INVISIBLE 생성 컬럼 | 이름의 양끝 공백을 제거하고 영문 `A`–`Z`만 소문자로 바꾼 중복 비교 키 |
| is_active | BOOLEAN | NOT NULL | 신규 작업에서 선택 가능 여부 |
| created_by | BIGINT | NULL | 등록 사용자 |
| created_at | DATETIME | NOT NULL | 등록 시각 |
| updated_by | BIGINT | NULL | 수정 사용자 |
| updated_at | DATETIME | NULL | 수정 시각 |

제약:

- `UNIQUE(workspace_id, name_key)`
- 같은 이름의 비활성 작업 종류가 있으면 새 행을 생성하지 않고 기존 행의 재활성화를 안내합니다.
- 기본 제공 작업 종류도 사용자 정의 작업 종류와 동일하게 이름 수정, 비활성화와 재활성화가 가능합니다.
- `project_tasks`에서 참조하지 않는 작업 종류만 물리 삭제할 수 있습니다.
- 사용된 작업 종류는 삭제하지 않고 비활성화하며 기존 작업 이력을 유지합니다.
- `project_tasks.task_type_id` 외래 키는 작업 종류 참조 중 삭제를 제한합니다.

## 7.2. project_tasks

Project 안에서 실제 수행하는 세부 작업입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_task_id | BIGINT | PK | Task ID |
| project_id | BIGINT | FK → video_projects | Project |
| task_type_id | BIGINT | FK → task_types | 작업 종류 |
| content | VARCHAR(150) | NULL | 사용자 표시용 작업 내용 |
| assignee_project_member_id | BIGINT | FK → project_members | 담당 Project Member |
| start_date | DATE | NULL | 작업 시작일 |
| end_date | DATE | NULL | 작업 종료일 |
| worker_amount | DECIMAL(15,2) | NOT NULL | 작업자 지급 예정 금액 |
| status | VARCHAR(20) | NOT NULL | WAITING / PROGRESS / REVIEW / COMPLETED |
| completed_at | DATETIME | NULL | 완료 시각 |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 잠금 버전 |
| created_by_member_id | BIGINT | FK → workspace_members | 생성 사용자 |
| created_at | DATETIME | NOT NULL | 생성 시각 |
| updated_by_member_id | BIGINT | FK → workspace_members, NULL | 최종 수정 사용자 |
| updated_at | DATETIME | NULL | 최종 수정 시각 |
| deleted_by_member_id | BIGINT | FK → workspace_members, NULL | 논리 삭제 사용자 |
| deleted_at | DATETIME | NULL | 논리 삭제 시각 |

정책:

- 새 담당자는 해당 Project의 ACTIVE EDIT `project_members`만 지정할 수 있습니다.
- 전문 역할은 작업 배정 제약이나 작업 종류 적합성 판정에 사용하지 않습니다.
- 기존 담당자가 VIEW로 변경되거나 참여 종료되어도 담당자 FK와 Task 상태를 유지합니다. 미완료 Task의 담당자 재지정 필요 여부는 Project Member의 현재 권한·활성 상태로 계산합니다.
- Task Type과 Project가 동일 Workspace에 속하는지는 서비스 계층에서 검증합니다.
- `end_date < start_date`는 허용하지 않습니다.
- Project `due_date` 이후의 종료일은 차단하지 않고 경고합니다.
- REVIEW 반려 시 동일 Task를 PROGRESS로 되돌립니다.
- `worker_amount`는 Project 제작비와 정산의 원천 금액입니다.
- `deleted_at IS NOT NULL`인 작업은 일반 목록, 일정과 현재 집계에서 제외하지만 기존 FK와 이력은 유지하고 복원할 수 있습니다. 영구 삭제 기능은 제공하지 않습니다.
- 논리 삭제된 작업도 Task Type 사용 이력으로 간주하여 참조 대상 Task Type의 물리 삭제를 제한합니다.
- 정산으로 인한 작업 잠금과 실제 지급액은 10.2의 정산 항목을 기준으로 판정합니다.
- 수정·상태 변경·삭제·복원 시 값 비교보다 먼저 `version`을 검증하고 실제 변경이 성공할 때마다 증가시킵니다. version이 일치하더라도 정규화 후 변경 필드가 없는 수정 요청은 성공으로 응답하되 version과 수정 시각을 유지하고 이력·알림·집계를 갱신하지 않습니다.

## 7.3. project_task_histories

작업의 업무상 변경을 한 흐름으로 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| project_task_history_id | BIGINT | PK | 작업 이력 ID |
| project_task_id | BIGINT | FK → project_tasks | 대상 작업 |
| event_type | VARCHAR(30) | NOT NULL | CREATED / UPDATED / STATUS_CHANGED / REJECTED / DELETED / RESTORED |
| from_status | VARCHAR(20) | NULL | 변경 전 상태 |
| to_status | VARCHAR(20) | NULL | 변경 후 상태 |
| rejection_reason | VARCHAR(500) | NULL | 반려 사유 |
| changed_fields | JSON | NULL | 일반 수정의 변경 필드와 이전·변경 값 |
| processed_by_member_id | BIGINT | FK → workspace_members | 처리 사용자 |
| processed_at | DATETIME | NOT NULL | 처리 시각 |

정책:

- 작업 생성 시 `CREATED` 이력을 함께 기록합니다.
- 일반 수정은 실제 값이 달라진 필드만 하나의 `UPDATED` 이력으로 기록하고 같은 값의 재저장은 이력을 만들지 않습니다.
- 검수 반려는 `REJECTED`로 기록하고 REVIEW → PROGRESS 상태와 필수 반려 사유를 함께 보존합니다.
- 삭제와 복원을 반복하더라도 각 `DELETED` / `RESTORED` 이력을 유지합니다.
- `changed_fields`의 지급 예정 금액은 API 응답에서 현재 금액 조회 권한이 있는 사용자에게만 제공합니다.
- `changed_fields`의 담당자와 작업 종류는 참조 ID를 저장합니다. API는 조회 시점의 `project_members` / `workspace_members`와 `task_types`를 조회해 현재 표시명으로 변환하며 이름 스냅샷을 JSON에 중복 저장하지 않습니다.

---

# 8. Chat 및 Notification 도메인

## 8.1. chat_messages

Project별 실시간 메시지를 저장합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| chat_message_id | BIGINT | PK | 메시지 ID |
| project_id | BIGINT | FK → video_projects | 채팅방 역할을 하는 Project |
| sender_project_member_id | BIGINT | FK → project_members | 발신 Project Member |
| client_message_id | VARCHAR(36) | NOT NULL | 최초 전송 및 재시도에 사용하는 클라이언트 UUID |
| message | TEXT | NOT NULL | 메시지 본문 |
| sent_at | DATETIME | NOT NULL | 전송 시각 |

별도의 `chat_rooms` 테이블은 두지 않고 **Project 1개 = Chat Room 1개**로 간주합니다.

`UNIQUE (sender_project_member_id, client_message_id)`로 재시도에 의한 중복 저장을 막습니다.

메시지 ID를 할당하기 전에 Project 행을 잠그고 커밋까지 유지합니다. 같은 Project의 메시지 ID 오름차순은 커밋 순서와 일치하며, 저장 직전 같은 방의 마지막 커밋 메시지 ID를 실시간 이벤트의 선행 ID로 사용합니다. 잠금 순서는 REST API 10장을 따릅니다.

## 8.2. chat_room_reads

Project Member별 마지막 읽음 위치를 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| chat_room_read_id | BIGINT | PK | 읽음 상태 ID |
| project_member_id | BIGINT | FK → project_members, UNIQUE | Project 참여자 |
| last_read_message_id | BIGINT | FK → chat_messages, NULL | 마지막으로 확인한 메시지 |
| last_read_at | DATETIME | NULL | 마지막 확인 시각 |

`project_member_id` 자체가 Project와 User 관계를 표현하므로 별도 `project_id`를 중복 저장하지 않습니다.

최초 참여 등록과 읽음 위치 초기화는 같은 트랜잭션에서 처리합니다. Project 행 잠금을 획득한 뒤 해당 방의 마지막 커밋 메시지 ID를 사용하며, 기존 메시지가 없으면 NULL로 시작합니다. 재참여 시에는 같은 Project Member의 읽음 행을 유지합니다.

## 8.3. notifications

사용자별 알림과 읽음 상태를 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| notification_id | BIGINT | PK | 알림 ID |
| user_id | BIGINT | FK → users | 수신 사용자 |
| workspace_id | BIGINT | FK → workspaces, NULL | 관련 Workspace |
| notification_type | VARCHAR(40) | NOT NULL | TASK_UPDATE / NEW_CHAT / WORKSPACE_INVITATION / SETTLEMENT_UPDATE 등 |
| actor_user_id | BIGINT | FK → users, NULL | 알림을 발생시킨 사용자 |
| project_id | BIGINT | FK → video_projects, NULL | 관련 Project |
| project_task_id | BIGINT | FK → project_tasks, NULL | 관련 Task, 작업 알림 직접 이동 대상 |
| settlement_id | BIGINT | FK → settlements, NULL | 관련 Settlement |
| workspace_invitation_id | BIGINT | FK → workspace_invitations, NULL | 관련 초대 |
| message_summary | VARCHAR(500) | NOT NULL | 화면 표시 요약 |
| created_at | DATETIME | NOT NULL | 알림 발생 시각 |
| read_at | DATETIME | NULL | 읽음 시각 |

`read_at IS NULL`이면 읽지 않은 알림으로 판단합니다. 하나의 사건에 수신자가 여러 명이면 `user_id`별 Notification 행을 생성하여 읽음 상태를 독립적으로 관리하고, 요청자와 수신자가 같은 자기 알림은 행을 생성하지 않습니다. 알림 조회와 읽음 처리는 인증 사용자의 `user_id` 범위에서만 수행합니다.

알림 커서는 `created_at`과 `notification_id` 내림차순에 맞춰 두 값을 이어서 조회합니다. API 커서 시각은 UTC로 변환하여 저장 시각과 비교합니다. 미확인 수는 현재 사용자의 조회 범위 전체에서 계산합니다.

---

# 9. 비용 및 수익 도메인

## 9.1. 공통 귀속 규칙

Expense와 Revenue는 항상 `workspace_id`를 보유하고, 실제 직접 귀속 대상은 다음 중 하나만 선택합니다.

- WORKSPACE
- CHANNEL
- PROJECT_GROUP
- PROJECT

공통 구조:

```text
scope_type = WORKSPACE
→ channel_id / project_group_id / project_id 모두 NULL

scope_type = CHANNEL
→ channel_id만 값 존재

scope_type = PROJECT_GROUP
→ project_group_id만 값 존재

scope_type = PROJECT
→ project_id만 값 존재
```

`expenses`와 `revenues` 각각의 `CHECK` 제약은 위 네 가지 조합만 허용합니다. `workspace_id`와 선택한 대상의 ID는 FK로 검증합니다. 대상 ID의 FK는 MySQL 기본 참조 동작을 사용하여 `ON DELETE`·`ON UPDATE` 절을 생략합니다. 서비스는 같은 트랜잭션에서 대상이 `workspace_id`와 같은 Workspace에 속하는지 다시 확인합니다.

## 9.2. expenses

작업자 지급액 외에 실제 콘텐츠 제작에 발생한 비용을 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| expense_id | BIGINT | PK | Expense ID |
| workspace_id | BIGINT | NOT NULL, FK → workspaces | 소속 Workspace |
| scope_type | VARCHAR(20) | NOT NULL | WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT |
| channel_id | BIGINT | FK → channels, NULL | Channel 직접 귀속 시 사용 |
| project_group_id | BIGINT | FK → project_groups, NULL | ProjectGroup 직접 귀속 시 사용 |
| project_id | BIGINT | FK → video_projects, NULL | Project 직접 귀속 시 사용 |
| expense_type | VARCHAR(50) | NOT NULL | 장소, 장비, 출연료, 라이선스, 외주, 광고비, 기타 등 |
| amount | DECIMAL(15,2) | NOT NULL | 실제 비용 |
| occurred_on | DATE | NOT NULL | 비용 발생일 |
| memo | VARCHAR(500) | NULL | 메모 |
| recorded_by_member_id | BIGINT | FK → workspace_members | 최초 입력자 |
| recorded_at | DATETIME | NOT NULL | 최초 입력 시각 |
| updated_by_member_id | BIGINT | FK → workspace_members, NULL | 마지막 수정자 |
| updated_at | DATETIME | NULL | 마지막 수정 시각 |
| status | VARCHAR(20) | NOT NULL | ACTIVE / VOIDED |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 잠금 버전 |
| voided_by_member_id | BIGINT | FK → workspace_members, NULL | 무효 처리 사용자 |
| voided_at | DATETIME | NULL | 무효 처리 시각 |

`expense_type`은 DB ENUM으로 고정하지 않고 확장 가능한 문자열 코드로 관리합니다.

잘못 등록된 비용은 물리 삭제하지 않고 `VOIDED`로 무효 처리합니다. Project / ProjectGroup 비용 집계에는 `ACTIVE` Expense만 포함합니다.

Task의 `worker_amount`는 이미 Project 비용에 포함되므로 동일 금액을 Expense로 다시 입력하지 않습니다.

## 9.3. revenues

실제로 발생했거나 확정된 수익을 관리합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| revenue_id | BIGINT | PK | Revenue ID |
| workspace_id | BIGINT | NOT NULL, FK → workspaces | 소속 Workspace |
| scope_type | VARCHAR(20) | NOT NULL | WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT |
| channel_id | BIGINT | FK → channels, NULL | Channel 직접 귀속 시 사용 |
| project_group_id | BIGINT | FK → project_groups, NULL | ProjectGroup 직접 귀속 시 사용 |
| project_id | BIGINT | FK → video_projects, NULL | Project 직접 귀속 시 사용 |
| revenue_type | VARCHAR(50) | NOT NULL | YOUTUBE_PLATFORM / SPONSORSHIP / AFFILIATE / MERCHANDISE / MEMBERSHIP / OTHER |
| amount | DECIMAL(15,2) | NOT NULL | 실제 수익 |
| occurred_on | DATE | NOT NULL | 수익 발생일 또는 정산 기준일 |
| memo | VARCHAR(500) | NULL | 메모 |
| recorded_by_member_id | BIGINT | FK → workspace_members | 최초 입력자 |
| recorded_at | DATETIME | NOT NULL | 최초 입력 시각 |
| updated_by_member_id | BIGINT | FK → workspace_members, NULL | 마지막 수정자 |
| updated_at | DATETIME | NULL | 마지막 수정 시각 |
| status | VARCHAR(20) | NOT NULL | ACTIVE / VOIDED |
| version | BIGINT | NOT NULL, DEFAULT 0 | 낙관적 잠금 버전 |
| voided_by_member_id | BIGINT | FK → workspace_members, NULL | 무효 처리 사용자 |
| voided_at | DATETIME | NULL | 무효 처리 시각 |

잘못 등록되었거나 취소된 실제 수익은 물리 삭제하지 않고 `VOIDED`로 무효 처리합니다. Project / ProjectGroup 실제 수익 집계에는 `ACTIVE` Revenue만 포함합니다.

`revenues`에는 사용자가 확인한 실제 금액을 기록합니다. 실제로 받은 플랫폼 수익은 `YOUTUBE_PLATFORM`으로 등록할 수 있습니다.

---

# 10. Settlement 도메인

## 10.1. settlements

작업자별 정산 Header입니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| settlement_id | BIGINT | PK | Settlement ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| worker_member_id | BIGINT | FK → workspace_members | 정산 대상 작업자 |
| period_start | DATE | NOT NULL | 정산 시작일 |
| period_end | DATE | NOT NULL | 정산 종료일 |
| status | VARCHAR(20) | NOT NULL | DRAFT / CONFIRMED / PAID |
| total_amount | DECIMAL(15,2) | NOT NULL | 정산 총액 |
| version | INT | NOT NULL, DEFAULT 1 | 정산 헤더 버전 |
| created_by_member_id | BIGINT | FK → workspace_members | DRAFT 생성 사용자 |
| created_at | DATETIME | NOT NULL | 정산 생성 시각 |
| confirmed_by_member_id | BIGINT | FK → workspace_members, NULL | 확정 사용자 |
| confirmed_at | DATETIME | NULL | 확정 시각 |
| paid_by_member_id | BIGINT | FK → workspace_members, NULL | 지급 완료 처리 사용자 |
| paid_at | DATETIME | NULL | 지급 완료 시각 |

정책:

- 생성과 재계산은 REST API 13.2·13.4의 후보 조건을 사용합니다. 재계산과 상태 전환이 성공할 때마다 버전을 증가시킵니다.
- 생성·재계산·확정·초안 삭제는 헤더와 항목을 한 트랜잭션에서 변경합니다. 작업 점유 충돌 시 REST API 13장의 롤백 규칙을 따릅니다.
- 정산 생성·재계산·확정·초안 삭제와 후보를 바꾸는 모든 쓰기는 해당 제작팀·작업자의 `workspace_members` 행을 `SELECT … FOR UPDATE`로 잠급니다. 후보가 비어 있어도 같은 행을 잠급니다. 작업 완료·취소·삭제·복원, 담당자·지급액·완료 일시 변경, 다른 정산의 점유·해제가 이 규칙을 따릅니다.
- 초안을 생성하거나 재계산할 때 잠금 후 최신 후보의 지급액을 `BigDecimal`로 정확히 합산합니다. `total_amount`에 저장할 수 있는 최댓값 `9999999999999.99`를 넘으면 헤더·항목을 변경하기 전에 트랜잭션을 중단합니다. 생성 시 업무 행과 작업 점유를 남기지 않으며 재계산 시 기존 초안·항목·합계·작업 점유·버전을 보존합니다.
- 담당자 변경은 이전·새 작업자의 멤버 행을 ID 오름차순으로 잠급니다. Workspace Member → Project → Project Member 순서를 지키고, 필요한 멤버 행을 잠근 뒤 최신 후보와 현재 담당자를 다시 확인합니다. 잠금을 준비한 사이에 필요한 멤버가 바뀌었으면 변경을 롤백하고 최신 상태를 조회합니다. 확정 트랜잭션은 커밋까지 잠금을 유지하면서 스냅샷 저장과 상태 전환을 마칩니다.

## 10.2. settlement_items

정산에 포함된 개별 Task와 확정 금액을 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| settlement_item_id | BIGINT | PK | Settlement Item ID |
| settlement_id | BIGINT | FK → settlements | Settlement Header |
| project_task_id | BIGINT | FK → project_tasks, UNIQUE | 정산 대상 Task |
| amount_snapshot | DECIMAL(15,2) | NOT NULL | 확정 시점 지급 금액 스냅샷 |
| project_title_snapshot | VARCHAR(150) | NULL | 확정 시점 프로젝트 제목 |
| task_type_name_snapshot | VARCHAR(100) | NULL | 확정 시점 작업 종류명 |
| completed_at_snapshot | DATETIME | NOT NULL | 초안 계산 또는 확정 시점 작업 완료 일시 |

정책:

- DRAFT 재계산은 항목과 합계를 갱신합니다. 초안 삭제 시 항목도 삭제하여 작업의 유일 제약 점유를 해제합니다.
- `UNIQUE(project_task_id)`는 DRAFT를 포함한 모든 정산에 적용합니다. 경쟁 생성·재계산에서도 작업을 중복 저장할 수 없습니다.
- CONFIRMED 전환과 함께 프로젝트 제목, 작업 종류명, 완료 일시와 지급액을 확정합니다. CONFIRMED·PAID 항목은 변경하지 않으며 연결된 Task를 조회 전용으로 처리합니다.
- 프로젝트 논리 삭제 후에도 Task 참조와 확정 스냅샷을 유지합니다. 삭제 여부는 원본 Project에서 판정합니다.
- Settlement 지급은 Project Expense를 새로 생성하지 않습니다. Task 지급액은 이미 제작비에 포함되므로 이중 집계를 방지합니다.

---

# 11. YouTube 성과 도메인

## 11.1. youtube_publications

최초 `콘텐츠 추가` 요청에 YouTube 동영상 정보가 포함되면 `video_contents`, 대표 `project_video_contents`, `youtube_publications`와 최초 상태 이력을 하나의 트랜잭션으로 생성합니다. 동영상 정보 검증이나 저장이 실패하면 VideoContent만 남기는 부분 커밋을 허용하지 않습니다. 테이블 관계는 분리하여 이후 재업로드와 다중 Channel 게시 이력을 같은 구조로 누적합니다.

VideoContent가 YouTube에 실제로 게시된 개별 이력을 관리합니다. 같은 결과물을 수정하여 재업로드하거나 기존 게시물을 일부 공개로 돌린 경우에도 기존 행을 덮어쓰지 않습니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| publication_id | BIGINT | PK | YouTube 게시물 ID |
| workspace_id | BIGINT | FK → workspaces | 소속 Workspace |
| video_content_id | BIGINT | NOT NULL, FK → video_contents | 게시된 영상 결과물 |
| channel_id | BIGINT | NOT NULL, FK → channels | 실제 게시 Channel |
| youtube_video_id | VARCHAR(11) CHARACTER SET ascii COLLATE ascii_bin | NOT NULL | 대소문자를 보존하는 YouTube Video ID |
| lifecycle_status | VARCHAR(20) | NOT NULL | CURRENT / SUPERSEDED / REMOVED |
| current_channel_id | BIGINT | STORED 생성 컬럼, NULL 허용 | `CASE WHEN lifecycle_status = 'CURRENT' THEN channel_id ELSE NULL END` |
| removal_reason | VARCHAR(20) | NULL | REMOVED 사유: UNAVAILABLE / INCORRECT |
| superseded_by_publication_id | BIGINT | FK → youtube_publications, NULL | 이 게시물을 대체한 새 게시물 |
| published_at | DATETIME | NULL | 실제 게시 일시 |
| version | BIGINT | NOT NULL | 낙관적 잠금 버전 |
| created_at | DATETIME | NOT NULL | 등록 시각 |

정책:

- `UNIQUE(workspace_id, youtube_video_id)`로 같은 Workspace의 중복 등록을 차단합니다. 조회와 중복 검사는 `ascii_bin` 비교를 사용하며 대소문자 변환을 하지 않습니다.
- 처음 등록할 때 대표 Project의 담당 Channel을 기본값으로 제안하지만 실제 `channel_id`는 사용자가 선택한 게시 Channel을 저장합니다.
- 같은 VideoContent는 0개 이상의 YouTubePublication을 가질 수 있으며 재업로드는 기존 행 수정이 아닌 새 행 추가로 처리합니다.
- `UNIQUE(video_content_id, current_channel_id)`로 같은 영상 결과물·채널의 CURRENT를 한 건으로 제한합니다. 등록·대체·종료·복원과 CURRENT의 채널 이동은 상위 `video_contents` 행을 먼저 잠근 뒤 관련 게시물 행을 ID 오름차순으로 잠그고 최신 상태와 버전을 검증합니다. 대체할 때는 기존 CURRENT를 먼저 SUPERSEDED로 저장하고 같은 트랜잭션에서 새 CURRENT를 반영합니다.
- `superseded_by_publication_id`는 같은 Workspace, VideoContent와 Channel의 다른 게시물만 참조할 수 있고 자기 자신과 순환 관계를 허용하지 않습니다.
- SUPERSEDED에는 유효한 대체 게시물 관계가 필요합니다. CURRENT·REMOVED의 `superseded_by_publication_id`는 NULL입니다. 같은 Channel에 새 게시물을 추가해도 사용자가 대체를 명시하지 않으면 기존 CURRENT 상태를 자동 변경하지 않습니다.
- REMOVED는 `removal_reason`이 필수입니다. CURRENT·SUPERSEDED의 `removal_reason`은 NULL입니다.
- SUPERSEDED와 REMOVED는 명시적 복원으로 CURRENT가 될 수 있습니다. 다른 CURRENT가 있으면 교체 확인 후 상태, 대체 관계와 이력을 한 트랜잭션에서 갱신합니다.
- 일반 정보 수정은 CURRENT 게시물의 `channel_id`와 모든 상태의 `published_at`만 허용하고 `youtube_video_id`는 변경하지 않습니다. 대상 Channel에 다른 CURRENT가 있으면 명시적 대체 확인과 관련 행 잠금 후 한 트랜잭션으로 처리합니다.
- CURRENT의 실제 채널 변경 시 잠금 안에서 같은 채널의 SUPERSEDED 행 중 `superseded_by_publication_id`가 대상 게시물을 가리키는지 확인합니다. 참조가 있으면 `409 PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS`를 반환하고 채널·일시·상태·이력·버전을 유지합니다. 같은 채널로의 요청과 게시 일시만의 수정은 기존 일반 정보 수정 규칙을 따릅니다.
- 일반 정보·생명주기 변경은 최신 `version`을 검증하고 실제 변경된 행의 버전을 증가시킵니다. 영향받는 행에 버전이나 상태 충돌이 하나라도 있으면 전체를 롤백합니다.
- 외부 API 오류나 영상 없음 응답만으로 게시물의 내부 상태를 바꾸지 않습니다. 마지막 성공값의 수명은 [지표 보관 기간](#youtube-api-지표-보관-기간)을 따릅니다.

## 11.2. youtube_publication_status_histories

게시물 생명주기, 종료 사유와 대체 관계가 변경된 업무 사건을 보존합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| publication_status_history_id | BIGINT | PK | 게시물 상태 변경 이력 ID |
| publication_id | BIGINT | FK → youtube_publications | 대상 게시물 |
| from_status | VARCHAR(20) | NULL | 이전 상태, 최초 생성이면 NULL |
| to_status | VARCHAR(20) | NOT NULL | 변경 상태 |
| from_removal_reason | VARCHAR(20) | NULL | 변경 전 REMOVED 사유 |
| to_removal_reason | VARCHAR(20) | NULL | 변경 후 REMOVED 사유 |
| related_publication_id | BIGINT | FK → youtube_publications, NULL | 대체 또는 복원에 관련된 게시물 |
| change_reason | VARCHAR(255) | NULL | 사용자 입력 또는 시스템 기록 사유 |
| changed_by_member_id | BIGINT | FK → workspace_members | 변경 사용자 |
| changed_at | DATETIME | NOT NULL | 변경 시각 |

현재 `superseded_by_publication_id`는 활성 대체 관계만 나타내며 과거 A → B → A 같은 전환은 이력 테이블로 재구성합니다. 이력은 조회수 스냅샷이 아니라 상태 변경 사건만 기록합니다.

## 11.3. video_performances

YouTubePublication별 마지막 성공 공개 지표와 마지막 동기화 시도 결과를 저장합니다.

| 컬럼 | 타입 | 제약 | 설명 |
| --- | --- | --- | --- |
| video_performance_id | BIGINT | PK | 성과 ID |
| publication_id | BIGINT | NOT NULL, FK → youtube_publications, UNIQUE | 연결 YouTube 게시물 |
| view_count | BIGINT | NULL | 마지막 성공 조회수, 누락 시 NULL |
| like_count | BIGINT | NULL | 마지막 성공 좋아요 수, 누락 시 NULL |
| comment_count | BIGINT | NULL | 마지막 성공 댓글 수, 누락 시 NULL |
| sync_status | VARCHAR(20) | NOT NULL | SUCCESS / ERROR |
| last_attempted_at | DATETIME | NULL | 마지막 동기화 작업의 첫 외부 호출 시작 시각 |
| last_success_at | DATETIME | NULL | 마지막 성공 시각 |
| last_error_message | VARCHAR(500) | NULL | 마지막 오류 요약 |

- 외부 조회가 성공하면 제공된 값을 저장하고 누락된 지표는 NULL로 저장합니다. 외부에서 명시적으로 제공한 0은 그대로 저장합니다. `sync_status`를 SUCCESS로 갱신하고 `last_attempted_at`과 `last_success_at`을 기록하며 오류 요약을 비웁니다.
- 외부 조회가 최종 실패하면 `sync_status`, `last_attempted_at`과 오류 요약만 갱신합니다. 보관 기간 내의 이전 성공 지표와 `last_success_at`을 유지합니다. 첫 시도가 실패했다면 지표와 `last_success_at`은 NULL입니다.
- 같은 게시물의 성공 또는 실패 결과는 한 번 저장합니다. 저장 직전 게시물 행을 잠그고 [성과 동기화 계약](REST%20API%20명세.md#116-youtube-성과-동기화)에 따라 버전과 상태를 재검증합니다. 외부 호출은 저장 트랜잭션 밖에서 실행합니다.

### YouTube API 지표 보관 기간

조회수·좋아요·댓글은 마지막 성공 조회부터 최대 30일 동안 보관합니다. 기간이 지난 지표는 조회 응답에서 NULL로 처리합니다. 앱 시작 시와 매일 만료 정리를 실행하며 29일이 지난 행은 `last_success_at` 기준으로 조건을 재검증해 세 지표와 `last_success_at`을 NULL로 바꿉니다. `last_attempted_at`, 게시물과 상태 이력은 보존합니다. 앱에서 발급한 작업 상태와 사용자 입력 데이터의 수명은 각 도메인 규칙을 따릅니다. [YouTube API 데이터 보관 정책](https://developers.google.com/youtube/terms/developer-policies#e-handling-youtube-data-and-content)

---

# 12. 주요 무결성 및 인덱스 정책

## 12.1. Workspace 경계 검증

다음 관계는 FK만으로는 "같은 Workspace인가"를 완전히 표현하기 어렵기 때문에 서비스 계층에서 반드시 재검증합니다.

- Project의 `channel_id`
- Project의 `project_group_id`
- Project의 `owner_member_id`
- VideoContent의 `primary_project_id`
- ProjectVideoContent의 `project_id`와 `video_content_id`
- VideoContentPrimaryProjectHistory의 이전·새 Project와 ProjectGroup 스냅샷
- YouTubePublication의 `video_content_id`, `channel_id`와 `superseded_by_publication_id`
- YouTubePublicationStatusHistory의 게시물, 대체 게시물과 변경자
- Project Member의 `workspace_member_id`
- Task의 `task_type_id`
- Expense / Revenue의 Channel / ProjectGroup / Project 대상
- Settlement의 `worker_member_id`

모든 쓰기 API는 현재 인증 사용자의 Workspace 권한과 대상 데이터의 Workspace ID를 함께 검증합니다.

## 12.2. 주요 UNIQUE 제약

- `users.email`
- `user_roles(user_id, role_name)`
- `workspace_members(workspace_id, user_id)`
- `channels(workspace_id, youtube_channel_id)`
- `task_types(workspace_id, name_key)`
- `project_video_contents(project_id, video_content_id)`
- `youtube_publications(workspace_id, youtube_video_id)`
- `youtube_publications(video_content_id, current_channel_id)`
- `project_members(project_id, workspace_member_id)`
- `chat_room_reads.project_member_id`
- `settlement_items.project_task_id`
- `video_performances.publication_id`

## 12.3. 권장 조회 인덱스

프로젝트·작업 목록, 정산 후보, 재무 집계의 대표 쿼리를 대표 데이터에서 `EXPLAIN`으로 확인하고 결과를 백엔드 도메인 구현 검증에 남깁니다. 다음 인덱스를 우선 검토합니다.

- `workspace_members(workspace_id, status)`
- `video_projects(workspace_id, status, archived_at)`
- `video_projects(channel_id, status)`
- `video_projects(project_group_id, status)`
- `video_contents(workspace_id, primary_project_id)`
- `project_video_contents(video_content_id, project_id)`
- `video_content_primary_project_histories(video_content_id, changed_at)`
- `youtube_publications(video_content_id, channel_id, lifecycle_status)`
- `youtube_publications(channel_id, published_at)`
- `youtube_publications(superseded_by_publication_id, channel_id, lifecycle_status)`
- `youtube_publication_status_histories(publication_id, changed_at)`
- `video_performances(last_success_at)`
- `project_tasks(project_id, status)`
- `project_tasks(project_id, deleted_at, status)`
- `project_tasks(assignee_project_member_id, end_date, status)`
- `project_task_histories(project_task_id, processed_at)`
- `chat_messages(project_id, chat_message_id)`
- `notifications(user_id, read_at, created_at)`
- `notifications(user_id, created_at, notification_id)`
- `notifications(project_task_id, created_at)`
- `expenses(workspace_id, occurred_on, scope_type)`
- `revenues(workspace_id, occurred_on, scope_type)`
- `settlements(workspace_id, worker_member_id, period_start, period_end)`

## 12.4. FK 삭제 및 데이터 보존 정책

핵심 업무 이력을 보존하기 위해 FK의 기본 삭제 정책은 `RESTRICT` 또는 `NO ACTION`을 사용하고, 업무 데이터에 `ON DELETE CASCADE`를 광범위하게 적용하지 않습니다.

대표 원칙:

- Project나 채널 귀속 업무 데이터가 연결된 Channel은 물리 삭제하지 않고 비활성화합니다. 연결 이력이 없는 Channel은 관리 화면에서 삭제할 수 있습니다.
- Project가 연결된 ProjectGroup은 상태를 COMPLETED / CANCELLED로 변경하고 즉시 물리 삭제하지 않습니다.
- Settlement Item이 연결된 Task는 물리 삭제하지 않습니다.
- Project는 Task, Chat, Expense, Revenue 이력을 보존하기 위해 논리 삭제합니다.
- 삭제 Project가 VideoContent의 마지막 활성 연결이면 역사적 대표 Project 참조와 연결을 유지하며, 대표 변경 및 게시물 생명주기 이력은 물리 삭제하지 않습니다.
- Expense / Revenue의 잘못된 입력은 삭제 대신 VOIDED 처리합니다.
- Workspace 삭제 시 하위 데이터를 연쇄 삭제하지 않고 Workspace 자체를 논리 삭제합니다.
- 단순 읽음 상태나 재생성 가능한 보조 데이터처럼 명확히 안전한 경우에만 개별적으로 CASCADE 적용을 검토합니다.

물리 삭제가 필요한 운영 정책은 데이터 보존 기간과 복구 정책이 확정된 이후 별도로 정의합니다.

---

# 13. 전체 개념 ERD

아래 ERD는 컬럼을 생략하고 핵심 관계만 보여줍니다.

```mermaid
erDiagram
    SIGNUP_TOKENS {
        bigint signup_token_id PK
    }
    USERS ||--o{ AUTH_SESSIONS : authenticates
    USERS ||--o| GOOGLE_IDENTITIES : links_google
    AUTH_SESSIONS ||--o{ AUTH_ACCESS_TOKENS : issues
    USERS ||--o{ USER_POLICY_CONSENTS : consents
    USERS ||--o{ USER_ROLES : has
    USERS ||--o{ WORKSPACE_MEMBERS : joins
    WORKSPACES ||--o{ WORKSPACE_MEMBERS : contains
    WORKSPACES ||--o{ WORKSPACE_INVITATIONS : issues
    USERS o|--o{ WORKSPACE_INVITATIONS : receives

    WORKSPACES ||--o{ CHANNELS : owns
    WORKSPACES ||--o{ TASK_TYPES : defines
    WORKSPACES ||--o{ PROJECT_GROUPS : owns
    WORKSPACES ||--o{ VIDEO_PROJECTS : owns
    WORKSPACES ||--o{ VIDEO_CONTENTS : owns

    CHANNELS ||--o{ VIDEO_PROJECTS : contains
    PROJECT_GROUPS o|--o{ VIDEO_PROJECTS : groups
    WORKSPACE_MEMBERS ||--o{ VIDEO_PROJECTS : owns

    VIDEO_PROJECTS ||--o{ PROJECT_MEMBERS : has
    PROJECT_MEMBERS ||--o{ PROJECT_MEMBER_HISTORIES : records_member_changes
    VIDEO_PROJECTS ||--o{ PROJECT_OWNER_HISTORIES : records_owner_changes
    PROJECT_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : previous_owner
    PROJECT_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : next_owner
    VIDEO_PROJECTS ||--o{ PROJECT_VIDEO_CONTENTS : contributes
    VIDEO_CONTENTS ||--|{ PROJECT_VIDEO_CONTENTS : built_from
    VIDEO_PROJECTS ||--o{ VIDEO_CONTENTS : primarily_attributes
    VIDEO_CONTENTS ||--o{ VIDEO_CONTENT_PRIMARY_PROJECT_HISTORIES : records_primary_changes
    VIDEO_PROJECTS ||--o{ PROJECT_STATUS_HISTORIES : changes
    WORKSPACE_MEMBERS ||--o{ PROJECT_MEMBERS : participates
    WORKSPACE_MEMBERS o|--o{ PROJECT_MEMBER_HISTORIES : changes_members
    WORKSPACE_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : changes_owner
    WORKSPACE_MEMBERS ||--o{ PROJECT_STATUS_HISTORIES : records
    VIDEO_PROJECTS ||--o{ PROJECT_TASKS : contains
    PROJECT_MEMBERS ||--o{ PROJECT_TASKS : assigned
    TASK_TYPES ||--o{ PROJECT_TASKS : classifies
    PROJECT_TASKS ||--o{ PROJECT_TASK_HISTORIES : records_changes
    WORKSPACE_MEMBERS ||--o{ PROJECT_TASK_HISTORIES : processes
    PROJECT_TASKS o|--o{ NOTIFICATIONS : links_task

    VIDEO_PROJECTS ||--o{ CHAT_MESSAGES : has
    PROJECT_MEMBERS ||--o{ CHAT_MESSAGES : sends
    PROJECT_MEMBERS ||--o| CHAT_ROOM_READS : tracks

    USERS ||--o{ NOTIFICATIONS : receives

    WORKSPACES ||--o{ WORKSPACE_MEMBERS : contains
    WORKSPACES ||--o{ EXPENSES : records
    WORKSPACES ||--o{ REVENUES : records
    CHANNELS o|--o{ EXPENSES : target
    PROJECT_GROUPS o|--o{ EXPENSES : target
    VIDEO_PROJECTS o|--o{ EXPENSES : target
    CHANNELS o|--o{ REVENUES : target
    PROJECT_GROUPS o|--o{ REVENUES : target
    VIDEO_PROJECTS o|--o{ REVENUES : target

    WORKSPACES ||--o{ SETTLEMENTS : owns
    WORKSPACE_MEMBERS ||--o{ SETTLEMENTS : receives
    SETTLEMENTS ||--o{ SETTLEMENT_ITEMS : contains
    PROJECT_TASKS ||--o| SETTLEMENT_ITEMS : settled_as

    VIDEO_CONTENTS ||--o{ YOUTUBE_PUBLICATIONS : published_as
    CHANNELS ||--o{ YOUTUBE_PUBLICATIONS : publishes
    YOUTUBE_PUBLICATIONS ||--o{ YOUTUBE_PUBLICATION_STATUS_HISTORIES : records_status_changes
    YOUTUBE_PUBLICATIONS ||--o| VIDEO_PERFORMANCES : measures
```

---

# 14. 도메인별 상세 ERD

## 14.1. 사용자 / Workspace

```mermaid
erDiagram
    SIGNUP_TOKENS {
        bigint signup_token_id PK
        varchar email
        binary token_hash UK
        datetime expires_at
    }

    AUTH_SESSIONS {
        bigint auth_session_id PK
        bigint user_id FK
        binary session_token_hash UK
        binary session_context UK
        varchar auth_method
        datetime last_activity_at
        datetime revoked_at
    }

    AUTH_ACCESS_TOKENS {
        bigint auth_access_token_id PK
        bigint auth_session_id FK
        binary token_hash UK
        datetime expires_at
    }

    USER_POLICY_CONSENTS {
        bigint user_id PK, FK
        varchar policy_version PK
        datetime accepted_at
    }

    USERS {
        bigint user_id PK
        varchar email UK
        varchar password_hash
        varchar name
        datetime profile_setup_completed_at
    }

    GOOGLE_IDENTITIES {
        bigint google_identity_id PK
        bigint user_id FK
        varchar issuer
        varchar subject
    }

    USER_ROLES {
        bigint user_role_id PK
        bigint user_id FK
        varchar role_name
        boolean is_active
    }

    WORKSPACES {
        bigint workspace_id PK
        varchar name
        varchar description
        boolean is_deleted
    }

    WORKSPACE_MEMBERS {
        bigint workspace_member_id PK
        bigint workspace_id FK
        bigint user_id FK
        varchar workspace_role
        varchar status
        datetime joined_at
        datetime left_at
    }

    WORKSPACE_INVITATIONS {
        bigint workspace_invitation_id PK
        bigint workspace_id FK
        bigint invited_user_id FK
        bigint invited_by_member_id FK
        varchar email
        varchar status
        datetime sent_at
        datetime responded_at
    }

    USERS ||--o{ AUTH_SESSIONS : authenticates
    USERS ||--o| GOOGLE_IDENTITIES : links_google
    AUTH_SESSIONS ||--o{ AUTH_ACCESS_TOKENS : issues
    USERS ||--o{ USER_POLICY_CONSENTS : consents
    USERS ||--o{ USER_ROLES : has
    USERS ||--o{ WORKSPACE_MEMBERS : joins
    WORKSPACES ||--o{ WORKSPACE_MEMBERS : contains
    WORKSPACES ||--o{ WORKSPACE_INVITATIONS : issues
    WORKSPACE_MEMBERS ||--o{ WORKSPACE_INVITATIONS : invites
```

## 14.2. Channel / ProjectGroup / Project / Task

```mermaid
erDiagram
    WORKSPACES {
        bigint workspace_id PK
    }

    WORKSPACE_MEMBERS {
        bigint workspace_member_id PK
        bigint workspace_id FK
        bigint user_id FK
        varchar workspace_role
        varchar status
    }

    CHANNELS {
        bigint channel_id PK
        bigint workspace_id FK
        varchar name
        varchar youtube_channel_id
        varchar integration_status
    }

    PROJECT_GROUPS {
        bigint project_group_id PK
        bigint workspace_id FK
        varchar name
        varchar status
        date start_date
        date end_date
        bigint created_by_member_id FK
        datetime created_at
    }

    VIDEO_PROJECTS {
        bigint project_id PK
        bigint workspace_id FK
        bigint channel_id FK
        bigint project_group_id FK
        bigint owner_member_id FK
        bigint created_by_member_id FK
        varchar title
        varchar default_video_type
        varchar status
        bigint version
        date due_date
        date planned_upload_date
        datetime created_at
        datetime updated_at
        bigint archived_by_member_id FK
        datetime archived_at
        bigint deleted_by_member_id FK
        datetime deleted_at
    }

    VIDEO_CONTENTS {
        bigint video_content_id PK
        bigint workspace_id FK
        bigint primary_project_id FK
        varchar title
        varchar video_type
        bigint version
        datetime created_at
        datetime deleted_at
    }

    PROJECT_VIDEO_CONTENTS {
        bigint project_id PK,FK
        bigint video_content_id PK,FK
        datetime linked_at
    }

    VIDEO_CONTENT_PRIMARY_PROJECT_HISTORIES {
        bigint primary_project_history_id PK
        bigint video_content_id FK
        bigint from_project_id FK
        bigint to_project_id FK
        bigint from_project_group_id
        bigint to_project_group_id
        varchar change_reason_type
        varchar change_reason
        bigint changed_by_member_id FK
        datetime changed_at
    }

    PROJECT_STATUS_HISTORIES {
        bigint project_status_history_id PK
        bigint project_id FK
        varchar from_status
        varchar to_status
        bigint changed_by_member_id FK
        datetime changed_at
    }

    PROJECT_MEMBERS {
        bigint project_member_id PK
        bigint project_id FK
        bigint workspace_member_id FK
        varchar permission_level
        boolean is_active
    }

    PROJECT_MEMBER_HISTORIES {
        bigint project_member_history_id PK
        bigint project_member_id FK
        varchar event_type
        varchar from_permission_level
        varchar to_permission_level
        boolean from_is_active
        boolean to_is_active
        varchar change_source
        bigint changed_by_member_id FK
        datetime changed_at
    }

    PROJECT_OWNER_HISTORIES {
        bigint project_owner_history_id PK
        bigint project_id FK
        bigint from_project_member_id FK
        bigint to_project_member_id FK
        bigint changed_by_member_id FK
        datetime changed_at
    }

    TASK_TYPES {
        bigint task_type_id PK
        bigint workspace_id FK
        varchar name
        boolean is_active
    }

    PROJECT_TASKS {
        bigint project_task_id PK
        bigint project_id FK
        bigint task_type_id FK
        bigint assignee_project_member_id FK
        varchar content
        date start_date
        date end_date
        decimal worker_amount
        varchar status
        datetime completed_at
        bigint version
        bigint deleted_by_member_id FK
        datetime deleted_at
    }

    PROJECT_TASK_HISTORIES {
        bigint project_task_history_id PK
        bigint project_task_id FK
        varchar event_type
        varchar from_status
        varchar to_status
        varchar rejection_reason
        json changed_fields
        bigint processed_by_member_id FK
        datetime processed_at
    }

    WORKSPACES ||--o{ WORKSPACE_MEMBERS : contains
    WORKSPACES ||--o{ CHANNELS : owns
    WORKSPACES ||--o{ PROJECT_GROUPS : owns
    WORKSPACES ||--o{ VIDEO_PROJECTS : owns
    WORKSPACES ||--o{ VIDEO_CONTENTS : owns
    WORKSPACES ||--o{ TASK_TYPES : defines
    CHANNELS ||--o{ VIDEO_PROJECTS : contains
    PROJECT_GROUPS o|--o{ VIDEO_PROJECTS : groups
    WORKSPACE_MEMBERS ||--o{ PROJECT_GROUPS : creates
    WORKSPACE_MEMBERS ||--o{ VIDEO_PROJECTS : owns
    WORKSPACE_MEMBERS ||--o{ VIDEO_PROJECTS : creates
    WORKSPACE_MEMBERS ||--o{ VIDEO_PROJECTS : archives
    WORKSPACE_MEMBERS ||--o{ VIDEO_PROJECTS : deletes
    VIDEO_PROJECTS ||--o{ PROJECT_MEMBERS : has
    PROJECT_MEMBERS ||--o{ PROJECT_MEMBER_HISTORIES : records_member_changes
    VIDEO_PROJECTS ||--o{ PROJECT_OWNER_HISTORIES : records_owner_changes
    PROJECT_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : previous_owner
    PROJECT_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : next_owner
    VIDEO_PROJECTS ||--o{ PROJECT_VIDEO_CONTENTS : contributes
    VIDEO_CONTENTS ||--|{ PROJECT_VIDEO_CONTENTS : built_from
    VIDEO_PROJECTS ||--o{ VIDEO_CONTENTS : primarily_attributes
    VIDEO_CONTENTS ||--o{ VIDEO_CONTENT_PRIMARY_PROJECT_HISTORIES : records_primary_changes
    WORKSPACE_MEMBERS ||--o{ VIDEO_CONTENT_PRIMARY_PROJECT_HISTORIES : records
    VIDEO_PROJECTS ||--o{ PROJECT_STATUS_HISTORIES : changes
    WORKSPACE_MEMBERS ||--o{ PROJECT_MEMBERS : participates
    WORKSPACE_MEMBERS o|--o{ PROJECT_MEMBER_HISTORIES : changes_members
    WORKSPACE_MEMBERS ||--o{ PROJECT_OWNER_HISTORIES : changes_owner
    WORKSPACE_MEMBERS ||--o{ PROJECT_STATUS_HISTORIES : records
    VIDEO_PROJECTS ||--o{ PROJECT_TASKS : contains
    PROJECT_MEMBERS ||--o{ PROJECT_TASKS : assigned
    TASK_TYPES ||--o{ PROJECT_TASKS : classifies
    PROJECT_TASKS ||--o{ PROJECT_TASK_HISTORIES : records_changes
    WORKSPACE_MEMBERS ||--o{ PROJECT_TASK_HISTORIES : processes
```

## 14.3. Chat / Notification

```mermaid
erDiagram
    VIDEO_PROJECTS {
        bigint project_id PK
    }

    PROJECT_MEMBERS {
        bigint project_member_id PK
        bigint project_id FK
    }

    CHAT_MESSAGES {
        bigint chat_message_id PK
        bigint project_id FK
        bigint sender_project_member_id FK
        varchar client_message_id
        text message
        datetime sent_at
    }

    CHAT_ROOM_READS {
        bigint chat_room_read_id PK
        bigint project_member_id FK,UK
        bigint last_read_message_id FK
        datetime last_read_at
    }

    USERS {
        bigint user_id PK
    }

    PROJECT_TASKS {
        bigint project_task_id PK
    }

    NOTIFICATIONS {
        bigint notification_id PK
        bigint user_id FK
        bigint workspace_id FK
        varchar notification_type
        bigint project_id FK
        bigint project_task_id FK
        bigint settlement_id FK
        bigint workspace_invitation_id FK
        datetime created_at
        datetime read_at
    }

    VIDEO_PROJECTS ||--o{ CHAT_MESSAGES : has
    PROJECT_MEMBERS ||--o{ CHAT_MESSAGES : sends
    PROJECT_MEMBERS ||--o| CHAT_ROOM_READS : tracks
    CHAT_MESSAGES o|--o{ CHAT_ROOM_READS : last_read
    USERS ||--o{ NOTIFICATIONS : receives
    PROJECT_TASKS o|--o{ NOTIFICATIONS : links_task
```

## 14.4. Expense / Revenue / Settlement

```mermaid
erDiagram
    WORKSPACES {
        bigint workspace_id PK
    }

    WORKSPACE_MEMBERS {
        bigint workspace_member_id PK
        bigint workspace_id FK
    }

    CHANNELS {
        bigint channel_id PK
    }

    PROJECT_GROUPS {
        bigint project_group_id PK
    }

    VIDEO_PROJECTS {
        bigint project_id PK
    }

    PROJECT_TASKS {
        bigint project_task_id PK
        decimal worker_amount
    }

    EXPENSES {
        bigint expense_id PK
        bigint workspace_id FK
        varchar scope_type
        bigint channel_id FK
        bigint project_group_id FK
        bigint project_id FK
        varchar expense_type
        decimal amount
        date occurred_on
        bigint recorded_by_member_id FK
        bigint voided_by_member_id FK
        varchar status
        bigint version
    }

    REVENUES {
        bigint revenue_id PK
        bigint workspace_id FK
        varchar scope_type
        bigint channel_id FK
        bigint project_group_id FK
        bigint project_id FK
        varchar revenue_type
        decimal amount
        date occurred_on
        bigint recorded_by_member_id FK
        bigint voided_by_member_id FK
        varchar status
        bigint version
    }

    SETTLEMENTS {
        bigint settlement_id PK
        bigint workspace_id FK
        bigint worker_member_id FK
        date period_start
        date period_end
        varchar status
        decimal total_amount
        int version
    }

    SETTLEMENT_ITEMS {
        bigint settlement_item_id PK
        bigint settlement_id FK
        bigint project_task_id FK,UK
        decimal amount_snapshot
        varchar project_title_snapshot
        varchar task_type_name_snapshot
        datetime completed_at_snapshot
    }

    WORKSPACES ||--o{ EXPENSES : records
    WORKSPACES ||--o{ REVENUES : records
    CHANNELS o|--o{ EXPENSES : target
    PROJECT_GROUPS o|--o{ EXPENSES : target
    VIDEO_PROJECTS o|--o{ EXPENSES : target
    CHANNELS o|--o{ REVENUES : target
    PROJECT_GROUPS o|--o{ REVENUES : target
    VIDEO_PROJECTS o|--o{ REVENUES : target
    WORKSPACE_MEMBERS ||--o{ EXPENSES : records
    WORKSPACE_MEMBERS ||--o{ EXPENSES : voids
    WORKSPACE_MEMBERS ||--o{ REVENUES : records
    WORKSPACE_MEMBERS ||--o{ REVENUES : voids
    WORKSPACES ||--o{ SETTLEMENTS : owns
    WORKSPACE_MEMBERS ||--o{ SETTLEMENTS : receives
    SETTLEMENTS ||--o{ SETTLEMENT_ITEMS : contains
    PROJECT_TASKS ||--o| SETTLEMENT_ITEMS : settled_as
```

## 14.5. VideoContent 및 YouTube Performance

```mermaid
erDiagram
    VIDEO_PROJECTS {
        bigint project_id PK
        bigint workspace_id FK
        bigint channel_id FK
        varchar default_video_type
    }

    VIDEO_CONTENTS {
        bigint video_content_id PK
        bigint workspace_id FK
        bigint primary_project_id FK
        varchar title
        varchar video_type
    }

    PROJECT_VIDEO_CONTENTS {
        bigint project_id PK,FK
        bigint video_content_id PK,FK
        datetime linked_at
    }

    CHANNELS {
        bigint channel_id PK
        bigint workspace_id FK
    }

    YOUTUBE_PUBLICATIONS {
        bigint publication_id PK
        bigint workspace_id FK
        bigint video_content_id FK
        bigint channel_id FK
        varchar youtube_video_id
        varchar lifecycle_status
        bigint current_channel_id
        varchar removal_reason
        bigint superseded_by_publication_id FK
        datetime published_at
        bigint version
    }

    YOUTUBE_PUBLICATION_STATUS_HISTORIES {
        bigint publication_status_history_id PK
        bigint publication_id FK
        varchar from_status
        varchar to_status
        varchar from_removal_reason
        varchar to_removal_reason
        bigint related_publication_id FK
        bigint changed_by_member_id FK
        varchar change_reason
        datetime changed_at
    }

    VIDEO_PERFORMANCES {
        bigint video_performance_id PK
        bigint publication_id FK,UK
        bigint view_count
        bigint like_count
        bigint comment_count
        varchar sync_status
        datetime last_attempted_at
        datetime last_success_at
    }

    VIDEO_PROJECTS ||--o{ PROJECT_VIDEO_CONTENTS : contributes
    VIDEO_CONTENTS ||--|{ PROJECT_VIDEO_CONTENTS : built_from
    VIDEO_PROJECTS ||--o{ VIDEO_CONTENTS : primarily_attributes
    VIDEO_CONTENTS ||--o{ VIDEO_CONTENT_PRIMARY_PROJECT_HISTORIES : records_primary_changes
    VIDEO_CONTENTS ||--o{ YOUTUBE_PUBLICATIONS : published_as
    CHANNELS ||--o{ YOUTUBE_PUBLICATIONS : publishes
    YOUTUBE_PUBLICATIONS ||--o{ YOUTUBE_PUBLICATION_STATUS_HISTORIES : records_status_changes
    YOUTUBE_PUBLICATIONS ||--o| VIDEO_PERFORMANCES : measures
```

---

# 15. 집계 및 파생 데이터 정책

다음 값은 중복 저장하지 않고 조회 또는 서비스 계층에서 계산합니다.

## SCR-05 운영 집계

[Dashboard API 6.1~6.1.1절](./REST%20API%20명세.md#61-dashboard-요약-카드-조회)의 요약과 운영 지표는 Project·Task와 담당자의 Workspace Member 관계에서 계산합니다.

## SCR-12 재무 집계

```text
Project 실제 비용 = 완료 작업의 worker_amount 합계 + Project 직접 ACTIVE Expense 합계
Project 실제 수익 = Project 직접 ACTIVE Revenue 합계
ProjectGroup 실제 비용 = 포함 Project의 실제 비용 합계 + 그룹 직접 ACTIVE Expense 합계
ProjectGroup 실제 수익 = 포함 Project의 실제 수익 합계 + 그룹 직접 ACTIVE Revenue 합계
```

- 작업자 비용은 논리 삭제되지 않은 `COMPLETED` Task의 `worker_amount`를 작업당 한 번 집계합니다. Settlement는 같은 작업의 지급 이력으로 보존합니다.
- 기간은 Expense·Revenue의 `occurred_on`과 Task `completed_at`의 한국 시간(`Asia/Seoul`) 날짜에 적용하고 양 끝 날짜를 포함합니다. 기간을 생략해도 완료 작업만 집계합니다.
- 논리 삭제 Project의 완료 작업과 ACTIVE 직접 Expense·Revenue는 같은 기준으로 합계에 포함하고 Project 출처를 유지합니다.
- 직접 항목은 원래의 귀속 단위에 유지합니다. 그룹 직접 금액의 필터별 포함 여부는 [Analytics API 14.1절](./REST%20API%20명세.md#141-project--projectgroup-분석-조회)을 따릅니다.

## 재무 성과

```text
손익 = 실제 수익 - 실제 비용

ROI = (실제 수익 - 실제 비용) ÷ 실제 비용 × 100

수익/비용 배수 = 실제 수익 ÷ 실제 비용
```

실제 비용이 0원이면 ROI와 수익/비용 배수를 계산하지 않습니다.

## YouTube 게시물 공개 지표

출시 범위의 YouTube 지표는 [개별 게시물의 조회수·좋아요·댓글](#113-video_performances)입니다. API 지표를 이용한 콘텐츠·Project·ProjectGroup 통합 지표와 예상 플랫폼 수익은 승인된 사용 범위에서 후속 적용합니다.
