# REST API 명세

> YMS 백엔드에서 제공할 REST API와 WebSocket/STOMP 메시지 규격을 정의합니다.  
> 본 문서는 현재 요구사항, 사용자 시나리오, 화면 설계와 데이터베이스 설계를 기준으로 기존 블로그 API 명세를 전면 재작성한 기준 문서입니다.

> **용어 기준:** 이 문서의 `Workspace`는 화면과 업무 문서에서 `제작팀`으로 표기하는 도메인의 기술 명칭입니다. API 경로, 필드명과 오류 코드는 호환성을 위해 `workspace` / `WORKSPACE`를 유지합니다.

## 1. API 설계 원칙

YMS는 Workspace를 업무 데이터의 최상위 경계로 사용합니다.

따라서 Workspace에 속하는 리소스는 가능한 한 URL에서 Workspace 범위를 명시합니다.

~~~text
/api/workspaces/{workspaceId}/...
~~~

모든 Workspace 하위 API는 다음 순서로 권한을 검증합니다.

~~~text
인증 사용자 확인
→ Workspace Member 확인
→ Workspace Role 확인
→ 대상 Resource의 Workspace 일치 확인
→ Project 권한 등 세부 권한 확인
~~~

주요 원칙:

- REST API는 화면의 모양보다 도메인 리소스를 기준으로 설계합니다.
- PROJECT / PROJECT_GROUP / CHANNEL 등 Workspace 하위 리소스는 다른 Workspace와 섞이지 않도록 서버에서 다시 검증합니다.
- CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER 전문 역할과 OWNER / ADMIN / MEMBER Workspace 권한을 분리합니다.
- Project의 EDIT / VIEW 권한은 Workspace 전체 재무 정보 접근 권한을 의미하지 않습니다.
- 금액과 재무 비율처럼 BigDecimal 성격의 값은 JSON에서 String으로 전달합니다.
- 목록 API는 데이터 규모 증가를 고려하여 page / size 또는 cursor 기반 페이징을 사용합니다.
- 일반 CRUD로 표현하기 어려운 명확한 상태 전이는 confirm, mark-paid, void, transfer-owner 등의 Action Endpoint를 허용합니다.
- 화면에서 입력을 제한하더라도 백엔드에서 동일한 유효성 검증과 권한 검증을 다시 수행합니다.

---

# 2. 공통 규칙

## 2.1. Base URL

~~~text
/api
~~~

## 2.2. 인증

인증이 필요한 REST 요청은 다음 헤더를 사용합니다.

~~~http
Authorization: Bearer {accessToken}
~~~

Access Token이 없거나 만료된 경우:

- HTTP 401 Unauthorized
- errorCode: UNAUTHORIZED_SESSION
- 업무를 실행하기 전에 반환합니다.

인증된 업무 REST 요청은 [현재 정책에 대한 동의](#36-정책-조회-및-동의)를 확인한 뒤 대상 리소스에 대한 권한을 검사합니다. 미동의·구버전 동의 상태는 `403 POLICY_CONSENT_REQUIRED`를 반환하며 업무 동작은 실행하지 않습니다. `/api/auth`의 인증·세션·동의 경로와 공개 약관·개인정보 처리방침은 동의 전에 이용할 수 있습니다. STOMP 연결·구독·전송도 같은 검사를 적용하며 미동의 상태에는 `ERROR`의 `errorCode`로 `POLICY_CONSENT_REQUIRED`를 보내고 연결을 종료합니다.

## 2.3. 날짜와 시간

| 종류 | 형식 | 예 |
| --- | --- | --- |
| 날짜 | YYYY-MM-DD | 2026-09-21 |
| 연월 | YYYY-MM | 2026-09 |
| 날짜/시간 | ISO-8601 | 2026-09-21T14:30:00+09:00 |

## 2.4. 금액과 재무 비율

DB의 DECIMAL / Java의 BigDecimal 값을 JavaScript Number로 자동 변환하지 않도록 API에서는 String으로 전달합니다.

예:

~~~json
{
  "workerAmount": "400000.00",
  "roi": "12.500000",
  "actualRevenue": "11000000.00"
}
~~~

조회수, Task 수 등 정수형 값은 JSON Number를 사용합니다.

## 2.5. 성공 응답 Envelope

단건 또는 객체 응답:

~~~json
{
  "success": true,
  "message": "처리가 완료되었습니다.",
  "data": {}
}
~~~

조회 API에서 별도 사용자 메시지가 필요하지 않은 경우 message는 생략할 수 있습니다.

## 2.6. 오류 응답 Envelope

~~~json
{
  "success": false,
  "errorCode": "INVALID_INPUT_VALUE",
  "message": "입력값 검증에 실패했습니다.",
  "errors": [
    {
      "field": "title",
      "value": " ",
      "reason": "프로젝트 제목은 공백일 수 없습니다."
    }
  ]
}
~~~

errors가 없는 경우 null을 반환합니다.

## 2.7. HTTP 상태 코드

| 상태 코드 | 사용 기준 |
| --- | --- |
| 200 OK | 조회 및 수정 성공 |
| 201 Created | 새 리소스 생성 성공 |
| 202 Accepted | 가입 확인 메일 요청 접수 |
| 204 No Content | 응답 본문이 필요 없는 삭제 / 상태 해제 성공 |
| 400 Bad Request | 필드 형식, 값 범위, 날짜 관계 등 입력 검증 실패 |
| 401 Unauthorized | 인증 누락 또는 만료 |
| 403 Forbidden | 인증됐으나 해당 리소스 또는 기능 권한 없음 |
| 404 Not Found | 존재하지 않거나 접근 범위에서 찾을 수 없는 리소스 |
| 409 Conflict | 중복, 현재 상태 충돌, 잘못된 상태 전이 |
| 429 Too Many Requests | 요청 한도 초과 |
| 500 Internal Server Error | 처리되지 않은 API 오류. 공통 오류 응답의 `errorCode`는 `INTERNAL_SERVER_ERROR`, `errors`는 null |
| 502 Bad Gateway | 외부 API 응답 오류 |
| 503 Service Unavailable | 외부 API 또는 서비스 일시 장애 |

매핑되지 않은 `/api`와 그 하위 경로는 요청에 적용되는 인증 검사 후 `404 RESOURCE_NOT_FOUND`와 [2.6의 공통 오류 응답](#26-오류-응답-envelope)을 반환합니다.

---

# 3. 인증 및 내 프로필 API

이 장의 인증 POST 요청은 `Origin`이 배포 환경의 프론트엔드 출처와 일치해야 합니다. 값이 없거나 일치하지 않으면 `403 INVALID_AUTH_ORIGIN`을 반환합니다. 토큰 발급·폐기 응답은 `Cache-Control: no-store`를 적용합니다.

[인증 요청 제한](인증%20설계.md#인증-요청-제한)에 도달한 API 요청은 `429 AUTH_RATE_LIMITED`를 반환합니다. `Retry-After`는 해당 요청에 적용되는 모든 한도가 풀릴 때까지 남은 시간을 올림한 정수 초입니다. Google 확인 메일도 [완료 요청](#355-google-로그인-완료)에서 같은 제한 응답을 반환합니다.

가입 완료와 로그인에 성공한 POST 응답은 `Set-Cookie`로 서버 세션을 발급합니다. 쿠키 이름은 `yms_session`, 범위는 `Path=/api/auth`이며 `HttpOnly`·`Secure`·`SameSite=Lax`를 지정합니다. `Domain`은 생략합니다. 유효기간은 최초 인증부터 8시간입니다. 서버의 발급·교체는 [인증 설계](인증%20설계.md#로그인-세션), 브라우저의 요청 순서는 [브라우저 세션 정책](화면%20설계.md#브라우저-세션-및-workspace-복원-정책)을 따릅니다. 교체가 `409 AUTH_SESSION_CHANGED`로 거절되면 새 쿠키·세션·토큰을 발급하지 않으며, 가입 요청이면 계정 생성이나 토큰 소비도 커밋하지 않습니다.

## 세션 발급 요청의 준비와 정리

POST /api/auth/session-issuance

본문과 인증 없이 발급 시도를 준비합니다. `201 Created`의 `application/json`은 `success: true`와 `data.issuanceToken`(null 불가, 32바이트 난수를 인코딩한 패딩 없는 Base64url 43자)을 반환합니다. 유효기간은 2분입니다. [요청 제한](인증%20설계.md#인증-요청-제한)에 도달하면 발급 시도 없이 `429 AUTH_RATE_LIMITED`와 `Retry-After`를 반환합니다. 응답에 `Set-Cookie`는 없습니다.

이메일 로그인·가입 완료, Google 로그인 완료·외부 이메일 확인은 `X-YMS-Session-Issuance`에 이 값을 필수로 보냅니다. 값의 누락·형식 오류는 `400 INVALID_INPUT_VALUE`, 발급 시도가 없거나 만료·종료됐다면 `409 AUTH_SESSION_CHANGED`입니다. 발급 시도는 인증 자격 증명으로 사용하지 않습니다.

POST /api/auth/session-issuance/resolve

같은 헤더를 필수로 받고 본문을 받지 않습니다. 누락·형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 서버는 해당 발급 시도를 잠가 미완료라면 취소하고, 이미 발급된 세션이라면 요청 쿠키가 가리키는 세션과 일치할 때만 유지합니다. 불일치하면 해당 발급 시도의 세션만 폐기합니다. 이미 취소됐거나 시도가 없으면 변경 없이 처리합니다. 정상 응답은 `204 No Content`이며 `Set-Cookie`는 없습니다.

## 3.1. 회원가입

POST /api/auth/signup

요청 `application/json`:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| email | String | Y | null 불가, 이메일 형식, 최대 255자 |
| invitationId | Number | N | 양의 정수. 초대 경유 가입·재발송 시 전달하며 생략 또는 null 가능 |

가입·로그인·초대는 [동일한 이메일 정규화와 비교 규칙](데이터베이스%20설계%20및%20ERD.md#41-users)을 사용합니다. 요청 화면의 메일 다시 보내기는 같은 API를 사용합니다. 가입된 주소와 신규 주소에 같은 접수·제한 응답을 반환하며 신규 주소에만 확인 메일을 보냅니다. 이 요청으로 계정이나 세션을 생성하지 않습니다.

`202 Accepted` 응답은 `application/json`이며 `success: true`, `message: "입력한 주소에서 가입 확인 메일을 확인해 주세요."`, `data: null`을 반환합니다.

오류는 이메일 또는 초대 ID 형식 오류 시 `400 INVALID_INPUT_VALUE`, 요청 제한 초과 시 `429 AUTH_RATE_LIMITED`, 요청을 접수할 수 없는 서비스 장애 시 `503 SERVICE_UNAVAILABLE`입니다.

### 3.1.1. 이메일 확인 및 가입 완료

POST /api/auth/signup/confirm

메일 발급 시 요청한 초대가 가입 이메일과 일치하는 유효한 대기 초대이면 `/signup/confirm?invitationId={invitationId}#token=<token>`으로 연결합니다. 그 외에는 `/signup/confirm#token=<token>`을 사용합니다. 초대 유효 여부는 접수 응답에 노출하지 않으며 링크를 열기만 해서는 토큰을 소비하지 않습니다.

요청 `application/json`:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| token | String | Y | null 불가, 32바이트 난수를 인코딩한 패딩 없는 Base64url 43자 |
| name | String | Y | null 불가, trim 후 2~50자 |
| password | String | Y | null 불가, 6자 이상 및 UTF-8 최대 72바이트 |

성공 시 `201 Created`와 로그인 성공 응답을 반환하며 `roles`는 빈 배열, `profileSetupRequired`는 `true`입니다. 이메일은 토큰에 연결된 값을 사용합니다. 계정 생성, 토큰 소비와 세션 발급·교체는 한 트랜잭션에서 처리합니다.

오류는 필드 검증 실패 시 `400 INVALID_INPUT_VALUE`, 일반 이메일 가입용으로 사용할 수 없는 토큰 또는 이미 활성화된 주소이면 `400 INVALID_SIGNUP_TOKEN`, 요청 제한 초과 시 `429 AUTH_RATE_LIMITED`입니다. 입력 오류 응답의 `errors`에는 비밀번호와 토큰의 값을 포함하지 않습니다.

## 3.2. 로그인

POST /api/auth/login

요청:

~~~json
{
  "email": "user@example.com",
  "password": "pwd123"
}
~~~

응답: 200 OK

~~~json
{
  "success": true,
  "data": {
    "userId": 1,
    "email": "user@example.com",
    "name": "김편집",
    "roles": ["EDITOR"],
    "sessionContext": "mX8Zcrsac7Zr9B7_fQx6dQ",
    "accessToken": "<opaque-access-token>",
    "tokenType": "Bearer",
    "accessTokenExpiresAt": "2026-09-21T14:45:00+09:00",
    "profileSetupRequired": false,
    "policyConsentRequired": false
  }
}
~~~

계정이 없거나 비밀번호 불일치·미설정이면 동일한 `401 INVALID_CREDENTIALS`를 반환합니다.

요청·응답은 `application/json`입니다. `email`은 3.1과 같은 형식입니다. `password`는 필수 문자열이며 공백을 보존하고 UTF-8로 최대 72바이트까지 받습니다. 로그인에는 가입 최소 길이를 적용하지 않습니다. 72바이트를 넘으면 `400 INVALID_INPUT_VALUE`, 허용 길이에서 비밀번호가 일치하지 않으면 `401 INVALID_CREDENTIALS`입니다. 성공 응답의 `data` 필드는 null을 허용하지 않습니다.

| 필드 | 타입 | 값 |
| --- | --- | --- |
| userId | Number | 사용자 ID |
| email | String | 계정 이메일 |
| name | String | 사용자 이름 |
| roles | Array(String) | CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER, 역할이 없으면 빈 배열 |
| sessionContext | String | 서버 세션 구분값. 16바이트 난수를 인코딩한 패딩 없는 Base64url 22자. 세션 인증에는 사용하지 않음 |
| accessToken | String | 32바이트 난수를 인코딩한 패딩 없는 Base64url 43자 |
| tokenType | String | Bearer |
| accessTokenExpiresAt | String | 액세스 토큰 만료 일시, ISO-8601 |
| profileSetupRequired | Boolean | 서버의 프로필 설정 필요 여부 |
| policyConsentRequired | Boolean | 현재 정책 버전의 동의 필요 여부 |

로그인 요청 형식 오류 시 `400 INVALID_INPUT_VALUE`, 인증 실패 시 `401 INVALID_CREDENTIALS`, 요청 제한 초과 시 `429 AUTH_RATE_LIMITED`를 반환합니다.

`profileSetupRequired`는 전문 역할 배열과 독립된 서버 판정값입니다. 클라이언트는 `roles.length`로 이 값을 추론하지 않고 회원가입·로그인 응답과 프로필 설정 완료 결과를 기준으로 갱신합니다.

서버 세션 만료로 인증을 복원할 수 없는 경우 화면은 [브라우저 세션 정책](화면%20설계.md#브라우저-세션-및-workspace-복원-정책)을 따릅니다.

~~~json
{
  "success": false,
  "errorCode": "INVALID_CREDENTIALS",
  "message": "이메일 또는 비밀번호가 올바르지 않습니다.",
  "errors": null
}
~~~

### 3.2.1. 세션 복원 및 액세스 토큰 재발급

POST /api/auth/session

서버 세션 쿠키로 인증합니다. 최초 로드에는 본문과 세션 구분 헤더 없이 요청합니다. 기존 토큰이 `401 UNAUTHORIZED_SESSION`으로 거부된 요청을 복구할 때에는 원래 토큰 발급 응답의 `sessionContext`를 `X-YMS-Session-Context` 헤더로 보냅니다. 헤더가 다른 세션을 가리키면 `409 AUTH_SESSION_CHANGED`를 반환하며 액세스 토큰을 발급하지 않습니다. 헤더 형식이 잘못됐으면 `400 INVALID_INPUT_VALUE`를 반환합니다.

정상 복원 시 `200 OK`에서 로그인 응답과 같은 `application/json` 형식으로 동일 세션의 새 액세스 토큰을 발급합니다. 쿠키가 없거나 서버 세션이 만료·폐기됐으면 `401 UNAUTHORIZED_SESSION`을 반환합니다.

### 3.2.2. 로그아웃

POST /api/auth/logout

요청 본문은 없습니다. `X-YMS-Session-Context`에 로그아웃을 시작한 탭의 `sessionContext`를 필수로 보냅니다. 헤더가 없거나 형식이 잘못되면 `400 INVALID_INPUT_VALUE`입니다.

쿠키가 유효한 세션을 가리키면 세션 행을 잠그고 구분값을 비교합니다. 일치하면 해당 세션을 폐기하고 `204 No Content`를 반환합니다. 다르면 세션을 변경하지 않고 `409 AUTH_SESSION_CHANGED`를 반환합니다. 쿠키가 없거나 쿠키의 세션이 만료·폐기됐다면 변경 없이 `204 No Content`를 반환합니다. 모든 응답에서 `yms_session`을 설정하거나 삭제하지 않습니다.

## 3.3. 내 프로필 조회

GET /api/users/me/profile

요청 본문은 없습니다. `200 OK`의 `application/json` 응답에서 `data`는 다음 필드를 반환합니다. 모두 null을 허용하지 않습니다.

| 필드 | 타입 | 계약 |
| --- | --- | --- |
| userId | Number | 인증 사용자 ID |
| email | String | 계정 이메일 |
| name | String | 저장된 이름 또는 닉네임 |
| roles | Array(String) | 활성 전문 역할. `3.2`의 역할 값과 동일하며, 등록 역할이 없으면 빈 배열 |
| googleLinked | Boolean | Google 계정 연결 여부 |

인증 토큰이 누락됐거나 인증이 만료되면 `401 UNAUTHORIZED_SESSION`을 반환합니다.

## 3.4. 내 프로필 수정

PATCH /api/users/me/profile

요청:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| name | String | N | null 불가, trim 후 2~50자 |
| roles | Array(String) | N | null 불가, CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER 중 최소 1개 |

전문 역할은 전역 고정 Enum으로 관리하며 CREATOR를 포함한 모든 값은 담당자 검색과 업무 분류에 동일하게 사용합니다.

`application/json` 본문에 변경할 필드를 하나 이상 보내며 생략한 필드는 유지합니다. 최초로 `roles`를 성공적으로 저장한 트랜잭션에서 프로필 설정을 완료합니다. 이름만 수정하면 기존 완료 상태를 유지합니다.

`200 OK`의 `application/json` 응답은 `data.userId`, `data.name`, `data.roles`와 완료 상태를 반영한 `data.profileSetupRequired`(Boolean)를 반환합니다. 응답 필드는 모두 null을 허용하지 않습니다. 값 제약 위반이나 빈 요청은 `400 INVALID_INPUT_VALUE`, 인증 누락·만료는 `401 UNAUTHORIZED_SESSION`입니다.

## 3.5. Google 로그인과 계정 연결

아래 Google 인증 응답에는 `Cache-Control: no-store`를 적용합니다. 로그인·연결 시도의 쿠키 `yms_google_attempt`와 외부 이메일 확인 쿠키 `yms_google_signup`는 `Path=/api/auth/google`의 호스트 전용 `HttpOnly`·`Secure`·`SameSite=Lax` 쿠키입니다. 최대 유효기간은 각각 10분·30분입니다.

로그인 시작·완료 및 외부 이메일 확인 POST는 `X-YMS-Auth-Revision`을 필수로 받습니다. 값은 [브라우저 인증 변경값](화면%20설계.md#브라우저-세션-및-workspace-복원-정책)입니다. 헤더 누락·형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 완료·확인 시 시작할 때의 값과 다르면 `409 AUTH_SESSION_CHANGED`이며 결과, 가입 토큰, 서버 세션과 쿠키를 변경하지 않습니다.

로그인·계정 연결 시작이 [진행 중인 시도 한도](인증%20설계.md#인증-요청-제한)에 도달하면 `429 AUTH_RATE_LIMITED`와 `Retry-After`를 반환하며 새 시도와 `yms_google_attempt` 쿠키를 발급하지 않습니다.

### 3.5.1. Google 로그인 시작

POST /api/auth/google/start

인증·쿼리·요청 본문은 필요하지 않습니다. 브라우저 변경값과 일회성 OAuth 시도를 묶고 `yms_google_attempt`를 발급합니다. `200 OK`의 `application/json`은 `success: true`와 `data.authorizationUrl`(Google 인증 URL 문자열), `data.attemptId`(쿠키와 별도인 시도 구분값, 16바이트 난수를 인코딩한 패딩 없는 Base64url 22자)를 반환합니다. 두 필드는 null을 허용하지 않습니다. 유효한 YMS 세션이 있으면 새 시도 없이 `409 AUTH_SESSION_CHANGED`를 반환합니다.

### 3.5.2. Google 인증 콜백

GET /api/auth/google/callback

| 위치 | 필드 | 타입 | 필수 | 조건 |
| --- | --- | --- | --- | --- |
| Cookie | yms_google_attempt | String | Y | 시작 시 발급된 시도 쿠키 |
| Query | state | String | Y | 시작 시 발급된 일회용 값 |
| Query | code | String | 조건부 | 인증에 성공한 경우 제공 |
| Query | error | String | 조건부 | Google이 인증 오류 또는 취소를 반환한 경우 제공 |

`code`와 `error` 중 하나를 사용합니다. 서버는 쿠키 및 `state`가 일치하는 시도를 소비하고, 성공 코드로 받은 ID 토큰과 시도 목적을 검증합니다. 이 응답은 본문 없는 `303 See Other`입니다.

| 결과 | Location | 부수 효과 |
| --- | --- | --- |
| 기존 연결 로그인 또는 Google이 소유를 확인한 새 주소의 가입 자격 확인 | `/?google=complete` | [로그인 완료](#355-google-로그인-완료)에 사용할 결과를 해당 시도에 보관 |
| Google이 소유를 확인할 수 없는 주소 | `/?google=complete` | 외부 이메일 확인이 필요한 결과를 해당 시도에 보관 |
| Google이 소유를 확인한 주소에 기존 YMS 계정 존재 | `/?google=link_required` | 기존 계정은 로그인·연결 절차에서 처리 |
| 로그인 취소 또는 실패 | `/?google=cancelled` 또는 `/?google=failed` | 취소·실패 안내 |
| 기존 YMS 계정의 연결 성공·이미 동일하게 연결됨 | `/profile-setup?google=linked` | 현재 `yms_session` 유지 |
| 기존 YMS 계정의 연결 취소·충돌·실패 | `/profile-setup?google=link_cancelled` 또는 `/profile-setup?google=link_failed` | 현재 유효한 `yms_session` 유지 |

토큰·인증 코드·계정 데이터는 YMS 화면으로 이동하는 쿼리에 넣지 않습니다. 콜백은 인증 쿠키를 변경하거나 메일을 발송하지 않습니다. 서버에서 콜백용 `state`를 한 번만 소비하고, 완료가 필요한 로그인 결과는 원래 시도의 남은 유효기간에만 같은 시도 쿠키로 사용할 수 있습니다. 일치하지 않는 콜백은 진행 중인 다른 시도를 변경하지 않습니다.

### 3.5.3. 기존 YMS 계정의 Google 연결 시작

POST /api/auth/google/link

이메일 로그인으로 발급한 YMS Bearer 토큰과 같은 세션의 `yms_session` 쿠키가 필요합니다. 요청 본문은 없습니다. 서버는 세션과 사용자가 고정된 연결 시도를 준비하고 `200 OK`의 `application/json` 응답으로 `success: true`와 `data.authorizationUrl` (null을 허용하지 않는 Google 인증 URL 문자열)을 반환합니다. 브라우저는 해당 주소로 이동합니다. 인증 누락·만료·세션 불일치에는 `401 UNAUTHORIZED_SESSION`을 반환합니다.

### 3.5.4. Google 가입 이메일 확인

POST /api/auth/google/confirm-email

메일 링크는 `/signup/google/confirm#token=<token>`을 엽니다. [3.1](#31-회원가입)의 수신 주소·대기 상태·유효기간 조건을 충족하는 초대에만 `/signup/google/confirm?invitationId={invitationId}#token=<token>`을 사용합니다. 요청은 `application/json`이며 `token` (필수 문자열, null 불가, 패딩 없는 Base64url 43자)을 포함합니다. 메일을 요청한 인증 시도의 브라우저 변경값과 `yms_google_signup` 쿠키가 필요합니다.

성공 시 `201 Created`와 3.2의 로그인 성공 응답을 반환합니다. `roles`는 빈 배열, `profileSetupRequired`는 `true`이며 공통 `yms_session`을 발급하고 `yms_google_signup`을 삭제합니다. 확인 토큰 소비, 사용자 생성, Google 연결과 세션 발급·교체는 한 트랜잭션으로 처리합니다.

필드 형식 오류는 `400 INVALID_INPUT_VALUE`, 링크 만료·재사용·확인 쿠키 불일치는 `400 INVALID_SIGNUP_TOKEN`, 확인한 이메일에 기존 계정이 있는 경우는 `409 GOOGLE_LINK_REQUIRED`입니다. 브라우저 변경값 불일치 또는 유효한 YMS 세션이 있다면 `409 AUTH_SESSION_CHANGED`, Google 연결이 먼저 완료된 경우 `409 GOOGLE_SIGNUP_CONFLICT`, 요청 제한 초과 시 `429 AUTH_RATE_LIMITED`를 반환합니다. 잘못된 확인 요청으로는 다른 사용자의 최신 세션이나 남은 유효 링크를 변경하지 않습니다.

### 3.5.5. Google 로그인 완료

POST /api/auth/google/complete

요청은 `application/json`이며 시작 응답의 `attemptId`(필수 문자열, null 불가, 패딩 없는 Base64url 22자)를 포함합니다. 초대 경유 시 [3.1](#31-회원가입)의 `invitationId`(선택, 양의 정수 또는 null)를 함께 보냅니다. 초대 유효 여부는 응답에 노출하지 않습니다. 해당 `attemptId`의 결과만 `yms_google_attempt`와 시작 시의 브라우저 변경값을 확인해 한 번 사용합니다. 성공 시 `200 OK`와 [3.2 로그인 응답](#32-로그인)을 반환하고 공통 `yms_session`을 발급합니다. 새 계정이면 `roles`는 빈 배열이며 `profileSetupRequired`는 `true`입니다.

외부 이메일 확인이 필요한 결과는 [3.1](#31-회원가입)의 주소·출처·서비스 한도와 발송 예산을 적용합니다. 접수 시 `202 Accepted`와 `application/json`의 `success: true`, `data.emailVerificationRequired: true`를 반환하고 `yms_google_signup` 쿠키를 설정합니다. 세션 발급 시도는 세션 없이 종료하고, 가입 여부와 무관하게 같은 접수 계약을 적용합니다. 같은 브라우저에서 같은 Google 계정의 메일을 다시 요청해 접수되면 유효한 확인 쿠키의 값을 재사용하고 유효기간을 새 링크의 만료까지 연장합니다. `429 AUTH_RATE_LIMITED`에는 `Retry-After`를 반환하며 기존 링크·쿠키와 새 완료 결과를 유지합니다.

필드 형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 결과가 없거나 시도 불일치·만료·사용 상태라면 `400 INVALID_GOOGLE_RESULT`, 현재 브라우저의 유효 세션 또는 시작 시점과 다른 변경값이 있다면 `409 AUTH_SESSION_CHANGED`, 미연결 이메일이 이미 사용 중이면 `409 GOOGLE_LINK_REQUIRED`를 반환합니다. 실패 응답에서 계정·연결을 생성하거나 세션 쿠키를 발급하지 않습니다.

## 3.6. 정책 조회 및 동의

GET /api/auth/policy

공개 조회이며 요청 파라미터와 본문은 없습니다. `200 OK` 응답의 `data`에는 현재 `policyVersion`(문자열), `termsPath`(`/terms`), `privacyPath`(`/privacy`)를 반환합니다. 각 공개 문서에는 같은 버전을 표시하고 `Cache-Control: no-store`를 적용합니다.

POST /api/auth/policy/accept

동일 서버 세션의 Bearer 토큰과 `yms_session` 쿠키로 인증합니다. `application/json` 본문 `policyVersion`은 필수이며 영문자 또는 숫자로 시작하는 1~32자의 ASCII 영문자·숫자·`.`·`_`·`-`를 허용합니다. 현재 버전에 대한 약관과 개인정보 처리방침을 확인하고 동의할 때 제출합니다.

`200 OK` 응답 `data`에 `policyVersion`과 최초 동의 시각 `acceptedAt`(ISO-8601)을 반환합니다. 같은 버전의 요청을 다시 받아도 최초 동의 시각은 유지합니다. 형식 오류는 `400 INVALID_INPUT_VALUE`, 인증 실패는 `401 UNAUTHORIZED_SESSION`, 현재와 다른 버전은 `409 POLICY_VERSION_CHANGED`입니다. 버전 충돌 시 화면은 현재 문서를 다시 보여주고 동의를 받습니다. 정책 조회와 동의 응답에는 `Cache-Control: no-store`를 적용합니다.

---

# 4. Workspace 및 Invitation API

## 4.1. Workspace 목록 조회

GET /api/workspaces

현재 사용자가 활성 멤버인 제작팀을 조회합니다. Query와 요청 본문은 없습니다.

`200 OK`의 `data`는 `workspaceId` 오름차순 배열입니다. 참여 제작팀이 없으면 빈 배열을 반환합니다.

| 필드 | 타입 | 값 |
| --- | --- | --- |
| `workspaceId` | Number | 양의 정수 |
| `name` | String | 제작팀 이름 |
| `myRole` | String | `OWNER`, `ADMIN`, `MEMBER` |
| `activeProjectCount` | Number | 해당 제작팀에서 본인이 활성 참여 중인 프로젝트 중 보관·논리 삭제되지 않았고 상태가 `PLANNING`, `EDITING`, `REVIEW`인 건수 |

## 4.2. Workspace 생성

POST /api/workspaces

인증 사용자가 호출합니다. 요청은 `application/json`입니다. `name`은 필수 문자열이며 앞뒤 공백을 제거한 후 1~100자입니다. `description`은 생략 또는 null이 가능한 문자열이며 앞뒤 공백을 제거한 후 최대 500자입니다. 생략, null 또는 빈 문자열은 설명 없이 저장합니다. 필드 제약 위반은 `400 INVALID_INPUT_VALUE`를 반환합니다.

~~~json
{
  "name": "YMS Media Team",
  "description": "영상 제작 운영팀"
}
~~~

제작팀과 생성자의 활성 `OWNER` 멤버십을 한 트랜잭션에서 저장합니다.

`201 Created`의 `data`는 [4.1의 목록 항목](#41-workspace-목록-조회)과 같은 객체입니다. `myRole`은 `OWNER`, `activeProjectCount`는 `0`입니다.

## 4.3. Workspace 상세 조회

GET /api/workspaces/{workspaceId}

해당 제작팀의 활성 멤버가 호출합니다. Query와 요청 본문은 없습니다. `200 OK`의 `data`는 [4.1의 목록 항목](#41-workspace-목록-조회)에 `description`(문자열 또는 null)과 `myWorkspaceMemberId`(인증 사용자의 활성 제작팀 멤버십 ID, 양의 정수)를 추가한 객체입니다. 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

## 4.4. Workspace 수정

PATCH /api/workspaces/{workspaceId}

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청은 `application/json`이고 `name`과 `description` 중 1개 이상을 포함합니다. 값의 형식과 길이는 [4.2의 생성 규칙](#42-workspace-생성)을 따릅니다. 생략한 필드는 유지하고 `description`의 null과 공백은 설명을 지웁니다. `name`에는 null을 허용하지 않습니다.

`200 OK`의 `data`는 수정한 [4.3 제작팀 상세](#43-workspace-상세-조회)입니다. 빈 요청 또는 입력 제약 위반은 `400 INVALID_INPUT_VALUE`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`을 반환합니다.

## 4.5. Workspace 멤버 목록

GET /api/workspaces/{workspaceId}/members

해당 제작팀의 ACTIVE OWNER·ADMIN이 조회합니다. ACTIVE MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

Query:

- `status`: ACTIVE / LEFT / REMOVED / ALL, 기본 ACTIVE
- `keyword`: 앞뒤 공백 제거 후 이름 또는 이메일에 대소문자 구분 없이 부분 일치
- `professionalRole`: ALL / CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER, 기본 ALL
- `workspaceRole`: ALL / OWNER / ADMIN / MEMBER, 기본 ALL
- `workspaceMemberId`: 양의 정수. 현재 제작팀에서 해당 ID와 일치하는 멤버만 조회
- `page`: 양의 정수, 기본 1
- `size`: 1~100의 정수, 기본 20

여러 검색 조건은 AND로 결합하고 `professionalRole`은 사용자의 활성 전문 역할 중 하나라도 일치하면 포함합니다. 허용되지 않은 필터 값은 `400 INVALID_FILTER_OPTION`을 반환합니다.

`workspaceMemberId`에 존재하지 않거나 다른 제작팀에 속한 ID를 전달하면 일치 항목이 없는 결과를 반환합니다. `workspaceMemberId` 오름차순으로 정렬한 뒤 페이징합니다.

`200 OK`의 `data`는 `items` 배열과 정수 `totalCount`, `page`, `size`를 반환합니다. `totalCount`는 접근 범위와 모든 필터를 적용한 전체 건수입니다. `size`는 적용한 페이지 크기입니다. 마지막 페이지를 넘는 요청은 마지막 페이지로 보정하고, 결과가 없으면 `items=[]`, `totalCount=0`, `page=1`을 반환합니다.

마지막 활성 OWNER 확인에는 관리 화면의 필터와 독립적으로 `status=ACTIVE&workspaceRole=OWNER&page=1&size=1`을 요청해 `totalCount`를 사용합니다. 정산의 작업자 선택에는 `status=ALL`로 조회하며 선택한 ID를 복원할 때에는 `workspaceMemberId`를 함께 전달합니다.

`items`의 멤버 항목은 아래 필드를 반환합니다.

| 필드 | 타입 | 값 |
| --- | --- | --- |
| `workspaceMemberId`, `userId` | Number | 양의 정수 |
| `name`, `email` | String | 사용자 이름과 이메일 |
| `professionalRoles` | String 배열 | 사용자의 활성 전문 역할. 없으면 `[]` |
| `workspaceRole` | String | `OWNER`, `ADMIN`, `MEMBER` |
| `status` | String | `ACTIVE`, `LEFT`, `REMOVED` |
| `joinedAt` | String | 최초 참여 시각, ISO 8601 |
| `leftAt` | String 또는 null | 탈퇴·제외 시각, ISO 8601. 활성 멤버는 null |
| `ownedProjectCount` | Number | 논리 삭제되지 않은 소유 Project 수. 보관 Project 포함 |

## 4.5.1. Workspace 멤버 제외·탈퇴 영향 조회

GET /api/workspaces/{workspaceId}/members/{workspaceMemberId}/departure-impact

제작팀 멤버 제외 또는 본인 탈퇴 확인 화면에서 필요한 차단 사유와 영향을 지연 조회합니다. 대상 본인 또는 해당 멤버를 제외할 수 있는 Workspace OWNER·ADMIN만 호출할 수 있습니다.

응답 예:

~~~json
{
  "success": true,
  "data": {
    "workspaceMemberId": 104,
    "isLastActiveOwner": false,
    "ownedProjects": [
      {
        "projectId": 14,
        "title": "10월 편집 비하인드",
        "status": "EDITING",
        "archived": false,
        "transferableMemberCount": 1
      }
    ],
    "activeProjectParticipationCount": 3,
    "incompleteAssignedTaskCount": 5
  }
}
~~~

`ownedProjects`에는 논리 삭제되지 않은 Project만 포함하고 보관 Project도 반환합니다. `transferableMemberCount`는 대상 멤버 자신을 제외한 같은 Project의 ACTIVE EDIT 멤버 수입니다. 참여 종료 수와 미완료 Task 수는 확인 안내용 파생 값이며 별도 저장하지 않습니다.

`incompleteAssignedTaskCount`의 집계 조건은 [제작팀 멤버 DB 정책](데이터베이스%20설계%20및%20ERD.md#52-workspace_members)을 따릅니다.

화면은 `isLastActiveOwner`와 `ownedProjects`를 함께 평가하여 차단 사유가 여러 개이면 한 번에 표시합니다. 이 조회 결과는 작업 가능성을 예약하지 않으며 최종 제외·탈퇴 API가 최신 상태를 다시 검증합니다.

## 4.6. Workspace 멤버 권한 변경

PATCH /api/workspaces/{workspaceId}/members/{workspaceMemberId}

요청은 `application/json`입니다. `workspaceRole`은 필수 문자열이며 `OWNER`, `ADMIN`, `MEMBER`를 허용합니다.

~~~json
{
  "workspaceRole": "ADMIN"
}
~~~

`200 OK`의 `data`는 변경한 [4.5 멤버 항목](#45-workspace-멤버-목록)입니다.

- `400 INVALID_INPUT_VALUE`: 필수값 누락 또는 허용되지 않은 권한
- `403 FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT`: 활성 OWNER가 아님
- `404 WORKSPACE_MEMBER_NOT_FOUND`: 해당 제작팀에 활성 대상 멤버가 없음
- `409 LAST_OWNER_REQUIRED`: 마지막 활성 OWNER를 강등하려는 요청

OWNER만 ACTIVE 멤버의 Workspace Role을 변경할 수 있습니다. OWNER 승격을 포함해 복수 OWNER를 허용하지만 마지막 ACTIVE OWNER를 MEMBER 또는 ADMIN으로 내릴 수 없습니다.

OWNER는 다른 ACTIVE OWNER가 있을 때만 자신의 권한을 ADMIN 또는 MEMBER로 낮출 수 있습니다. 현재 사용자가 MEMBER로 변경된 이후 관리 API와 SCR-04 접근은 403으로 처리합니다.

SCR-04는 마지막 OWNER에게 불필요한 이메일 확인 절차를 요구하지 않도록 기존 4.5 멤버 목록 API를 `status=ACTIVE&workspaceRole=OWNER` 조건으로 호출해 사전 확인합니다. 별도 사전 검증 API는 추가하지 않으며, 조회와 변경 사이의 경합에 대비해 이 PATCH 요청이 `LAST_OWNER_REQUIRED`를 최종 검증합니다.

## 4.7. Workspace 멤버 제외

DELETE /api/workspaces/{workspaceId}/members/{workspaceMemberId}

요청 본문은 없습니다. 제외에 성공하면 대상의 상태를 `REMOVED`로 변경하고 `200 OK`의 `data`에 변경한 [4.5 멤버 항목](#45-workspace-멤버-목록)을 반환합니다.

권한 규칙:

- OWNER: 자기 자신을 제외할 수 없고 마지막 ACTIVE OWNER를 제외할 수 없으며, 그 외 ACTIVE 멤버를 제외할 수 있음
- ADMIN: 일반 MEMBER만 제외할 수 있음
- MEMBER: 제외 API 사용 불가

요청자에게 제외 권한이 없거나 자기 자신을 대상으로 지정하면 `403 FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT`를 반환합니다. 해당 제작팀에 활성 대상 멤버가 없으면 `404 WORKSPACE_MEMBER_NOT_FOUND`, 마지막 활성 OWNER를 제외하려 하면 `409 LAST_OWNER_REQUIRED`를 반환합니다. 자기 자신이 제작팀을 나가는 동작은 4.7.1의 전용 API를 사용합니다.

대상 멤버가 논리 삭제되지 않은 Project를 하나라도 소유하면 `409 PROJECT_OWNERSHIP_TRANSFER_REQUIRED`를 반환합니다. 보관 Project도 포함하고 논리 삭제 Project는 제외합니다. 화면의 `ownedProjectCount`는 위험 확인 전 사전 안내에 사용하지만 최종 판단은 이 요청의 서버 검증을 기준으로 합니다.

제외가 가능하면 Workspace Member를 REMOVED로 변경하면서 대상 멤버의 ACTIVE Project Member를 같은 트랜잭션에서 비활성화하고 참여 종료 시각을 기록합니다. [멤버와 소유 Project의 공통 잠금 규칙](#project-member-변경-api-공통-동시성-규칙)에 따라 프로젝트 생성·소유권 이전과 직렬화합니다.

## 4.7.1. 현재 사용자 Workspace 탈퇴

DELETE /api/workspaces/{workspaceId}/members/me

현재 인증 사용자의 ACTIVE Workspace Member를 LEFT로 변경합니다. 화면의 제작팀 이름 재입력은 오조작을 줄이는 확인 절차이며, API는 인증 사용자와 Workspace Member의 일치 여부를 기준으로 대상을 결정합니다.

최종 처리 전에 [멤버와 소유 Project의 공통 잠금 규칙](#project-member-변경-api-공통-동시성-규칙)에 따라 같은 트랜잭션에서 다음 조건을 다시 검증합니다.

- 현재 사용자가 해당 Workspace의 ACTIVE 멤버인지
- 마지막 ACTIVE OWNER가 아닌지
- 논리 삭제되지 않은 소유 Project가 없는지

주요 오류:

- LAST_OWNER_REQUIRED → 409
- PROJECT_OWNERSHIP_TRANSFER_REQUIRED → 409
- WORKSPACE_MEMBER_NOT_FOUND → 404

탈퇴가 가능하면 Workspace Member를 LEFT로 변경하고 `leftAt`을 기록합니다. 대상 멤버의 ACTIVE Project Member를 같은 트랜잭션에서 비활성화하며 각 Project Member에 LEFT·`WORKSPACE_MEMBERSHIP` 이력을 추가합니다. 재초대 후 수락해도 이전 Project 소유권과 Project Member 상태를 자동 복구하지 않습니다.

`200 OK`의 `data`는 상태가 `LEFT`로 변경된 [4.5 멤버 항목](#45-workspace-멤버-목록)입니다. 응답 성공 후 클라이언트는 탈퇴 대상이 현재 선택한 Workspace이면 해당 탭의 선택을 해제하고 SCR-03에 머뭅니다. 다른 Workspace가 현재 선택되어 있으면 선택 상태를 유지합니다. 같은 Workspace를 사용하는 다른 탭에는 접근 상실을 전파합니다.

영향 응답의 Project 링크가 현재 선택하지 않은 Workspace를 가리키면 클라이언트는 자동 이동하지 않습니다. 사용자가 대상 Workspace 이름이 표시된 전환 동작을 선택한 경우에만 현재 탭의 Workspace를 변경한 뒤 Project Route로 이동합니다. 뒤로가기로 SCR-03에 복귀해도 이전 Workspace를 자동 복원하지 않으며 일반 Workspace 선택과 마찬가지로 다른 탭에는 전환을 전파하지 않습니다.

## 4.8. 내 Workspace 초대 목록

GET /api/workspace-invitations

현재 인증 사용자의 `userId` 또는 정규화된 이메일과 연결된 수신 초대를 조회합니다.

Query:

| 필드 | 필수 | 설명 |
| --- | --- | --- |
| status | N | PENDING / ACCEPTED / REJECTED / CANCELLED / ALL, 기본 PENDING |

`status=PENDING`은 만료되지 않은 대기 초대만 반환합니다. `status=ALL`은 인증 사용자의 모든 수신 초대를 반환하며, 만료된 대기 초대에도 저장된 `status=PENDING`과 `expiresAt`을 제공합니다.
결과는 `sentAt` 내림차순으로 정렬합니다.

응답 예:

~~~json
{
  "success": true,
  "data": [
    {
      "invitationId": 41,
      "workspaceId": 7,
      "workspaceName": "Game Channel Studio",
      "inviterName": "박관리자",
      "status": "PENDING",
      "sentAt": "2026-10-01T14:30:00+09:00",
      "expiresAt": "2026-10-08T14:30:00+09:00"
    }
  ]
}
~~~

SCR-03은 `status=PENDING`으로 호출하며, 가입 전에 생성된 초대도 로그인 사용자의 확인된 이메일과 일치하면 반환합니다.

## 4.9. Workspace 발송 초대 목록

GET /api/workspaces/{workspaceId}/invitations

해당 제작팀의 활성 OWNER·ADMIN이 조회합니다. 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

Query:

- `status`: PENDING / ACCEPTED / REJECTED / CANCELLED / EXPIRED / ALL, 기본 PENDING
- `keyword`: 앞뒤 공백 제거 후 초대 이메일에 대소문자 구분 없이 부분 일치
- `page`, `size`: [4.5 페이지 규칙](#45-workspace-멤버-목록)과 동일

`PENDING`은 현재 시각 기준으로 만료되지 않은 초대만 반환합니다. `EXPIRED`는 `status=PENDING AND expiresAt <= now`인 초대를 조회하는 필터입니다. 결과는 `sentAt` 내림차순, 동률일 때 `invitationId` 내림차순으로 정렬합니다. 허용되지 않은 필터 값은 `400 INVALID_FILTER_OPTION`을 반환합니다.

`200 OK`의 `data`는 [4.5 페이지 응답](#45-workspace-멤버-목록)과 같은 구조입니다. `items`의 각 항목은 [4.10 초대 생성 응답](#410-workspace-초대-생성)의 `data`와 같은 필드를 반환합니다. `status`는 `PENDING`, `ACCEPTED`, `REJECTED`, `CANCELLED` 중 저장한 값이며, `respondedAt`은 처리 시각(ISO 8601) 또는 null입니다.

## 4.10. Workspace 초대 생성

POST /api/workspaces/{workspaceId}/invitations

권한은 Workspace OWNER 또는 ADMIN입니다. 요청은 `application/json`이며 `email` (필수 문자열, [3.1의 이메일 형식](#31-회원가입))을 포함합니다.

~~~json
{
  "email": "editor@example.com"
}
~~~

등록된 주소는 초대와 `WORKSPACE_INVITATION` 인앱 알림을 함께 저장하고 [실시간 알림 계약](#65-글로벌-실시간-알림)을 적용합니다. 미등록 주소는 초대가 커밋된 뒤 [배포 설계의 발신 계정](배포%20설계.md#https와-경로-처리)으로 메일 발송을 한 번 시도합니다. 메일에는 제작팀 이름, 만료 시각, 공개 HTTPS 주소의 `/workspaces?invitationId={invitationId}` 링크와 같은 이메일로 가입하라는 안내를 담습니다.

초대 요청에는 Workspace Role을 포함하지 않으며 수락 시 항상 MEMBER로 참여합니다. ACTIVE 멤버는 초대할 수 없지만 LEFT 또는 REMOVED 멤버는 다시 초대할 수 있습니다. 재참여 수락 시 기존 Workspace Member 행을 ACTIVE로 복구하고 Workspace Role을 MEMBER로 초기화합니다.

재전송 전용 API는 제공하지 않습니다. 기존 유효한 PENDING 초대가 없을 때 같은 생성 API로 새 초대를 발송합니다.

유효한 요청에 발신 계정당 최근 1시간 20건, 정규화한 수신 이메일당 최근 24시간 3건의 생성 한도를 적용합니다. 두 한도 모두 제작팀 경계를 넘어서 인앱·메일 초대를 합산합니다. 커밋된 초대는 이후 취소·거절 또는 SMTP 실패 여부와 관계없이 집계합니다. 검증에서 거부되거나 저장이 롤백된 요청은 집계에서 제외합니다. 새 초대의 유효기간, 집계와 동시 생성은 [초대 DB 계약](데이터베이스%20설계%20및%20ERD.md#53-workspace_invitations)을 따릅니다.

초대를 생성할 수 있는 요청은 수신 주소의 가입 여부에 관계없이 [공용 SMTP 발송 예산](인증%20설계.md#공용-smtp-발송-예산)도 예약합니다. 초대 한도나 공용 발송 예산에 도달하면 초대와 알림을 만들기 전에 `429 WORKSPACE_INVITATION_RATE_LIMITED`를 반환합니다. `Retry-After`는 해당 요청에 적용되는 모든 한도가 풀릴 때까지 남은 시간을 초 단위로 올림한 양의 정수입니다. 응답은 공통 오류 Envelope를 사용하고 한도 종류와 타 제작팀의 집계 내역은 생략합니다.

`201 Created` 응답은 `application/json`이며 `success: true`, 필수 문자열 `message`와 다음 `data`를 반환합니다.

| 필드 | 타입 | 값 |
| --- | --- | --- |
| invitationId | Number | 생성한 초대 ID |
| workspaceId | Number | 제작팀 ID |
| email | String | 정규화한 초대 이메일 |
| inviterName | String | 초대한 사용자 이름 |
| status | String | PENDING |
| sentAt | String | 초대 생성 시각, ISO-8601 |
| expiresAt | String | 초대 만료 시각, ISO-8601 |
| respondedAt | Null | null |

정상 처리의 `message`는 `멤버 초대를 생성했습니다.`입니다. SMTP 접수 실패·시간 초과 시 초대는 유효하며 `message`는 `초대를 생성했습니다. 메일 발송을 확인할 수 없습니다. 다시 보내려면 기존 초대를 취소하고 새 초대를 생성해 주세요.`입니다.

- INVALID_INPUT_VALUE → 400
- FORBIDDEN_WORKSPACE_ADMIN → 403
- ALREADY_WORKSPACE_MEMBER → 409
- PENDING_INVITATION_EXISTS → 409
- WORKSPACE_INVITATION_RATE_LIMITED → 429
- SERVICE_UNAVAILABLE → 503 (초대 저장을 접수할 수 없는 서비스 장애)

## 4.11. Workspace 초대 수락 / 거절

POST /api/workspace-invitations/{invitationId}/accept

POST /api/workspace-invitations/{invitationId}/reject

현재 인증 사용자가 수신한 PENDING 상태의 유효한 초대만 처리할 수 있습니다.

초대 수락 시 ACTIVE 멤버가 새로 중복 생성되지 않도록 다시 검증합니다. 기존 Workspace Member가 LEFT 또는 REMOVED 상태라면 새 행을 만들지 않고 ACTIVE로 복구하며 Workspace Role은 MEMBER로 설정합니다. 이전에 이전된 Project 소유권과 비활성 Project Member는 자동 복구하지 않습니다.

수락 응답 예:

~~~json
{
  "success": true,
  "message": "Workspace 초대를 수락했습니다.",
  "data": {
    "invitationId": 41,
    "status": "ACCEPTED",
    "workspace": {
      "workspaceId": 7,
      "name": "Game Channel Studio",
      "myRole": "MEMBER",
      "activeProjectCount": 0
    }
  }
}
~~~

거절 응답 예:

~~~json
{
  "success": true,
  "message": "Workspace 초대를 거절했습니다.",
  "data": {
    "invitationId": 41,
    "status": "REJECTED"
  }
}
~~~

주요 오류:

- WORKSPACE_INVITATION_NOT_FOUND → 404
- FORBIDDEN_WORKSPACE_INVITATION → 403
- WORKSPACE_INVITATION_NOT_PENDING → 409
- WORKSPACE_INVITATION_EXPIRED → 409
- ALREADY_WORKSPACE_MEMBER → 409

수락·거절·취소는 [초대 처리 잠금 규칙](데이터베이스%20설계%20및%20ERD.md#53-workspace_invitations)을 사용합니다. 잠금 후 현재 수신자 또는 취소 권한을 확인하고 `PENDING` 상태와 만료를 검증합니다. 먼저 커밋된 요청만 상태를 변경합니다. 이미 처리한 초대에는 `409 WORKSPACE_INVITATION_NOT_PENDING`, 만료된 `PENDING` 초대에는 `409 WORKSPACE_INVITATION_EXPIRED`를 반환합니다. 수락이 성공할 때만 ACTIVE 멤버십 생성 또는 복구와 `ACCEPTED` 전이를 함께 커밋합니다.

## 4.12. Workspace 초대 취소

DELETE /api/workspace-invitations/{invitationId}

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청 본문은 없습니다. 유효한 `PENDING` 초대를 `CANCELLED`로 변경하고, `200 OK`의 `data`에 변경된 [4.9 발송 초대 항목](#49-workspace-발송-초대-목록)을 반환합니다.

해당 제작팀에 초대가 없으면 `404 WORKSPACE_INVITATION_NOT_FOUND`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`을 반환합니다. 처리 경합과 만료 오류는 [4.11의 공통 전이 계약](#411-workspace-초대-수락--거절)을 따릅니다.

---

# 5. Channel 및 Task Type API

## 5.1. Channel 목록

GET /api/workspaces/{workspaceId}/channels

해당 제작팀의 활성 멤버가 조회합니다. `activeOnly`는 Boolean 쿼리(`true` 기본, `false`면 비활성 포함)이며, `keyword`는 앞뒤 공백 제거 후 채널명에 대소문자 구분 없이 부분 일치시키는 문자열입니다. 두 조건은 AND로 결합합니다. 잘못된 쿼리 값은 `400 INVALID_FILTER_OPTION`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

관리 화면은 `activeOnly=false`, Project 생성과 일반 선택 UI는 기본값 `true`로 조회합니다.

`200 OK`의 `data`는 `channelId` 오름차순 배열입니다. 대상이 없으면 `[]`를 반환합니다.

| 필드 | 타입 | 값 |
| --- | --- | --- |
| `channelId` | Number | 양의 정수 |
| `name` | String | 채널 이름 |
| `youtubeChannelId`, `youtubeChannelUrl`, `description` | String 또는 null | 저장한 선택 정보 |
| `integrationStatus` | String | `MANUAL`, `CONNECTED`, `DISCONNECTED`, `ERROR` |
| `active` | Boolean | 활성 여부 |

`MANUAL`은 수동 등록, `CONNECTED`는 연결 검증 완료, `DISCONNECTED`는 연결 해제, `ERROR`는 연동 오류 상태입니다.

## 5.2. Channel 생성

POST /api/workspaces/{workspaceId}/channels

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청은 `application/json`이며 모든 문자열의 앞뒤 공백을 제거합니다.

~~~json
{
  "name": "테크 리뷰",
  "youtubeChannelId": "UCxxxxxxxx",
  "youtubeChannelUrl": "https://youtube.com/@example",
  "description": "메인 테크 채널"
}
~~~

| 필드 | 타입 | 제약 |
| --- | --- | --- |
| `name` | String | 필수, 1~150자 |
| `youtubeChannelId` | String 또는 null | 선택, `[A-Za-z0-9_-]{1,64}` |
| `youtubeChannelUrl` | String 또는 null | 선택, 최대 255자 |
| `description` | String 또는 null | 선택, 최대 500자 |

선택 정보 3개는 생략·null·빈 문자열을 null로 저장합니다. `youtubeChannelId`는 대소문자를 보존해 반환하며 저장과 중복 검사에 같은 비교 규칙을 적용합니다. 이름으로만 생성할 수 있으며 초기 값은 `active=true`, `integrationStatus=MANUAL`입니다.

`201 Created`의 `data`는 [5.1 채널 항목](#51-channel-목록)입니다. 입력 제약 위반은 `400 INVALID_INPUT_VALUE`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 같은 제작팀에 동일한 비어 있지 않은 YouTube 채널 ID가 있으면 `409 DUPLICATE_YOUTUBE_CHANNEL_ID`를 반환합니다.

## 5.3. Channel 수정 / 비활성화 / 재활성화

PATCH /api/workspaces/{workspaceId}/channels/{channelId}

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청은 `application/json`이며 [5.2의 등록 필드](#52-channel-생성)와 `active`(Boolean, null 불가) 중 1개 이상을 포함합니다. 생략 필드는 기존 값을 유지하고, 포함한 필드에는 5.2와 같은 형식·정규화 규칙을 적용합니다.

`active=true`로 다시 활성화할 수 있습니다. 일반 정보 수정은 `integrationStatus`를 유지합니다. `200 OK`의 `data`는 수정한 [5.1 채널 항목](#51-channel-목록)입니다. 현재 제작팀에 해당 채널이 없으면 `404 CHANNEL_NOT_FOUND`, 나머지 오류는 5.2를 따릅니다.

## 5.4. Channel 삭제

DELETE /api/workspaces/{workspaceId}/channels/{channelId}

해당 제작팀의 활성 OWNER·ADMIN이 호출하며 요청 본문은 없습니다. 서버는 Project, YouTubePublication, Channel 직접 귀속 Expense·Revenue의 참조를 확인하고, 연결 이력이 없을 때 물리 삭제합니다. `200 OK`의 `data`는 `{ "channelId": <삭제된 ID> }`입니다. 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 해당 제작팀에 채널이 없으면 `404 CHANNEL_NOT_FOUND`를 반환합니다.

기존 Project나 업무 데이터에서 사용 중이면 삭제하지 않고 `409 CHANNEL_IN_USE`를 반환합니다. 화면은 삭제 불가 사유와 함께 더 이상 새 Project에서 사용하지 않으려면 비활성화하도록 안내합니다. 연결 여부 확인과 삭제는 하나의 트랜잭션에서 처리하고, 데이터베이스 외래 키도 참조 중 삭제를 제한합니다.

## 5.5. Task Type 목록

GET /api/workspaces/{workspaceId}/task-types

해당 제작팀의 활성 멤버가 조회합니다. `activeOnly`는 Boolean 쿼리(`true` 기본, `false`면 비활성 포함)입니다. 관리 화면과 기존 작업 필터에는 `false`, 신규 작업의 종류 선택에는 `true`를 사용합니다.

`200 OK`의 `data`는 `taskTypeId` 오름차순 배열입니다. 항목은 `taskTypeId`(양의 정수), `name`(문자열), `active`(Boolean)를 반환하고, 대상이 없으면 `[]`입니다. 잘못된 쿼리 값은 `400 INVALID_FILTER_OPTION`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

## 5.6. Task Type 생성

POST /api/workspaces/{workspaceId}/task-types

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청은 `application/json`이며 필수 문자열 `name`은 앞뒤 공백 제거 후 1~100자입니다.

~~~json
{
  "name": "자막"
}
~~~

`201 Created`의 `data`는 `active=true`인 [5.5 작업 종류 항목](#55-task-type-목록)입니다. 이름을 비교할 때 앞뒤 공백과 영문 대소문자를 무시합니다. 동일 제작팀에 중복 이름이 있을 때 대상이 활성 상태면 `409 TASK_TYPE_NAME_DUPLICATED`, 비활성 상태면 `409 INACTIVE_TASK_TYPE_NAME_DUPLICATED`와 기존 항목 재활성화 안내를 반환합니다. 필드 오류는 `400 INVALID_INPUT_VALUE`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`입니다.

## 5.7. Task Type 수정 / 비활성화 / 재활성화

PATCH /api/workspaces/{workspaceId}/task-types/{taskTypeId}

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 요청은 `application/json`이며 `name`(5.6과 같은 형식)과 `active`(Boolean) 중 1개 이상을 포함합니다. 생략 필드는 유지하고 명시적 null은 `400 INVALID_INPUT_VALUE`로 거부합니다. 기본 제공 및 사용자 정의 작업 종류에 같은 규칙을 적용합니다. 비활성 작업 종류는 기존 작업에 유지하며 신규 작업의 선택 후보에서 제외합니다.

`200 OK`의 `data`는 수정된 [5.5 작업 종류 항목](#55-task-type-목록)입니다. 이름 중복 비교에서 자신을 제외하며 다른 항목과 중복되면 `409 TASK_TYPE_NAME_DUPLICATED`입니다. 해당 제작팀에 항목이 없으면 `404 TASK_TYPE_NOT_FOUND`이며 입력·권한 오류는 5.6을 따릅니다.

## 5.8. Task Type 삭제

DELETE /api/workspaces/{workspaceId}/task-types/{taskTypeId}

해당 제작팀의 활성 OWNER·ADMIN이 호출하며 요청 본문은 없습니다. 기본 제공 및 사용자 정의 작업 종류에 같은 규칙을 적용합니다. 논리 삭제된 작업을 포함한 `project_tasks` 참조가 없을 때만 물리 삭제합니다. `200 OK`의 `data`는 `{ "taskTypeId": <삭제된 ID> }`입니다. 해당 제작팀에 항목이 없으면 `404 TASK_TYPE_NOT_FOUND`이며 권한 오류는 5.6을 따릅니다.

기존 작업에서 사용 중이면 삭제하지 않고 `409 TASK_TYPE_IN_USE`를 반환합니다. 화면은 삭제 불가 사유와 함께 더 이상 새 작업에서 사용하지 않으려면 비활성화하도록 안내합니다. 사용 여부 확인과 삭제는 동시 요청으로 참조가 생기는 상황을 막을 수 있도록 하나의 트랜잭션에서 처리하고, 데이터베이스 외래 키도 참조 중 삭제를 제한합니다.

---

# 6. Dashboard 및 Notification API

## 6.1. Dashboard 요약 카드 조회

GET /api/workspaces/{workspaceId}/dashboard/summary

해당 제작팀의 활성 멤버가 호출합니다. OWNER·ADMIN은 제작팀 전체, MEMBER는 자신이 참여한 Project와 접근 가능한 Task만 집계합니다. 모든 카드에서 보관·논리 삭제 Project와 논리 삭제 Task를 제외합니다. 사용자 식별자와 권한은 인증 세션과 제작팀 멤버십에서 결정합니다. Query와 요청 본문은 없습니다.

`200 OK`의 `data`는 아래 필드를 모두 반환합니다. 각 값은 음이 아닌 정수이며 집계 대상이 없으면 `0`입니다.

| 필드 | 집계 기준 |
| --- | --- |
| `progressProjectCount` | 상태가 `PLANNING`, `EDITING`, `REVIEW`인 Project 수 |
| `myDueTaskCount` | 현재 사용자에게 배정됐고 `endDate`가 설정된 미완료 Task 수. 마감이 지난 Task를 포함 |
| `reviewTaskCount` | 상태가 `REVIEW`인 Task 수 |
| `dueSoonTaskCount` | `Asia/Seoul` 기준 오늘부터 3일 후까지 `endDate`가 있는 미완료 Task 수. 양 끝 날짜를 포함 |

`COMPLETED` 외 Task 상태를 미완료로 집계합니다.

응답:

~~~json
{
  "success": true,
  "data": {
    "progressProjectCount": 8,
    "myDueTaskCount": 3,
    "reviewTaskCount": 2,
    "dueSoonTaskCount": 1
  }
}
~~~

## 6.1.1. Dashboard 운영 현황 조회

GET /api/workspaces/{workspaceId}/dashboard/operations

해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 경로의 `workspaceId`는 양의 정수입니다. Query와 요청 본문은 없습니다. 인증 누락·만료는 `401 UNAUTHORIZED_SESSION`, 유효하지 않은 `workspaceId`는 `400 INVALID_INPUT_VALUE`, 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`을 반환합니다. [#74](https://github.com/heebaek200/yms-project/issues/74)

현재 제작팀의 보관·논리 삭제 Project와 논리 삭제 Task를 제외합니다. `200 OK`의 `data`에 다음 배열을 모두 반환합니다. 식별자는 양의 정수, 건수는 음이 아닌 정수이며 `progressPercent` 외 필드는 null을 허용하지 않습니다.

| 배열 | 항목 필드 및 집계 기준 |
| --- | --- |
| `statusDistribution` | `status`와 `count`(해당 상태의 Project 수). `PLANNING`, `EDITING`, `REVIEW`, `UPLOADED`, `CANCELLED` 순으로 각 상태를 한 번씩 포함하며 대상이 없으면 `count`는 `0` |
| `projectProgress` | `projectId`, `title`(문자열), `status`, `completedTaskCount`(`COMPLETED` Task 수), `totalTaskCount`(전체 Task 수), `progressPercent`(완료 수 ÷ 전체 수 × 100, 소수점 둘째 자리까지 반올림한 JSON 숫자). 전체 Task가 0건이면 `progressPercent`는 `null`. Project 수정 시각 내림차순, 동률이면 `projectId` 내림차순 |
| `workerLoad` | `workspaceMemberId`, `name`(담당 사용자 이름), `assignedTaskCount`(미완료 배정 수), `inProgressTaskCount`(그중 `PROGRESS`인 Task 수). 배정된 Project Member의 Workspace Member별로 합산하고 미완료 배정이 있는 담당자만 반환. `assignedTaskCount` 내림차순, 동률이면 `workspaceMemberId` 오름차순 |

담당 자격이 바뀐 Task도 담당자를 재지정하기 전까지 현재 배정에 집계합니다. 대상 프로젝트 또는 미완료 배정이 없으면 해당하는 `projectProgress` 또는 `workerLoad`가 빈 배열입니다.

~~~json
{
  "success": true,
  "data": {
    "statusDistribution": [
      { "status": "PLANNING", "count": 1 },
      { "status": "EDITING", "count": 0 },
      { "status": "REVIEW", "count": 0 },
      { "status": "UPLOADED", "count": 0 },
      { "status": "CANCELLED", "count": 0 }
    ],
    "projectProgress": [
      {
        "projectId": 12,
        "title": "카메라 리뷰",
        "status": "PLANNING",
        "completedTaskCount": 1,
        "totalTaskCount": 3,
        "progressPercent": 33.33
      }
    ],
    "workerLoad": [
      { "workspaceMemberId": 25, "name": "김편집", "assignedTaskCount": 2, "inProgressTaskCount": 1 }
    ]
  }
}
~~~

## 6.2. 스케줄러 조회

GET /api/workspaces/{workspaceId}/dashboard/schedule

Query:

| 필드 | 필수 | 설명 |
| --- | --- | --- |
| `startDate` | Y | `YYYY-MM-DD`, 조회 시작일 포함 |
| `endDate` | Y | `YYYY-MM-DD`, 조회 종료일 포함 |
| `status` | N | `ALL`(기본), `PLANNING`, `EDITING`, `REVIEW`, `UPLOADED`, `CANCELLED` |
| `role` | N | `ALL`(기본), `CREATOR`, `PLANNER`, `WRITER`, `VIDEOGRAPHER`, `EDITOR`, `THUMBNAILER` |
| `mineOnly` | N | Boolean. 기본값은 `false`. `true`이면 현재 사용자에게 배정된 작업만 포함 |
| `channelId` | N | 양의 정수. 지정 채널에 연결된 프로젝트로 제한 |
| `keyword` | N | 최대 50자. 공백을 제거한 후 프로젝트 제목, 작업 종류 이름, 작업 내용, 담당자 이름의 대소문자 무관 부분 일치 |

논리 삭제·보관 Project와 논리 삭제 Task는 제외합니다. `CANCELLED` Project는 `status=CANCELLED`인 경우에만 포함합니다. 전문 역할은 작업 담당자의 활성 전문 역할 중 하나와 일치하면 포함합니다. 날짜 누락·형식 오류·역전은 `400 INVALID_DATE_RANGE`, 다른 쿼리 제약 위반은 `400 INVALID_INPUT_VALUE`를 반환합니다.

사용자 식별자와 제작팀 권한은 인증 세션 및 제작팀 멤버십에서 결정합니다. OWNER와 ADMIN은 현재 제작팀의 관리 가능 일정을 조회하고 MEMBER는 자신이 참여한 Project와 접근 가능한 Task 일정만 조회합니다. `role`과 `mineOnly`는 독립된 조건이며 둘 다 설정하면 권한이 있는 일정 중 두 조건을 모두 만족하는 작업을 반환합니다. Workspace, 권한, 날짜 범위와 모든 필터를 적용한 뒤 `calendarEvents`와 `todayDeadlines`를 같은 기준으로 생성합니다.

`calendarEvents.workerAmount`는 Workspace OWNER·ADMIN과 해당 Project의 Owner·ACTIVE EDIT 참여자 응답에 포함합니다. VIEW 참여자에게는 자신이 담당자인 작업의 금액만 포함하고 다른 작업에서는 필드를 제거합니다. 제작팀 전체 재무 정보와 개인 정산 정보의 기존 접근 권한은 그대로 유지합니다.

`200 OK`의 `data`는 `calendarEvents`와 `todayDeadlines` 배열을 반환하며 대상이 없으면 빈 배열을 사용합니다. 일정 날짜는 [REQ-05-11](요구사항.md#req-05-11-캘린더-기반-일정-조회)에 따라 양쪽 날짜를 채워 반환합니다. 채운 일정과 조회 기간이 하루 이상 겹치는 작업을 포함합니다. `todayDeadlines`는 같은 필터를 통과한 미완료 작업 중 원본 종료일이 `Asia/Seoul` 기준 오늘인 항목이며, `calendarEvents` 항목에서 `startDate`와 `workerAmount`를 제외한 필드를 반환합니다.

응답 예:

~~~json
{
  "success": true,
  "data": {
    "calendarEvents": [
      {
        "taskId": 101,
        "projectId": 12,
        "projectTitle": "카메라 리뷰",
        "taskTypeId": 3,
        "taskTypeName": "종합 편집",
        "workerName": "김편집",
        "startDate": "2026-09-18",
        "endDate": "2026-09-21",
        "workerAmount": "300000.00",
        "taskStatus": "REVIEW"
      }
    ],
    "todayDeadlines": []
  }
}
~~~

## 6.3. 알림 조회

GET /api/notifications

Query:

| 필드 | 타입 | 조건 |
| --- | --- | --- |
| `workspaceId` | 정수 | 선택. 양의 정수. 생략하면 제작팀 미지정 알림을 포함한 전체 알림 |
| `unreadOnly` | Boolean | 선택. 기본 `true`. `false`이면 읽음·미확인 모두 포함 |
| `limit` | 정수 | 선택. 범위 1~100, 기본 20 |
| `beforeTimestamp` | 문자열 | 선택. 시간대 오프셋이 포함된 ISO-8601 알림 시각. `beforeNotificationId`와 함께 지정 |
| `beforeNotificationId` | 정수 | 선택. 마지막으로 받은 알림의 양의 정수 ID. `beforeTimestamp`와 함께 지정 |

커서 필드 중 하나만 지정하거나 Query 제약을 벗어나면 `400 INVALID_INPUT_VALUE`를 반환합니다. 요청 본문은 없습니다.

수신 사용자는 Query Parameter로 받지 않고 인증 세션에서 결정합니다. 응답과 `unreadCount`는 항상 현재 인증 사용자의 알림으로 제한하며, `workspaceId`는 이 범위를 넓히지 않고 자신의 알림을 관련 Workspace 기준으로만 좁힙니다. 수신자 식별자는 서버 내부 소유권 검증에 사용하고 응답에는 노출하지 않습니다.

`notifications`는 `timestamp`, `notificationId` 내림차순입니다. 커서가 있으면 커서보다 이른 시각 또는 같은 시각에서 ID가 작은 항목으로 제한합니다. 다음 페이지는 같은 `workspaceId`와 `unreadOnly` 조건을 유지하고, 이전 응답의 `nextCursor.timestamp`와 `nextCursor.notificationId`를 각각 `beforeTimestamp`, `beforeNotificationId`로 전달합니다.

`200 OK`의 `unreadCount`는 현재 사용자와 선택한 제작팀 범위의 전체 미확인 수이며 `unreadOnly`, 커서와 `limit`을 적용하기 전에 계산합니다. `unreadCount`와 `notifications`는 같은 조회 시점의 값입니다. `notifications`에는 최대 `limit`개를 반환하고, 대상이 없으면 빈 배열을 반환합니다. `nextCursor`는 같은 조회 범위에 더 오래된 항목이 있으면 마지막으로 반환한 알림의 `timestamp`와 `notificationId`를 담은 객체이며, 마지막 페이지와 빈 페이지에서는 `null`입니다.

`NEW_CHAT`은 수신자·제작팀·프로젝트별 최대 `notificationId` 한 건을 선택한 뒤 읽음 필터와 커서를 적용합니다. `chatUnreadCount`는 현재 참여자의 방 미읽음 메시지 수이며 접근할 수 없는 방은 0, 다른 알림 유형은 null입니다. 채팅 알림은 해당 건의 `read_at`이 있거나 `chatUnreadCount`가 0이면 읽음입니다.

`limit=1` 응답 예:

~~~json
{
  "success": true,
  "data": {
    "unreadCount": 2,
    "nextCursor": { "timestamp": "2026-09-21T08:31:00+09:00", "notificationId": 501 },
    "notifications": [
      {
        "notificationId": 501,
        "notificationType": "TASK_UPDATE",
        "workspaceId": 1,
        "projectId": 12,
        "taskId": 111,
        "settlementId": null,
        "workspaceInvitationId": null,
        "projectTitle": "카메라 리뷰",
        "senderName": "김편집",
        "messageSummary": "종합 편집 작업이 검수 요청 상태로 변경되었습니다.",
        "chatUnreadCount": null,
        "timestamp": "2026-09-21T08:31:00+09:00",
        "read": false
      }
    ]
  }
}
~~~

각 알림은 `workspaceId`, `projectId`, `taskId`, `settlementId`, `workspaceInvitationId`를 모두 포함합니다. 대상 ID는 양의 정수 또는 null이며, 사용하지 않는 ID는 null로 반환합니다.

`notificationId`는 양의 정수, `projectTitle`과 `senderName`은 문자열 또는 null, `messageSummary`는 문자열, `timestamp`는 ISO-8601 일시 문자열, `read`는 Boolean입니다.

| notificationType | 유효 대상 ID |
| --- | --- |
| TASK_UPDATE | `workspaceId`, `projectId` 필수. `taskId`는 대상 작업이 있으면 포함하고 없으면 null |
| NEW_CHAT | `workspaceId`, `projectId` 필수 |
| WORKSPACE_INVITATION | `workspaceInvitationId` 필수. `workspaceId`는 null 허용 |
| SETTLEMENT_UPDATE | `workspaceId`, `settlementId` 필수 |

알림 선택, 대상 유효성 확인, 읽음 처리와 화면 이동 순서는 [화면 설계의 공통 알림 Drawer](./화면%20설계.md#공통-알림-drawer)를 따릅니다. 읽음 요청에는 `notificationId`를 사용합니다.

## 6.4. 알림 읽음 처리

PATCH /api/notifications/{notificationId}/read

PATCH /api/notifications/read-all

두 요청에는 본문이 없습니다. 단건 읽음 처리는 양의 정수 `notificationId`가 가리키는 현재 사용자의 알림만 변경합니다. 알림이 없거나 다른 사용자에게 귀속되어 있으면 `404 NOTIFICATION_NOT_FOUND`를 반환합니다.

`read-all`의 선택 Query `workspaceId`는 양의 정수이며 [6.3의 조회 범위](#63-알림-조회)와 동일하게 적용합니다. ID 형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 두 요청 모두 미확인 항목의 `read_at`을 기록하고 기존 읽음 시각을 유지합니다. 대상이 이미 읽혔거나 일괄 처리에 대상이 없는 경우를 포함하여 성공 시 `200 OK`와 `{ "success": true }`를 반환합니다.

## 6.5. 글로벌 실시간 알림

WebSocket / STOMP

구독 주소:

~~~text
/user/queue/notifications
~~~

연결과 구독 확인은 [STOMP 연결과 구독 복구](#100-stomp-연결과-구독-복구)를 따릅니다.

이벤트 예:

~~~json
{
  "success": true,
  "notificationId": 503,
  "notificationType": "NEW_CHAT",
  "workspaceId": 1,
  "projectId": 12,
  "taskId": null,
  "settlementId": null,
  "workspaceInvitationId": null,
  "projectTitle": "카메라 리뷰",
  "senderName": "김편집",
  "messageSummary": "초안 업로드했습니다.",
  "timestamp": "2026-09-21T08:45:10+09:00"
}
~~~

새 알림 이벤트는 [6.3의 알림 객체](#63-알림-조회)에서 `read`, `chatUnreadCount`를 제외하고 `success: true`를 포함합니다.

커밋 후 채팅 읽음 위치가 전진하거나 채팅 알림이 해소되면 해당 사용자에게 `{"success":true,"type":"CHAT_READ"}`, 참여 종료·프로젝트 삭제로 접근이 사라지면 대상 사용자에게 `{"success":true,"type":"CHAT_ACCESS_LOST"}`를 보냅니다. 각 탭은 진행 중인 이전 페이지 조회를 마친 뒤 현재 필터의 펼친 범위와 미확인 수를 다시 조회합니다.

업무 변경으로 생성하는 알림은 해당 업무 데이터와 같은 트랜잭션에 수신자별로 저장합니다. 변경과 알림 저장이 함께 커밋된 후에만 해당 수신자에게 STOMP 이벤트를 전송합니다. 발행 실패로 커밋된 업무나 알림을 롤백하지 않습니다. 연결을 복구하면 [6.3의 첫 페이지](#63-알림-조회)로 알림 목록과 미확인 수를 갱신하고, 대기 이벤트와 조회 결과를 `notificationId`로 중복 제거합니다. 채팅 메시지 누락은 [10.2의 과거 메시지 조회](#102-과거-메시지-조회)로 복구합니다.

---

# 7. ProjectGroup(프로젝트 그룹) API

이 장은 해당 제작팀의 활성 OWNER·ADMIN이 호출합니다. 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 활성 MEMBER는 `403 FORBIDDEN_WORKSPACE_ADMIN`, 경로의 그룹이 해당 제작팀에 없으면 `404 PROJECT_GROUP_NOT_FOUND`를 반환합니다.

## 7.1. ProjectGroup 목록

GET /api/workspaces/{workspaceId}/project-groups

| 선택 Query | 값 |
| --- | --- |
| `status` | `ALL`(기본), `ACTIVE`, `PLANNING`, `COMPLETED`, `CANCELLED` |
| `startDate`, `endDate` | `YYYY-MM-DD`. 생략한 경계는 해당 방향을 제한하지 않음 |
| `keyword` | 앞뒤 공백 제거 후 이름 또는 설명의 대소문자 무관 부분 일치. 빈 값이면 필터 미적용 |
| `page`, `size` | [4.5 페이지 규칙](#45-workspace-멤버-목록)과 동일 |

필터를 AND로 결합합니다. 기간은 하루라도 겹치면 포함하며, 그룹의 시작일 또는 종료일이 null이면 해당 방향의 제한이 없는 기간으로 처리합니다. 날짜 형식 또는 순서 오류는 `400 INVALID_DATE_RANGE`, 상태의 허용값 위반은 `400 INVALID_INPUT_VALUE`입니다.

정렬은 `ACTIVE`, `PLANNING`, `COMPLETED`, `CANCELLED` 순입니다. 같은 상태에서는 `startDate` 내림차순으로 정렬하며, 시작일이 없는 그룹은 생성일을 사용합니다. 생성일은 `Asia/Seoul` 기준이며 정렬 날짜가 같으면 `projectGroupId` 내림차순을 사용합니다.

`200 OK`의 `data`는 [4.5 페이지 응답](#45-workspace-멤버-목록)과 같은 구조입니다. `items`의 각 항목은 아래 필드를 반환합니다. 재무 합계는 [7.3절](#73-projectgroup-상세)과 같은 계산을 사용합니다.

| 필드 | 타입과 값 |
| --- | --- |
| `projectGroupId` | 양의 정수 |
| `name` | 문자열 |
| `description` | 문자열 또는 null |
| `startDate`, `endDate` | 날짜 문자열 또는 null |
| `status` | `PLANNING`, `ACTIVE`, `COMPLETED`, `CANCELLED` |
| `createdAt` | ISO 8601 일시 |
| `projectCount` | 논리 삭제되지 않은 연결 Project 수. 보관 Project 포함 |
| `actualCost`, `actualRevenue`, `profit` | 금액 문자열. 이 목록의 비용과 손익은 [7.3](#73-projectgroup-상세)의 작업자 지급 예정액을 포함한 비용을 사용 |

## 7.2. ProjectGroup 생성

POST /api/workspaces/{workspaceId}/project-groups

요청은 `application/json`입니다.

| 필드 | 타입과 제약 |
| --- | --- |
| `name` | 필수 문자열. 앞뒤 공백 제거 후 1~150자 |
| `description` | 문자열 또는 null. 생략·앞뒤 공백 제거 후 빈 값은 null |
| `startDate`, `endDate` | `YYYY-MM-DD` 날짜 문자열 또는 null. 생략은 null이며 모두 있으면 `startDate ≤ endDate` |
| `projectIds` | 선택한 Project의 양의 정수 ID 배열. 없으면 생략하거나 빈 배열 |
| `expectedProjectVersions` | Project별 버전 확인 배열. 연결 대상이 있으면 필수이며 [8장의 일괄 변경 규칙](#8-project-및-project-member-api)을 적용 |

~~~json
{
  "name": "신제품 카메라 협찬",
  "description": "롱폼 1편 + Shorts 2편",
  "startDate": "2026-09-01",
  "endDate": "2026-09-30",
  "projectIds": [12, 13, 14],
  "expectedProjectVersions": [
    { "projectId": 12, "expectedVersion": 1 },
    { "projectId": 13, "expectedVersion": 0 },
    { "projectId": 14, "expectedVersion": 2 }
  ]
}
~~~

`201 Created`의 `data`는 [7.3의 상세 객체](#73-projectgroup-상세)이며 상태는 `PLANNING`입니다. 연결할 Project에는 [7.5의 대상 검증 규칙](#75-projectgroup에-project-연결)을 적용하고, 모든 대상이 유효할 때 그룹 생성과 연결을 함께 커밋합니다.

요청 제약 위반은 `400 INVALID_INPUT_VALUE`입니다. 같은 제작팀에서 앞뒤 공백과 영문 대소문자를 무시한 이름이 중복되면 `409 DUPLICATE_PROJECT_GROUP_NAME`을 반환합니다.

## 7.3. ProjectGroup 상세

GET /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

Query와 요청 본문은 없습니다. `200 OK`의 `data`는 [7.1 목록 항목](#71-projectgroup-목록)의 필드와 다음 필드를 반환합니다.

| 필드 | 타입과 제약 |
| --- | --- |
| `projects` | 논리 삭제되지 않은 연결 Project의 배열. `projectId` 오름차순 |
| `directExpenses`, `directRevenues` | 현재 그룹 직접 귀속 Expense 및 Revenue의 배열. `ACTIVE`·`VOIDED`를 포함하며 `occurredOn` 내림차순, 동률이면 `entryId` 내림차순 |
| `roi` | 작업자 지급 예정액을 포함한 비용을 분모로 한 ROI. 백분율의 소수점 여섯 자리 문자열이며 분모가 `0.00`이면 null |

`projects`의 항목은 `projectId`, `projectGroupId`(양의 정수), `title`, `channelName`(문자열), `status`(Project 상태), `version`(음이 아닌 정수), `workerAmount`, `directExpenseAmount`, `directRevenueAmount`(금액 문자열)를 반환합니다. 금액에는 삭제되지 않은 Task와 `ACTIVE` 직접 귀속 항목을 반영합니다.

`directExpenses`·`directRevenues`의 항목은 `entryId`(양의 정수), `entryType`([Expense 유형](#122-expense-등록) 또는 [Revenue 유형](#125-revenue-목록--등록--수정--무효화)), `amount`(금액 문자열), `occurredOn`(날짜 문자열), `memo`(문자열 또는 null), `status`(`ACTIVE` 또는 `VOIDED`), `version`(음이 아닌 정수)을 반환합니다. `entryId`, `version`은 해당 항목을 수정하거나 무효 처리할 때 사용합니다. 각 배열의 대상이 없으면 빈 배열입니다. 비용과 수익의 금액은 소수점 둘째 자리까지 반환합니다.

그룹 상세의 비용은 그룹 직접 ACTIVE Expense, 소속 Project의 삭제되지 않은 Task 지급 예정 금액과 Project 직접 ACTIVE Expense를 합산합니다. 실제 수익은 그룹 직접 ACTIVE Revenue와 Project 직접 ACTIVE Revenue를 합산합니다. 연결된 논리 삭제 Project의 유효한 재무 금액은 삭제 당시 그룹에 합산하고 연결 프로젝트 목록·건수에서는 제외합니다. SCR-12의 완료 Task 기준 실제 비용은 [14.1절](#141-project--projectgroup-분석-조회)을 따릅니다.

## 7.4. ProjectGroup 수정

PATCH /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

요청은 `application/json`입니다. `name`, `description`, `startDate`, `endDate`는 [7.2절](#72-projectgroup-생성)과 같은 형식을 사용합니다. `status`는 `PLANNING`, `ACTIVE`, `COMPLETED`, `CANCELLED` 중 하나입니다. 적어도 한 필드를 보내며 생략한 필드는 유지합니다. `description`, `startDate`, `endDate`의 명시적 null은 값을 지웁니다. 반영할 값과 기존 값을 합쳐 기간 순서를 검증합니다.

`COMPLETED`·`CANCELLED`에서도 Expense와 Revenue 등록 및 정정을 허용합니다. 해당 상태에서 새 Project를 연결하려면 그룹을 `ACTIVE`로 변경합니다.

`200 OK`의 `data`는 저장된 [7.3의 상세 객체](#73-projectgroup-상세)입니다. 요청 제약 위반은 `400 INVALID_INPUT_VALUE`, 제작팀 내 이름 중복은 `409 DUPLICATE_PROJECT_GROUP_NAME`입니다.

## 7.5. ProjectGroup에 Project 연결

POST /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects

요청은 `application/json`입니다. [7.2절](#72-projectgroup-생성)과 같은 `projectIds`, `expectedProjectVersions`를 사용하며, `projectIds`는 한 건 이상 필수입니다.

~~~json
{
  "projectIds": [12, 13],
  "expectedProjectVersions": [
    { "projectId": 12, "expectedVersion": 1 },
    { "projectId": 13, "expectedVersion": 0 }
  ]
}
~~~

`200 OK`의 `data`는 연결 결과를 반영한 [7.3의 상세 객체](#73-projectgroup-상세)입니다. 보관 Project도 연결할 수 있습니다. 전체 대상을 검증한 뒤 한 트랜잭션에서 변경합니다.

| 상태 코드와 오류 | 발생 조건 |
| --- | --- |
| `400 INVALID_INPUT_VALUE` | 빈 대상 배열, 중복 ID, 버전 배열 불일치 또는 형식 오류 |
| `404 PROJECT_NOT_FOUND` | 존재하지 않거나 다른 제작팀에 속하거나 논리 삭제된 Project가 포함됨 |
| `409 PROJECT_ALREADY_GROUPED` | 하나 이상의 Project가 이미 그룹에 연결됨 |
| `409 PROJECT_GROUP_CLOSED` | 대상 그룹이 `COMPLETED` 또는 `CANCELLED` |
| `409 PROJECT_VERSION_CONFLICT` | 하나 이상의 Project 버전이 불일치 |

다른 ProjectGroup에 속한 Project의 이동은 Project 수정 API에서 projectGroupId를 변경합니다. 변경 전 사용자 확인을 거치며 Project 직접 비용·수익의 집계 대상도 함께 바뀝니다.

## 7.6. ProjectGroup에서 Project 연결 해제

DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects/{projectId}?expectedVersion=2

요청 본문은 없습니다. Query의 `expectedVersion`은 필수인 음이 아닌 정수입니다. Project 자체와 Project 직접 Expense·Revenue는 유지하고 `projectGroupId`를 null로 변경하며 `version`을 증가시킵니다.

`200 OK`의 `data`는 해제 결과를 반영한 [7.3의 상세 객체](#73-projectgroup-상세)입니다. 보관 Project도 해제할 수 있습니다. Query 제약 위반은 `400 INVALID_INPUT_VALUE`, 해당 그룹에서 해제 가능한 비삭제 Project가 없으면 `404 PROJECT_NOT_FOUND`, 버전이 다르면 `409 PROJECT_VERSION_CONFLICT`를 반환합니다.

## 7.7. ProjectGroup 삭제

DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

Query와 요청 본문은 없습니다. 연결 Project가 없고 직접 Expense·Revenue 이력도 없는 그룹만 삭제합니다. 연결 Project는 보관·논리 삭제된 Project를, 직접 재무 이력은 무효 상태 항목도 포함합니다. 삭제 트랜잭션에서 조건을 다시 확인하며 하나라도 있으면 `409 PROJECT_GROUP_IN_USE`와 함께 `COMPLETED` 또는 `CANCELLED` 상태 변경을 안내합니다.

`200 OK`의 `data.projectGroupId`는 삭제한 그룹의 양의 정수 ID입니다.

---

# 8. Project 및 Project Member API

Project 생성 시 `version`은 0입니다. Project 목록 항목·상세·생성 응답과 갱신된 Project를 담는 성공 응답은 `version`을 음이 아닌 정수로 반환합니다.

Project 수정·보관·보관 해제·논리 삭제·소유권 이전과 ProjectGroup 연결·해제에는 `expectedVersion`을 사용합니다. 값이 없거나 음이 아닌 정수가 아니면 `400 INVALID_INPUT_VALUE`를 반환합니다. 접근 권한과 리소스 존재를 확인한 후 업무 변경을 적용하기 전에 저장된 `version`과 비교합니다. 다르면 `409 PROJECT_VERSION_CONFLICT`를 반환하며 변경을 반영하지 않습니다. 실제 Project 행이 변경되면 같은 트랜잭션에서 `version`을 1 증가시킵니다. 버전이 일치하고 실제 변경될 값이 없는 성공 요청은 현재 `version`을 유지합니다.

7.2와 7.5의 일괄 연결 요청은 `expectedProjectVersions`에 `projectId`(양의 정수)와 `expectedVersion`(음이 아닌 정수)을 각각 한 번씩 전달합니다. `projectIds`와 일치하지 않거나 중복된 ID는 `400 INVALID_INPUT_VALUE`입니다. 하나라도 버전이 다르면 그룹 생성과 모든 연결을 롤백하고 `409 PROJECT_VERSION_CONFLICT`를 반환합니다.

버전 충돌 시 클라이언트는 목록 또는 상세를 다시 조회하고, 사용자가 최신 상태에서 변경을 확인하도록 합니다.

## 8.1. Project 목록

GET /api/workspaces/{workspaceId}/projects

활성 제작팀 멤버가 호출합니다. OWNER·ADMIN은 제작팀 전체, MEMBER는 본인이 활성 참여 중인 Project만 조회합니다. `participation=MINE`은 조회 가능한 항목 중 본인이 활성 참여 중인 Project로 제한합니다. 논리 삭제 Project는 모든 조건에서 제외합니다. 활성 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

| 선택 Query | 값 |
| --- | --- |
| `status` | `ALL`(기본), `PLANNING`, `EDITING`, `REVIEW`, `UPLOADED`, `CANCELLED` |
| `channelId` | 양의 정수. 담당 채널에 일치하는 항목 |
| `projectGroupId` | 양의 정수. 소속 그룹에 일치하는 항목 |
| `group` | `UNGROUPED`이면 소속 그룹이 없는 Project만 조회. `projectGroupId`와 함께 지정할 수 없음 |
| `participation` | `ALL`(기본), `MINE`. MEMBER에는 항상 `MINE` 적용 |
| `view` | `ACTIVE`(기본, 보관하지 않은 항목), `ARCHIVED`(보관된 항목), `ALL`(두 범위) |
| `keyword` | 앞뒤 공백 제거 후 제목 또는 기획 내용의 대소문자 무관 부분 일치. 빈 값은 필터 미적용 |
| `page` | 양의 정수, 기본 1 |
| `size` | 1~100의 정수, 기본 6 |

필터는 모두 AND로 적용합니다. 형식이 잘못된 경로·Query 값은 `400 INVALID_INPUT_VALUE`입니다. 존재하지 않거나 다른 제작팀에 속한 채널·그룹 ID는 일치하는 항목이 없는 조건으로 처리합니다. 수정 시각 내림차순, 동률이면 `projectId` 내림차순으로 정렬합니다.

`200 OK`의 `data`는 `items` 배열과 정수 `page`, `pageSize`, `totalCount`, `totalPages`를 반환합니다. `pageSize`는 적용한 `size`, `totalCount`는 접근 범위와 필터를 적용한 전체 건수입니다. `totalPages`는 `totalCount / pageSize`를 올림한 값이며 최소 1입니다. 마지막 페이지를 넘는 요청은 마지막 페이지로 보정하고, 결과가 없으면 `page=1`, `items=[]`를 반환합니다.

| `items` 항목 필드 | 타입과 값 |
| --- | --- |
| `projectId`, `channelId` | 양의 정수 |
| `title`, `channelName`, `ownerName` | 문자열 |
| `content`, `projectGroupName` | 문자열 또는 null |
| `projectGroupId` | 양의 정수 또는 null |
| `videoType` | `LONG` 또는 `SHORTS`. Project의 기본 콘텐츠 유형 |
| `status` | Project 상태 |
| `dueDate`, `plannedUploadDate` | 날짜 문자열 또는 null |
| `archivedAt`, `updatedAt` | ISO 8601 일시. 미보관 항목의 `archivedAt`은 null |
| `version` | 음이 아닌 정수 |
| `taskCount`, `completedTaskCount` | 음이 아닌 정수. 논리 삭제되지 않은 전체 작업 수와 그중 `COMPLETED` 수 |
| `isParticipant` | 현재 사용자 활성 참여 여부. 관리자 권한만으로 조회하면 false |
| `myAccessRole` | `PROJECT_OWNER`, `PROJECT_EDITOR`, `PROJECT_VIEWER` 중 활성 참여 관계에 맞는 값. 관계가 없으면 제작팀 역할에 따라 `WORKSPACE_OWNER` 또는 `WORKSPACE_ADMIN` |

### 8.1.1. ProjectGroup 필터 선택지

GET /api/workspaces/{workspaceId}/projects/filter-options

[SCR-07](화면%20설계.md#scr-07-프로젝트-목록--생성--보관함)의 그룹 필터에 사용합니다. 활성 멤버가 호출하며 Query와 요청 본문은 없습니다. OWNER·ADMIN은 제작팀의 모든 그룹을, MEMBER는 본인이 활성 참여 중인 보관 또는 미보관 Project에 연결된 그룹만 조회합니다. 논리 삭제된 Project는 MEMBER의 범위에서 제외합니다.

`200 OK`의 `data.projectGroups`는 `projectGroupId`(양의 정수), `name`(문자열)만 담은 배열입니다. 같은 그룹은 한 번만 포함하며 `projectGroupId` 오름차순으로 반환합니다. 결과가 없으면 빈 배열입니다. 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다. 채널 선택지는 [5.1절](#51-channel-목록)을 사용합니다.

## 8.2. Project 생성

POST /api/workspaces/{workspaceId}/projects

해당 제작팀의 활성 멤버가 호출합니다. 요청은 `application/json`입니다.

~~~json
{
  "title": "카메라 리뷰",
  "content": "제품 소개와 실제 촬영 테스트",
  "channelId": 3,
  "projectGroupId": 7,
  "defaultVideoType": "LONG",
  "status": "PLANNING",
  "dueDate": "2026-09-22",
  "plannedUploadDate": "2026-09-23"
}
~~~

| 필드 | 타입 및 제약 |
| --- | --- |
| `title` | 필수 문자열. 앞뒤 공백을 제거한 후 1~150자 |
| `content` | 선택 문자열. 앞뒤 공백을 제거한 후 최대 2,000자. 비어 있으면 null |
| `channelId` | 필수 양의 정수. 해당 제작팀의 활성 채널 |
| `projectGroupId` | 선택 양의 정수 또는 null. OWNER·ADMIN만 그룹을 지정할 수 있고 MEMBER의 생성 결과는 null |
| `defaultVideoType` | 필수. `LONG` 또는 `SHORTS` |
| `status` | `PLANNING` 또는 `EDITING`. 생략 시 `PLANNING` |
| `dueDate`, `plannedUploadDate` | 각 선택 `YYYY-MM-DD` 또는 null. 둘 다 지정하면 제작 마감일 ≤ 업로드 예정일. 과거 날짜 허용 |

생성 시:

- 생성자를 owner_member_id로 설정
- 생성자를 Project Member EDIT로 자동 등록
- 요청한 PLANNING 또는 EDITING 상태를 저장하고 최초 상태 이력을 기록
- VideoContent와 YouTubePublication은 자동 생성하지 않음

`201 Created`의 `data`는 [8.3의 상세 객체](#83-project-상세)입니다. 초기 `version`은 `0`, `myPermission`은 `EDIT`입니다. [공통 잠금 규칙](#project-member-변경-api-공통-동시성-규칙)에 따라 생성자의 Workspace Member 행을 먼저 잠그고 ACTIVE 상태를 확인합니다. Project, 생성자의 참여와 최초 상태 이력을 같은 트랜잭션에서 커밋합니다.

- INVALID_INPUT_VALUE → 400 (필드 형식·기간·채널 비활성)
- FORBIDDEN_WORKSPACE_ACCESS → 403 (활성 멤버십 없음)
- CHANNEL_NOT_IN_WORKSPACE → 400
- PROJECT_GROUP_NOT_IN_WORKSPACE → 400
- PROJECT_GROUP_CLOSED → 409

## 8.3. Project 상세

GET /api/projects/{projectId}

양의 정수 `projectId`를 받습니다. Query와 요청 본문은 없습니다. 해당 제작팀의 OWNER·ADMIN 또는 활성 Project 참여자가 조회합니다. 없는 Project, 논리 삭제 Project, 활성 멤버십이 없는 제작팀의 Project는 `404 PROJECT_NOT_FOUND`입니다. 제작팀의 활성 MEMBER가 참여하지 않은 Project는 `403 FORBIDDEN_PROJECT_ACCESS`입니다. 상세를 조회해도 채팅 읽음 위치는 생성·변경되지 않습니다.

`200 OK`의 `data`는 아래 구조입니다.

~~~json
{
  "success": true,
  "data": {
    "myPermission": "EDIT",
    "workspaceRole": "MEMBER",
    "projectInfo": {
      "projectId": 12,
      "workspaceId": 1,
      "version": 0,
      "title": "카메라 리뷰",
      "content": null,
      "channelId": 3,
      "channelName": "테크 리뷰",
      "projectGroupId": 7,
      "projectGroupName": "신제품 카메라 협찬",
      "ownerWorkspaceMemberId": 104,
      "ownerName": "김편집",
      "defaultVideoType": "LONG",
      "projectStatus": "PLANNING",
      "dueDate": "2026-09-22",
      "plannedUploadDate": "2026-09-23",
      "archived": false,
      "archivedAt": null,
      "updatedAt": "2026-09-19T13:10:00+09:00",
      "taskCount": 0,
      "completedTaskCount": 0
    },
    "projectMembers": [
      {
        "projectMemberId": 45,
        "workspaceMemberId": 104,
        "userId": 20,
        "name": "김편집",
        "email": "editor@example.com",
        "professionalRoles": ["EDITOR"],
        "permission": "EDIT",
        "active": true,
        "isOwner": true,
        "workspaceMemberStatus": "ACTIVE",
        "joinedAt": "2026-09-19T13:10:00+09:00",
        "leftAt": null,
        "incompleteTaskCount": 0
      }
    ],
    "statusHistory": [
      {
        "previousStatus": null,
        "status": "PLANNING",
        "changedByName": "김편집",
        "changedAt": "2026-09-19T13:10:00+09:00"
      }
    ],
    "videoContents": []
  }
}
~~~

| 응답 필드 | 타입 및 값 |
| --- | --- |
| `myPermission` | 본인의 활성 Project 참여 권한 `EDIT` 또는 `VIEW`. 제작팀 관리 권한으로 조회하고 참여 관계가 없으면 null |
| `workspaceRole` | `OWNER`, `ADMIN`, `MEMBER` |
| `projectInfo` | 예시의 필드를 반환합니다. 양의 정수 ID, 음이 아닌 `version`·작업 건수, 날짜와 일시는 [8.1](#81-project-목록) 형식을 따릅니다. `content`, `projectGroupId`, `projectGroupName`, `dueDate`, `plannedUploadDate`, `archivedAt`은 null을 허용합니다. `archived`는 `archivedAt`이 있으면 true입니다. 최초 수정 전 `updatedAt`은 생성 시각을 사용합니다. |
| `projectMembers` | [8.7의 참여자 항목](#87-project-member-목록-및-추가-후보-조회) 중 활성 참여자. `projectMemberId` 오름차순 |
| `statusHistory` | `previousStatus`(최초 생성 시 null), `status`(변경 후 상태), `changedByName`, `changedAt`(ISO 8601 일시). 시각 오름차순, 동률이면 이력 ID 오름차순 |
| `videoContents` | 연결된 [콘텐츠 응답](#110-콘텐츠-및-게시물-응답)의 배열. `videoContentId` 오름차순 |

OWNER·ADMIN의 `projectInfo`에는 `workerAmount`, `directExpenseAmount`, `directRevenueAmount`를 소수점 두 자리 금액 문자열로 추가합니다. 각 값은 [재무 집계 정책](데이터베이스%20설계%20및%20ERD.md#15-집계-및-파생-데이터-정책)을 따르며 일반 MEMBER 응답에서 세 키를 생략합니다. 게시물별 YouTube 지표는 [콘텐츠 응답](#110-콘텐츠-및-게시물-응답)을 따릅니다. 작업 탭은 [9.1의 페이지 조회](#91-task-목록)를 사용합니다.

## 8.4. Project 수정

PATCH /api/projects/{projectId}

요청은 `application/json`이며 `expectedVersion`이 필수입니다. 아래 항목은 선택값입니다. 생략한 정보 필드는 기존 값을 유지합니다.

| 필드 | 타입과 제약 |
| --- | --- |
| `title`, `channelId`, `defaultVideoType` | [생성 계약](#82-project-생성)과 같은 형식. null 불가 |
| `content`, `dueDate`, `plannedUploadDate`, `projectGroupId` | [생성 계약](#82-project-생성)과 같은 형식. 명시적 null은 값 해제 |
| `status` | `PLANNING`, `EDITING`, `REVIEW`, `UPLOADED`, `CANCELLED`. null 불가 |

VIEW는 수정할 수 없습니다. 프로젝트 소유자와 EDIT 참여자는 기본 정보·일정·상태를 수정할 수 있고 Workspace OWNER와 ADMIN은 참여 여부와 무관하게 같은 권한을 가집니다.

projectGroupId의 지정, 변경과 null 해제는 Workspace OWNER와 ADMIN만 수행할 수 있습니다. Project Owner 또는 EDIT 권한만 가진 사용자는 다른 수정 가능 필드를 변경할 수 있더라도 projectGroupId는 변경할 수 없습니다.

ProjectGroup이 실제로 바뀌면 같은 Project의 직접 Expense·Revenue와 Task 지급 금액을 집계하는 그룹이 바뀝니다. 클라이언트는 이동 전에 재무 집계 영향과 대상 그룹을 표시해 확인합니다. `COMPLETED`·`CANCELLED` 그룹으로 변경하면 `409 PROJECT_GROUP_CLOSED`입니다.

`channelId`와 `defaultVideoType` 변경은 앞으로 생성하는 VideoContent와 YouTubePublication의 기본값에 적용합니다. 기존 VideoContent의 유형과 YouTubePublication의 게시 채널은 보존합니다.

상태는 모든 값 사이의 변경을 허용하고 변경 전후 상태, 변경자와 변경 시각을 이력으로 기록합니다. UPLOADED 변경이 YouTube 연결이나 동기화를 실행하지 않으며 보관 Project를 PLANNING / EDITING / REVIEW로 변경하면 보관을 자동 해제합니다.

상세 정보 탭의 인라인 상태 변경은 같은 PATCH API에 `status`와 `expectedVersion`만 전달합니다. 서버는 전달되지 않은 기본 정보 필드를 기존 값으로 유지합니다. 버전이 일치하고 현재 상태와 같은 요청은 새 이력을 만들지 않습니다.

`200 OK`의 `data`는 최신 [8.3 상세 객체](#83-project-상세)입니다. 전달된 필드 형식과 변경 후 날짜 조합을 검증하고, 새로 지정한 채널만 활성 여부를 검증합니다. 변경할 권한이 없으면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`, 잘못된 값이나 날짜 조합은 `400 INVALID_INPUT_VALUE`, 다른 제작팀의 채널·그룹은 8.2의 오류를 반환합니다.

## 8.5. Project 보관 / 보관 해제

POST /api/projects/{projectId}/archive

DELETE /api/projects/{projectId}/archive

두 요청 모두 JSON 본문에 `expectedVersion`을 전달합니다.

보관은 Project 상태와 별개입니다.

프로젝트 소유자와 Workspace OWNER·ADMIN이 호출합니다. `UPLOADED`·`CANCELLED` Project만 보관할 수 있으며 보관 시 `archived_at`과 `archived_by_member_id`를 기록합니다. 해제 시 두 값을 null로 변경합니다. 최신 버전에서 요청한 보관 상태가 이미 적용되어 있으면 현재 상태·시각·버전을 유지합니다.

`200 OK`의 `data`는 최신 [8.3 상세 객체](#83-project-상세)입니다. 권한이 없으면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`, 보관할 수 없는 제작 상태라면 `409 PROJECT_STATUS_NOT_ARCHIVABLE`을 반환합니다.

## 8.6. Project 논리 삭제

DELETE /api/projects/{projectId}

요청 본문에는 `expectedVersion`이 필수입니다. 삭제할 Project가 대표인 VideoContent의 새 대표는 `primaryProjectReassignments`로 지정합니다.

~~~json
{
  "expectedVersion": 3,
  "primaryProjectReassignments": [
    {
      "videoContentId": 31,
      "newPrimaryProjectId": 12
    }
  ]
}
~~~

프로젝트 소유자와 Workspace OWNER / ADMIN만 호출할 수 있습니다. 다른 활성 연결 Project가 있는 VideoContent는 새 대표를 반드시 명시해야 하며, 후보가 하나뿐이어도 서버가 임의 이전하지 않습니다. 대표 변경과 논리 삭제는 하나의 트랜잭션으로 처리합니다. 후보가 없으면 삭제된 Project를 역사적 대표로 계속 참조하고 연결을 유지합니다.

새 대표가 같은 ProjectGroup에 있거나 양쪽 모두 그룹이 없으면 삭제 요청자에게 두 Project의 관리 권한이 있어야 합니다. 그룹 경계를 넘으면 Workspace OWNER 또는 ADMIN만 수행할 수 있습니다. 하위 업무 이력과 대표 변경 이력을 유지하고 `deleted_at`과 `deleted_by_member_id`를 기록합니다. 삭제 Project는 업무 목록, 보관함, 일정과 검색에서 제외합니다. 재무·정산 이력과 Project 출처를 보존하며 SCR-12 합계는 [DB 설계 15장](./데이터베이스%20설계%20및%20ERD.md#15-집계-및-파생-데이터-정책)을 따릅니다.

`primaryProjectReassignments` 생략 시 빈 배열을 사용합니다. 대상 ID는 양의 정수이며 같은 콘텐츠를 중복 지정하거나 삭제 대상이 대표가 아닌 콘텐츠를 보내면 `400 INVALID_INPUT_VALUE`입니다. 현재 유효한 대안을 지정하지 않으면 `409 PRIMARY_PROJECT_REASSIGNMENT_REQUIRED`, 삭제 또는 새 대표를 변경할 권한이 없으면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`입니다.

`200 OK`의 `data`는 삭제한 `projectId`를 반환합니다.

## 8.7. Project Member 목록 및 추가 후보 조회

GET /api/projects/{projectId}/members

활성 Project 참여자와 해당 제작팀의 활성 OWNER·ADMIN이 조회합니다. `active`(Boolean), `permissionLevel`(`EDIT` / `VIEW`)을 선택 Query로 받아 두 조건을 AND로 적용합니다. 생략한 조건은 적용하지 않습니다. Task 담당자 후보는 `active=true&permissionLevel=EDIT`를 사용합니다. 요청 본문과 페이지 파라미터는 없습니다.

`200 OK`의 `data`는 `projectId`, `projectTitle`, `channelName`, `ownerName`, `status`(Project 상태), `version`, `archived`(Boolean), `canManage`(Boolean), `activeMembers`, `inactiveMembers`를 반환합니다. `canManage`는 Project Owner 또는 Workspace OWNER·ADMIN일 때 true이며 보관 여부는 `archived`로 구분합니다. 두 배열은 Owner 우선, 이름 오름차순, 동률이면 `projectMemberId` 오름차순으로 정렬하고 결과가 없으면 빈 배열을 반환합니다.

| 참여자 항목 필드 | 타입과 값 |
| --- | --- |
| `projectMemberId`, `workspaceMemberId`, `userId` | 양의 정수 |
| `name`, `email` | 문자열 |
| `professionalRoles` | 사용자 전문 역할 배열. 설정된 역할이 없으면 빈 배열 |
| `permission` | `EDIT` / `VIEW` |
| `active`, `isOwner` | Boolean |
| `workspaceMemberStatus` | `ACTIVE` / `LEFT` / `REMOVED` |
| `joinedAt`, `leftAt` | 시간대 오프셋을 포함한 ISO 8601 일시. `leftAt`은 활성 참여자에 대해 null |
| `incompleteTaskCount` | 해당 참여자에게 배정된 논리 삭제되지 않은 미완료 Task 건수 |

재참여 동작은 `active=false`이고 `workspaceMemberStatus=ACTIVE`인 항목에만 제공합니다. 소유권 이전 요청의 `expectedVersion`에는 이 응답의 `version`을 사용합니다.

8.7~8.11의 경로 ID는 양의 정수입니다. 잘못된 경로 ID·Query·요청 형식은 `400 INVALID_INPUT_VALUE`, 없는·삭제된 Project 또는 다른 제작팀 Project는 `404 PROJECT_NOT_FOUND`, 같은 제작팀의 비참여 일반 MEMBER는 `403 FORBIDDEN_PROJECT_ACCESS`입니다. 조회 가능한 Project에서 관리가 필요한 API를 관리 권한 없이 호출하면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`를 반환합니다. 경로의 Project에 속하는 참여자를 찾을 수 없으면 `404 PROJECT_MEMBER_NOT_FOUND`를 반환합니다.

GET /api/projects/{projectId}/member-candidates

Project Owner와 Workspace OWNER·ADMIN이 호출합니다. Query와 요청 본문은 없습니다. 보관 Project는 `409 INVALID_RESOURCE_STATE`를 반환합니다.

`200 OK`의 `data`는 같은 Workspace의 ACTIVE 멤버 중 해당 Project에 활성 참여 중이지 않은 후보 배열입니다. 각 항목은 `workspaceMemberId`, `projectMemberId`, `name`, `email`, `professionalRoles`, `rejoining`(Boolean), `incompleteTaskCount`를 반환합니다. 최초 추가 후보의 `projectMemberId`는 null, `rejoining`은 false, `incompleteTaskCount`는 0입니다. 재참여 후보는 기존 참여 ID와 미완료 작업 수를 제공하고 `rejoining=true`를 반환합니다. 이름 오름차순, 동률이면 `workspaceMemberId` 오름차순으로 정렬하며 결과가 없으면 `[]`입니다.

GET /api/projects/{projectId}/members/{projectMemberId}/histories

Project Owner와 Workspace OWNER·ADMIN이 호출합니다. 종료된 참여자와 보관 Project의 이력도 조회할 수 있습니다. Query와 요청 본문은 없습니다.

`200 OK`의 `data`는 참여·권한 이력과 해당 참여자의 소유권 이전 이력을 합친 배열입니다. `changedAt` 내림차순, 동률이면 `eventType` 오름차순, 이어 `historyId` 내림차순으로 정렬합니다. 결과가 없으면 `[]`입니다.

| 필드 | 타입과 값 |
| --- | --- |
| `historyId` | 원본 이력 테이블의 양의 정수 ID. 화면에서 행을 식별할 때는 `eventType`과 함께 사용 |
| `eventType` | `BASELINE` / `JOINED` / `REJOINED` / `PERMISSION_CHANGED` / `LEFT` / `OWNER_ASSIGNED` / `OWNER_RELEASED` |
| `label` | `eventType` 순서대로 `초기 참여 정보` / `프로젝트 참여` / `프로젝트 재참여` / `권한 변경` / `참여 종료` / `프로젝트 소유자 지정` / `프로젝트 소유자 해제` |
| `fromPermission`, `toPermission` | `EDIT` / `VIEW` 또는 null. 소유권 변경은 두 값이 모두 `EDIT` |
| `changeSource` | `SYSTEM` / `PROJECT_MEMBER_MANAGEMENT` / `WORKSPACE_MEMBERSHIP` |
| `changedByName`, `changedAt` | 처리자 이름과 시간대 오프셋을 포함한 ISO 8601 일시. `SYSTEM` 발생 건은 처리자 이름 `SYSTEM` |

기존 Project Member의 BASELINE은 기존 `joinedAt`, 현재 권한·활성 상태와 SYSTEM 처리자를 사용합니다. 알 수 없는 과거 권한 변경이나 재참여는 생성하지 않습니다.

### Project Member 변경 API 공통 동시성 규칙

Project 생성과 Project Member 추가·재참여·권한 변경·제외·소유권 이전 및 Workspace 멤버 제외·탈퇴는 [멤버와 소유 Project의 DB 잠금 순서](데이터베이스%20설계%20및%20ERD.md#52-workspace_members)를 사용합니다. Project 생성이 먼저 완료되면 같은 제작팀의 제외·탈퇴는 소유 Project를 다시 확인하여 `409 PROJECT_OWNERSHIP_TRANSFER_REQUIRED`를 반환합니다. 제외·탈퇴가 먼저 완료되면 생성은 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다.

각 요청은 잠금 이후 해당 요청에 필요한 권한, 멤버십과 Project의 최신 상태를 다시 검증합니다. Project 참여·소유권을 변경할 때는 저장 직전에 `video_projects.owner_member_id`와 동일한 `workspace_member_id`를 가진 해당 Project의 참여자가 ACTIVE EDIT인지 확인합니다. 참여·소유자 조건이 달라졌으면 현재 요청 전체를 롤백하고 `409 PROJECT_MEMBER_STATE_CHANGED`를 반환합니다. 화면은 최신 참여 목록을 다시 조회합니다.

Mock API는 같은 규칙을 Workspace 단위 변경 큐로 구현합니다. 큐 안에서 최신 저장 상태를 다시 읽고 추가 비동기 대기 없이 한 번에 검증·변경하며, 비동기 조회 전에 읽은 Project 전체 객체로 최신 상태를 덮어쓰지 않습니다.

## 8.8. Project Member 추가

POST /api/projects/{projectId}/members

요청:

~~~json
{
  "workspaceMemberIds": [25, 26],
  "permissionLevel": "EDIT"
}
~~~

`workspaceMemberIds`는 중복 없는 양의 정수 배열(1개 이상), `permissionLevel`은 `EDIT` 또는 `VIEW`이며 둘 다 필수입니다. Workspace에 속하지 않은 사용자, 비활성 Workspace Member 또는 이미 ACTIVE인 Project Member를 직접 추가할 수 없습니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 추가할 수 있습니다. 화면에서는 제작팀 초대와 혼동하지 않도록 `참여자 추가`로 표시하며 검색 결과가 없으면 새 멤버 초대를 제작팀 관리자에게 요청하도록 안내합니다.

요청 대상 전체를 공통 직렬화·잠금 경계에서 검증한 뒤 하나의 트랜잭션으로 추가합니다. 추가할 수 없는 후보가 한 명이라도 있으면 `409 PROJECT_MEMBER_STATE_CHANGED`를 반환하고, `errors`에 `field=workspaceMemberIds`, `value`에 해당 요청 ID 문자열, `reason`에 일반화한 불가 안내를 제공합니다. 현재 참여 종료 상태이면 기존 Project Member를 재활성화하고 요청 권한과 새 참여 시각을 기록하며 `leftAt`을 비웁니다.

EDIT로 재참여하면 여전히 같은 Project Member를 담당자로 참조하는 미완료 Task의 담당 자격이 자동 회복됩니다. `201 Created`의 `data`는 [8.7 참여 목록](#87-project-member-목록-및-추가-후보-조회)과 같은 구조에 요청 전체에서 자격이 회복된 Task 수 `restoredIncompleteTaskCount`를 추가합니다. 다른 담당자로 변경된 Task와 완료 Task는 집계에서 제외하며 VIEW 재참여는 담당 자격을 회복하지 않습니다.

최초 추가는 JOINED, 기존 Project Member 재활성화는 REJOINED 이력을 같은 트랜잭션에서 기록합니다.

## 8.9. Project Member 권한 수정

PATCH /api/projects/{projectId}/members/{projectMemberId}

요청:

~~~json
{
  "permissionLevel": "VIEW"
}
~~~

`permissionLevel`은 `EDIT` 또는 `VIEW`이며 필수입니다. 현재 Owner를 VIEW로 내리면 `409 PROJECT_OWNER_CANNOT_BE_REMOVED`를 반환합니다. 참여가 이미 종료된 대상은 `409 PROJECT_MEMBER_STATE_CHANGED`입니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 권한을 변경할 수 있습니다. EDIT 참여자는 참여자와 권한을 조회할 수 있지만 변경할 수 없습니다.

VIEW에서 EDIT로 변경하는 요청은 즉시 처리할 수 있습니다. EDIT에서 VIEW로 변경해도 기존 Task 담당자 참조는 보존하며, 미완료 Task에는 담당자 재지정 필요 상태를 응답합니다.

실제 권한을 변경하면 `PERMISSION_CHANGED` 이력을 같은 트랜잭션에서 기록합니다. `200 OK`의 `data`는 [8.7 참여 목록](#87-project-member-목록-및-추가-후보-조회)과 같은 구조입니다.

## 8.10. Project Member 제거

DELETE /api/projects/{projectId}/members/{projectMemberId}

요청 본문은 없습니다. 현재 Owner는 `409 PROJECT_OWNER_CANNOT_BE_REMOVED`, 참여가 이미 종료된 대상은 `409 PROJECT_MEMBER_STATE_CHANGED`를 반환합니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 제거할 수 있습니다.

제거는 Project Member를 삭제하지 않고 비활성화하여 `leftAt`을 기록합니다. 기존 Task 담당자 참조와 완료 이력은 보존하며 미완료 Task에는 담당자 재지정 필요 상태를 응답합니다. Workspace OWNER·ADMIN이 자신의 Project Member를 제거해도 Workspace 관리 권한은 유지되지만 프로젝트 채팅 참여는 종료됩니다.

성공한 제거는 LEFT 이력을 같은 트랜잭션에서 기록합니다. Workspace 제외·탈퇴로 비활성화된 경우 `changeSource=WORKSPACE_MEMBERSHIP`을 사용합니다.

`200 OK`의 `data`는 [8.7 참여 목록](#87-project-member-목록-및-추가-후보-조회)과 같은 구조입니다. 제거한 참여자는 `inactiveMembers`에 포함합니다.

## 8.11. Project Owner 이전

POST /api/projects/{projectId}/transfer-owner

요청:

~~~json
{
  "newOwnerProjectMemberId": 45,
  "expectedVersion": 4
}
~~~

현재 Project 소유자와 Workspace OWNER / ADMIN만 논리 삭제되지 않은 Project의 소유권을 이전할 수 있습니다. 새 Owner는 같은 Project의 다른 ACTIVE EDIT Project Member여야 합니다. 보관 Project에서도 이 조건을 만족하는 소유권 이전만 허용하고 보관 상태는 유지합니다.

VIEW 참여자, 참여 종료 사용자나 Project 미참여자를 자동 추가·재활성화·승격하지 않습니다. 화면에서는 대상 이름과 이메일 및 이전 영향을 표시하고 대상 이메일을 정확히 입력한 경우에만 요청을 전송합니다.

`newOwnerProjectMemberId`와 `expectedVersion`은 필수입니다. 지정한 참여자가 현재 Owner이거나 권한·활성 조건을 충족하지 않으면 `409 PROJECT_MEMBER_STATE_CHANGED`를 반환합니다. `expectedVersion` 검증은 8장의 공통 규칙을 적용합니다.

`200 OK`의 `data`는 [8.7 참여 목록](#87-project-member-목록-및-추가-후보-조회)과 같은 구조입니다. 갱신한 `version`과 `ownerName`을 반환하고 기존 Owner는 일반 EDIT 참여자로 남습니다.

소유권 변경과 `project_owner_histories` 추가는 같은 트랜잭션에서 처리합니다. 제외 요청은 공통 잠금 순서에 따라 커밋 직전에 남은 비삭제 소유 Project를 다시 검증합니다. 초기 범위에는 일괄 이전 API를 추가하지 않습니다.

보관된 Project의 8.8~8.10 변경 API는 `409 INVALID_RESOURCE_STATE`를 반환합니다. 8.11 소유권 이전과 참여자·감사 이력 조회는 허용합니다.

---

# 9. Task API

공통 권한:

- Project 조회 권한자는 작업 목록과 이력을 조회할 수 있습니다.
- Project Owner, ACTIVE EDIT Project Member와 Workspace OWNER·ADMIN은 작업 생성·수정·상태 변경·논리 삭제·복원 권한을 동일하게 가집니다.
- VIEW Project Member는 변경할 수 없습니다.
- 보관 Project에서는 조회 API만 허용합니다. Project의 PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED 상태는 작업 변경을 제한하지 않습니다.
- CONFIRMED·PAID 정산에 포함된 작업은 조회 전용이며 변경 요청에 `TASK_ALREADY_SETTLED`를 반환합니다.

금액 공개:

- Project Owner, ACTIVE EDIT Project Member와 Workspace OWNER·ADMIN 응답에는 모든 작업의 `workerAmount`를 포함합니다.
- VIEW Project Member에게는 자신이 담당자인 작업의 `workerAmount`만 제공하고 다른 작업에는 필드를 포함하지 않습니다.
- 작업 이력의 금액 변경 전후 값도 같은 공개 기준을 적용합니다.

## 9.1. Task 목록

GET /api/projects/{projectId}/tasks

| 선택 Query | 값 |
| --- | --- |
| `keyword` | 앞뒤 공백 제거 후 작업 내용, 작업 종류 이름 또는 담당자 이름의 대소문자 무관 부분 일치. 빈 값은 필터 미적용 |
| `taskTypeId`, `assigneeProjectMemberId` | 양의 정수. 해당 작업 종류 또는 담당자 조건 |
| `status` | `ALL`(기본), `WAITING`, `PROGRESS`, `REVIEW`, `COMPLETED` |
| `mineOnly` | `true`이면 현재 사용자에게 배정된 작업. 기본 false |
| `deletedState` | `ACTIVE`(기본), `DELETED` |
| `anchorTaskId` | 직접 이동할 작업의 양의 정수 ID |
| `page` | 0 이상의 정수, 기본 0. 화면의 1쪽은 API의 `page=0`에 대응 |
| `size` | 1~100의 정수, 기본 20 |

필터를 AND로 적용합니다. 경로·Query 값의 형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 없는 Project는 `404 PROJECT_NOT_FOUND`, 접근 권한이 없는 Project는 `403 FORBIDDEN_PROJECT_ACCESS`를 반환합니다.

`deletedState=ACTIVE`의 기본 정렬은 `createdAt DESC, taskId DESC`입니다. 상태 변경으로 목록 위치가 바뀌지 않게 하여 조작 직후 같은 작업을 계속 추적할 수 있도록 하며, 상태별 우선 확인은 `status` 필터와 대시보드 요약으로 제공합니다. `deletedState=DELETED`는 `deletedAt DESC, taskId DESC`로 정렬합니다. 일반 작업과 삭제된 작업은 화면에서 각각 독립된 Query와 페이지 상태를 사용합니다.

`200 OK`의 `data`는 `items` 배열과 정수 `page`, `pageSize`, `totalCount`, `totalPages`, Boolean `filtersOverridden`, `anchorMatched`를 반환합니다. `pageSize`는 적용한 `size`, `totalCount`는 적용한 전체 조회 조건의 건수, `totalPages`는 `totalCount / pageSize`를 올림한 값이며 최소 1입니다. 일반 조회에서 `page`는 마지막 인덱스를 상한으로 보정하며 결과가 없으면 `page=0`, `items=[]`입니다. 직접 이동을 요청하지 않으면 두 Boolean은 false입니다.

| 작업 항목 필드 | 타입과 값 |
| --- | --- |
| `taskId`, `workspaceId`, `projectId`, `taskTypeId`, `assigneeProjectMemberId`, `assigneeWorkspaceMemberId`, `assigneeUserId` | 양의 정수 |
| `taskTypeName`, `assigneeName` | 문자열 |
| `content`, `deletedByName`, `latestRejectionReason` | 문자열 또는 null |
| `startDate`, `endDate` | 날짜 문자열 또는 null |
| `createdAt`, `completedAt`, `deletedAt` | ISO 8601 일시 문자열. 미완료 또는 미삭제 작업의 해당 일시는 null |
| `workerAmount` | 금액 문자열. 조회 권한이 없으면 필드 생략 |
| `status` | `WAITING`, `PROGRESS`, `REVIEW`, `COMPLETED` |
| `version` | 음이 아닌 정수 |
| `settled` | Boolean. `CONFIRMED`·`PAID` 정산에 포함되면 true |
| `assigneeIssue` | `INACTIVE`(제작팀 또는 Project 참여가 비활성), `PERMISSION`(활성 VIEW), `NONE`(활성 EDIT) |
| `canEdit`, `canDelete`, `canRestore`, `canChangeStatus` | Boolean. 9장 권한·보관·정산 제한과 각 작업의 삭제 및 업무 상태를 적용한 현재 사용자 액션 |

변경 이력은 [9.7절](#97-task-변경-이력)을 사용합니다.

`deletedState=ACTIVE`는 논리 삭제되지 않은 작업만, `deletedState=DELETED`는 논리 삭제된 작업만 반환합니다. 활성 작업과 삭제된 작업을 한 응답에 섞는 ALL 값은 제공하지 않습니다. 두 목록은 필터와 페이지 상태를 독립적으로 관리합니다.

`anchorTaskId`가 있으면 서버는 `page` 대신 현재 `size`와 기본 정렬을 기준으로 대상 작업이 포함된 페이지를 계산합니다. 대상 작업이 일반 필터에 일치하면 해당 필터를 유지합니다. 일치하지 않으면 권한과 `deletedState`를 적용한 전체 작업에서 페이지를 계산하고 `filtersOverridden=true`를 반환합니다. 화면은 작업 필터 Query를 제거하고 필터 초기화 안내를 표시합니다. 대상 작업이 페이지에 포함되면 `anchorMatched=true`입니다. 대상 작업이 요청 Project 또는 `deletedState` 범위에 없거나 처리 중 상태가 바뀌면 일반 필터 결과와 `anchorMatched=false`를 반환하며 클라이언트는 9.1.1 단건 조회로 최신 상태를 다시 확인합니다. 사용자가 이전·다음 페이지를 직접 선택하면 `anchorTaskId`를 생략합니다.

### 9.1.1. Task 단건 조회와 직접 이동

GET /api/projects/{projectId}/tasks/{taskId}

논리 삭제 여부와 관계없이 현재 Project에서 조회 가능한 Task 한 건을 반환합니다. `200 OK`의 `data`는 [9.1의 작업 항목](#91-task-목록) 객체입니다.

대시보드·캘린더에서 `taskId`로 직접 진입하면 클라이언트는 먼저 단건 조회로 접근 가능 여부와 삭제 상태를 확인합니다. 활성 작업이면 `deletedState=ACTIVE`, 삭제된 작업이면 `deletedState=DELETED`와 `anchorTaskId`를 사용해 목록을 조회합니다. 삭제된 작업이면 접이식 영역을 자동으로 엽니다. 알림 선택의 사전 확인과 이동은 [화면 설계의 공통 알림 Drawer](./화면%20설계.md#공통-알림-drawer)를 따릅니다.

Task가 존재하지 않거나 요청한 Project에 속하지 않거나 현재 사용자가 조회할 수 없으면 `404 TASK_NOT_FOUND`를 반환합니다. 작업 관리 화면에서 이 응답을 받으면 현재 화면에서 `요청한 작업을 확인할 수 없습니다.`라고 안내합니다.

## 9.2. Task 생성

POST /api/projects/{projectId}/tasks

요청:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| taskTypeId | Long | Y | 양의 정수, 같은 Workspace의 활성 Task Type |
| assigneeProjectMemberId | Long | Y | 양의 정수, 같은 Project의 ACTIVE EDIT Project Member이자 활성 Workspace Member |
| content | String | N | 앞뒤 공백 제거 후 최대 150자. 생략·null·빈 문자열은 null로 저장 |
| startDate, endDate | String | N | 실제 달력의 `YYYY-MM-DD`. 각각 생략 또는 null 가능, 둘 다 있으면 시작일 ≤ 종료일 |
| workerAmount | String | Y | `0`~`9999999999999.99` 범위의 십진 문자열, 소수점 이하 최대 두 자리 |

예:

~~~json
{
  "taskTypeId": 3,
  "assigneeProjectMemberId": 45,
  "content": "인트로 구간 자막 수정",
  "startDate": "2026-09-18",
  "endDate": "2026-09-21",
  "workerAmount": "300000.00"
}
~~~

생성 상태는 `WAITING`, 초기 `version`은 `0`입니다. 필드 형식 제약 위반은 `400 INVALID_INPUT_VALUE`를 반환합니다.

전문 역할은 검증하지 않으며 프로필 표시와 담당자 검색·필터에만 사용합니다. 생성 성공 시 `CREATED` 작업 이력을 함께 저장합니다.

`201 Created`의 `data`와 9.3·9.4의 성공 응답은 다음 구조를 사용합니다.

| 필드 | 타입 및 값 |
| --- | --- |
| `task` | 저장된 [9.1의 작업 항목](#91-task-목록) |
| `dueDateWarning` | Boolean. 생성·수정 결과의 `endDate`가 설정된 Project `dueDate`를 넘으면 true. 상태 변경은 false |
| `projectDueDate` | 경고 시 `YYYY-MM-DD` 형식의 Project 마감일. `dueDateWarning=false`이면 null |
| `suggestProjectUpload` | Boolean. [9.4](#94-task-상태-변경)의 상태 전환 안내가 필요하면 true. 생성·수정은 false |

Project 마감일을 넘는 종료일도 저장할 수 있습니다. 화면은 저장 요청 전 확인을 받습니다.

## 9.3. Task 수정

PATCH /api/projects/{projectId}/tasks/{taskId}

수정 가능:

- taskTypeId
- assigneeProjectMemberId
- content
- startDate
- endDate
- workerAmount
- expectedVersion

검증:

- endDate < startDate → 400
- Project dueDate 이후 → 저장 허용, 9.2의 마감일 경고 반환
- WAITING / PROGRESS 상태에서만 일반 수정 허용
- 현재 작업의 비활성 Task Type은 그대로 유지할 수 있지만 다른 Task Type으로 변경할 때는 활성 Task Type만 선택 가능
- 담당자는 현재 Project의 ACTIVE EDIT Project Member만 지정 가능
- 실제 값이 변경된 필드만 한 개의 UPDATED 이력으로 기록
- 담당자 변경 시 기존 담당자와 새 담당자에게 알림. 요청자 자신에게 보내는 자기 알림은 생략
- version 불일치 → TASK_VERSION_CONFLICT 409

`expectedVersion`은 값 비교보다 먼저 검증합니다. 오래된 version이면 정규화된 요청값이 현재 값과 같더라도 `TASK_VERSION_CONFLICT`를 반환하고 화면은 최신 작업 목록을 다시 조회합니다.

`expectedVersion`은 음이 아닌 정수입니다. `200 OK`의 `data`는 9.2의 성공 응답 구조를 사용합니다. version이 일치하고 정규화 후 실제 변경 필드가 없으면 현재 Task를 그대로 반환하며 version과 updatedAt을 바꾸지 않고 `UPDATED` 이력, 알림, 집계 재계산을 수행하지 않습니다.

## 9.4. Task 상태 변경

PATCH /api/projects/{projectId}/tasks/{taskId}/status

요청:

~~~json
{
  "status": "REVIEW",
  "rejectionReason": null,
  "expectedVersion": 3
}
~~~

상태:

- WAITING
- PROGRESS
- REVIEW
- COMPLETED

허용 전이:

- WAITING → PROGRESS
- PROGRESS → REVIEW
- REVIEW → COMPLETED
- REVIEW → PROGRESS: 검수 반려, `rejectionReason` 필수, 최대 500자
- COMPLETED → REVIEW: 완료 취소 확인 후 실행

담당자인 ACTIVE EDIT 참여자는 자신의 작업을 순서대로 변경할 수 있고 작업 변경 권한자는 Project의 모든 작업 상태를 같은 전이 규칙 안에서 조정할 수 있습니다. 담당자가 Project Owner 또는 상태 조정 권한자이면 자신의 REVIEW 작업도 완료할 수 있습니다. 상태 건너뛰기는 허용하지 않습니다.

담당자가 현재 ACTIVE EDIT가 아니면 재지정 전까지 상태 변경을 차단합니다.

COMPLETED 전환 시 completed_at을 기록합니다.

COMPLETED → REVIEW 전환 시 completed_at을 NULL로 바꿉니다. 정산으로 인한 변경 제한은 9장의 공통 규칙을 따릅니다.

`expectedVersion`은 음이 아닌 정수입니다. `200 OK`의 `data`는 9.2의 성공 응답 구조를 사용합니다. 논리 삭제되지 않은 마지막 미완료 작업을 COMPLETED로 바꾸고 Project가 UPLOADED / CANCELLED가 아니면 `suggestProjectUpload=true`를 반환합니다. Project 상태를 변경하려면 별도 요청을 보냅니다.

잘못된 상태 전이:

- INVALID_TASK_STATUS_TRANSITION → 409
- TASK_ASSIGNEE_REASSIGNMENT_REQUIRED → 409
- TASK_VERSION_CONFLICT → 409

## 9.5. Task 논리 삭제

DELETE /api/projects/{projectId}/tasks/{taskId}

요청 본문은 `{"expectedVersion": 0}` 형식이며 `expectedVersion`은 필수인 음이 아닌 정수입니다. Task 상태와 관계없이 논리 삭제할 수 있으며 정산으로 인한 변경 제한은 9장의 공통 규칙을 따릅니다.

성공 시 deleted_at / deleted_by_member_id를 기록하고 version을 증가시키며 `DELETED` 이력을 추가합니다. 삭제된 작업은 일반 목록, 일정, 작업 수, 완료 수, 작업자 지급 예정 금액, ProjectGroup 비용, 미완료 작업 수와 검수 요청 집계에서 제외합니다. 영구 삭제 API는 제공하지 않습니다.

`200 OK`의 `data`는 삭제가 반영된 [9.1의 작업 항목](#91-task-목록)입니다.

## 9.6. Task 복원

POST /api/projects/{projectId}/tasks/{taskId}/restore

요청:

~~~json
{
  "expectedVersion": 5
}
~~~

기존 상태·작업 종류·담당자·일정·금액을 유지하고 deleted_at / deleted_by_member_id를 NULL로 변경한 뒤 version을 증가시키며 `RESTORED` 이력을 추가합니다.

비활성 Task Type은 기존 값으로 유지합니다. 담당자가 ACTIVE EDIT가 아니어도 복원을 허용하지만 응답에 담당자 재지정 필요 상태를 포함하고 상태 변경은 차단합니다.

`expectedVersion`은 필수인 음이 아닌 정수입니다. `200 OK`의 `data`는 복원이 반영된 [9.1의 작업 항목](#91-task-목록)입니다.

## 9.7. Task 변경 이력

GET /api/projects/{projectId}/tasks/{taskId}/histories

조회 범위는 [9.1.1절](#911-task-단건-조회와-직접-이동)과 같습니다. Query와 요청 본문은 없습니다. `200 OK`의 `data`는 처리 시각 내림차순, 동률이면 `historyId` 내림차순의 배열입니다. 이력이 없으면 빈 배열을 반환합니다.

| 이력 항목 필드 | 타입과 값 |
| --- | --- |
| `historyId` | 양의 정수 |
| `eventType` | `CREATED`, `UPDATED`, `STATUS_CHANGED`, `REJECTED`, `DELETED`, `RESTORED` |
| `fromStatus`, `toStatus` | 작업 상태 또는 null |
| `rejectionReason` | 반려 사유 문자열 또는 null |
| `processedByName`, `processedAt` | 처리자 이름 문자열, ISO 8601 처리 일시 |
| `changedFields` | 변경 항목의 배열. 변경 필드가 없으면 빈 배열 |

`changedFields` 항목은 `field`(`taskTypeId`, `content`, `assigneeProjectMemberId`, `startDate`, `endDate`, `workerAmount`), `label`(표시명 문자열), `previousValue`, `nextValue`(문자열 또는 null)를 반환합니다. 금액 조회 권한이 없으면 `workerAmount` 항목을 배열에서 제외합니다.

담당자와 작업 종류 변경값은 이력에 보존된 `projectMemberId`, `taskTypeId` 참조를 기준으로 조회 시점의 현재 사용자 이름과 작업 종류명으로 변환합니다. 이름을 이력 JSON에 별도 스냅샷으로 저장하지 않으며, 논리 보존된 멤버를 포함해 참조 대상을 찾을 수 없는 예외에만 `알 수 없는 사용자`, `알 수 없는 작업 종류`를 표시합니다.

## 9.8. Task 알림

- 신규 배정과 담당자 변경 → 새 담당자
- 담당자 변경 → 기존 담당자에게 해제 알림
- 검수 요청 → Project Owner
- 반려와 완료 → 담당자
- 삭제와 복원 → 현재 담당자

요청자와 알림 대상이 같으면 자기 알림은 생성하지 않습니다. 일반 일정·금액 수정만으로는 알림을 생성하지 않습니다.

하나의 사건에 수신자가 여러 명이면 수신자별로 Notification 행을 하나씩 생성하여 읽음 상태를 독립적으로 관리합니다. 수신자는 요청값으로 받지 않고 Task, Project Owner와 멤버십의 최신 상태에서 서버가 결정하며, Task 알림에는 직접 이동을 위한 `taskId`를 함께 기록합니다.

---

# 10. Chat 및 WebSocket API

채팅 접근·보관 정책은 [REQ-06-01](요구사항.md#req-06-01-프로젝트별-채팅방)을 따릅니다. 목록에는 조회 가능한 방만 포함합니다. 개별 방의 조회·전송·읽음 갱신·구독 시 현재 참여 권한을 검증하며, 권한 상실 시 기존 구독에도 메시지를 전달하지 않습니다. REST 요청에는 [Bearer 인증](#22-인증)을 사용합니다. 경로 ID는 양의 정수이며 형식 오류는 `400 INVALID_INPUT_VALUE`입니다. 개별 방이 없거나 접근할 수 없으면 HTTP `403 FORBIDDEN_CHAT_ACCESS`를 반환합니다.

메시지 저장·읽음 갱신은 권한 변경과 같은 순서인 Workspace Member → Project → Project Member로 잠급니다. 잠금 후 최신 참여 상태와 Project의 삭제·보관 상태를 재검증합니다. 보관 상태는 새 메시지 저장에만 제한을 적용합니다. 최초 참여와 읽음 초기화는 DB 설계 8.2를 따릅니다.

## 10.0. STOMP 연결과 구독 복구

### 연결

동일 출처의 네이티브 WebSocket `/ws`에 STOMP 1.2로 연결합니다. Spring Boot 단일 인스턴스의 내장 STOMP 브로커를 사용합니다. 브라우저는 `@stomp/stompjs`로 로그인 탭마다 연결 하나를 열어 알림과 채팅 구독을 공유합니다.

- WebSocket 요청의 `Origin`은 설정된 프론트엔드 출처와 일치해야 합니다. 값이 없거나 일치하지 않으면 HTTP 403으로 거부합니다. STOMP `CONNECT`의 `Authorization: Bearer {accessToken}`으로 인증합니다. 인증 실패 시 `UNAUTHORIZED_SESSION`으로 STOMP `ERROR`를 보내고 연결을 종료합니다.
- 양방향 heartbeat 간격은 10초입니다. 연결이 끊기면 1초부터 대기 시간을 두 배씩 늘려 최대 30초 간격으로 재연결을 시도합니다. 구독 복구가 끝나면 대기 시간을 초기화합니다.
- 연결을 다시 열기 전에 유효한 액세스 토큰을 확보합니다. 최종 세션 만료 또는 로그아웃 시 재연결과 구독을 종료합니다.

### 구독 등록 확인

클라이언트는 `CONNECTED`를 받은 뒤 `/user/queue/subscription-status`를 먼저 구독합니다. `SUBSCRIBE`에는 `destination`과 세션 내에서 고유한 문자열 `id`(UUID)를 필수로 전달하고 `ack`는 `auto`를 사용합니다. `/user/queue/chat-room-updates` 구독에는 탭에서 선택한 제작팀 ID를 양의 정수 문자열인 `workspaceId` 헤더로 전달합니다. 구독 대상은 이 제어 주소와 6.5, 10.4~10.6의 구독 주소로 제한합니다. 클라이언트 발행은 10.4의 전송 주소로 제한합니다.

서버는 세션의 인증과 대상 접근 권한을 검증하고 브로커 등록을 마친 뒤, 같은 STOMP 세션의 `/user/queue/subscription-status`로 아래의 JSON `MESSAGE`를 보냅니다. 제어 구독 자체에도 같은 형식으로 응답합니다. 다른 탭의 STOMP 세션에는 전달 대상이 되지 않습니다.

| 필드 | 타입 | 조건 |
| --- | --- | --- |
| `subscriptionId` | 문자열 | 요청 `SUBSCRIBE`의 `id` |
| `destination` | 문자열 | 요청 `SUBSCRIBE`의 `destination` |
| `status` | 문자열 | 등록 완료 시 `READY`, 거절 시 `REJECTED` |
| `errorCode` | 문자열 또는 null | `READY`는 null. `REJECTED`는 `INVALID_INPUT_VALUE`, `FORBIDDEN_WORKSPACE_ACCESS`, `FORBIDDEN_CHAT_ACCESS` 중 해당 코드 |
| `message` | 문자열 또는 null | `READY`는 null, `REJECTED`는 사용자 안내 문구 |

제어 구독의 `READY`를 받은 뒤 필요한 데이터 구독을 요청합니다. 권한 거절 시 등록을 생략하고 `REJECTED`를 보내며, 해당 채팅방·제작팀 접근은 10장의 규칙에 따라 정리합니다. 제어 구독을 등록할 수 없거나 요청의 `id` 또는 `destination`으로 응답을 식별할 수 없으면 STOMP `ERROR` 후 연결을 종료합니다. 클라이언트는 요청한 구독의 응답이 10초 동안 없으면 현재 연결을 닫고 재연결합니다.

이 절의 STOMP `ERROR` 본문은 JSON입니다. `errorCode`는 인증 실패의 `UNAUTHORIZED_SESSION`, [현재 정책 미동의](#36-정책-조회-및-동의)의 `POLICY_CONSENT_REQUIRED` 또는 구독 요청 형식 오류의 `INVALID_INPUT_VALUE`이며, `message`는 사용자 안내 문자열입니다.

### 데이터 복구

클라이언트는 데이터 구독 요청 전부터 이벤트 수신을 준비합니다. 대상 구독의 `READY`를 받은 뒤 6.3의 알림 첫 페이지·미확인 수, 10.1의 현재 조건 목록·활성 방 요약과 [10.2의 과거 메시지](#102-과거-메시지-조회)를 REST로 복구합니다. 복구 중 받은 이벤트는 조회 결과와 병합할 때까지 보관합니다. 이전 연결이나 이전 제작팀·채팅방의 늦은 응답과 이벤트는 폐기합니다. 누락 메시지를 복구하는 동안 해당 방의 전송과 읽음 갱신을 일시 중지합니다.

## 10.1. 참여 Project 채팅방 목록

GET /api/workspaces/{workspaceId}/chat-rooms

해당 제작팀의 활성 멤버가 호출합니다. 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다. 요청 본문은 없습니다.

Query:

- `keyword`: 선택. 앞뒤 공백을 제거하고 대소문자를 무시해 `projectTitle` 또는 최근 메시지 요약(`lastMessage`)의 부분 일치를 검색합니다. 생략하거나 공백만 입력하면 검색 조건을 적용하지 않습니다.
- `page`: 1 이상의 정수. 기본값은 1입니다.
- `size`: 1~100의 정수. 기본값은 20입니다.

`page`와 `size`의 형식 또는 범위 오류는 `400 INVALID_INPUT_VALUE`입니다.

검색 결과를 `lastMessageAt` 내림차순으로 정렬합니다. 메시지가 없는 방은 뒤에 배치하고, 시각이 같거나 모두 NULL이면 `projectId` 오름차순으로 정렬합니다.

`200 OK` 응답 `data`:

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `items` | 방 요약 배열 | 보정된 페이지의 채팅방 목록 |
| `page` | 정수 | 실제 반환한 페이지 |
| `size` | 정수 | 적용한 페이지 크기 |
| `totalCount` | 정수 | 검색 조건에 일치하는 전체 방 수 |

요청 페이지가 마지막 페이지를 넘으면 마지막 유효 페이지를 반환합니다. 결과가 0건이면 `page: 1`, `items: []`, `totalCount: 0`을 반환합니다.

| 방 요약 필드 | 타입 | 조건 |
| --- | --- | --- |
| `projectId` | 정수 | 양의 정수 |
| `projectTitle` | 문자열 | 프로젝트 제목 |
| `archived` | Boolean | 보관 상태 |
| `lastMessage`, `lastSenderName` | 문자열 또는 null | 최근 메시지 본문과 발신자 이름. 메시지가 없으면 null |
| `lastMessageId` | 정수 또는 null | 최근 메시지 ID. 메시지가 없으면 null |
| `lastMessageAt` | 문자열 또는 null | 최근 메시지의 ISO-8601 발신 시각. 메시지가 없으면 null |
| `lastReadMessageId` | 정수 또는 null | 현재 사용자의 읽음 위치. 위치가 없으면 null |
| `unreadCount` | 정수 | 현재 사용자의 미읽음 메시지 수. 0 이상 |

GET /api/workspaces/{workspaceId}/chat-rooms/{projectId}

Query와 요청 본문 없이 호출합니다. `200 OK`의 `data`는 해당 방의 요약입니다. URL의 `workspaceId`를 기준으로 대상 제작팀과 Project의 현재 참여 권한을 확인하므로, 알림 이동 전에 제작팀 선택을 바꾸지 않고 조회할 수 있습니다. 두 조회 모두 `lastMessageId`, `lastReadMessageId`, `unreadCount`를 같은 집계 시점에서 읽습니다.

## 10.2. 과거 메시지 조회

GET /api/projects/{projectId}/messages

요청 본문은 없습니다. Project가 속하는 제작팀과 Project의 현재 참여 권한을 확인합니다.

Query:

- `beforeMessageId`: 선택. 양의 정수
- `size`: 선택. 1~100의 정수, 기본 50

Query 형식 또는 범위 오류는 `400 INVALID_INPUT_VALUE`입니다.

`beforeMessageId`를 생략하면 최근 메시지부터 조회합니다. 지정하면 해당 ID 미만의 가장 최근 메시지를 조회합니다. 각 페이지의 `messages`는 ID 오름차순이며, 추가 페이지가 있으면 현재 페이지의 최소 ID를 `nextBeforeMessageId`로 반환합니다. 마지막 페이지는 `nextBeforeMessageId: null`, `hasMore: false`입니다.

`200 OK`의 `messages`는 [10.5 메시지 객체](#105-실시간-메시지-구독) 배열이며 대상이 없으면 빈 배열입니다. `nextBeforeMessageId`는 정수 또는 null, `hasMore`는 Boolean입니다.

~~~json
{
  "success": true,
  "data": {
    "messages": [
      {
        "chatMessageId": 5001,
        "previousMessageId": 4998,
        "projectId": 12,
        "clientMessageId": "757fdfe8-d58c-453b-adf9-c79ca2cb19be",
        "senderProjectMemberId": 45,
        "senderUserId": 2,
        "senderName": "김편집",
        "message": "가편집 완료했습니다.",
        "sentAt": "2026-09-21T10:15:00+09:00"
      }
    ],
    "nextBeforeMessageId": 5001,
    "hasMore": true
  }
}
~~~

## 10.3. 채팅 읽음 위치 갱신

미읽음 메시지가 0건이면 같은 트랜잭션에서 현재 수신자의 해당 방 `NEW_CHAT` 미확인 건에만 읽음 시각을 기록합니다. [알림 읽음 처리](#64-알림-읽음-처리)는 채팅 읽음 위치를 변경하지 않습니다.

PATCH /api/projects/{projectId}/messages/read

Query는 없습니다. 요청은 `application/json`이며 `lastReadMessageId`는 양의 정수인 필수 필드입니다.

~~~json
{
  "lastReadMessageId": 5001
}
~~~

현재 Project의 실제 메시지 ID만 허용하며 그 외에는 `400 INVALID_INPUT_VALUE`를 반환합니다. 기존 위치보다 오래된 요청은 현재 위치를 유지합니다. `200 OK`의 `data`는 [10.1 방 요약](#101-참여-project-채팅방-목록)의 `lastReadMessageId`, `lastMessageId`, `unreadCount`만 같은 집계 시점에서 반환합니다. 미읽음 집계 규칙은 [REQ-06-04](요구사항.md#req-06-04-읽지-않은-메시지)를 따릅니다.

## 10.4. 실시간 메시지 전송

WebSocket / STOMP

발행 주소:

~~~text
/app/projects/{projectId}/messages
~~~

요청:

~~~json
{
  "clientMessageId": "757fdfe8-d58c-453b-adf9-c79ca2cb19be",
  "message": "가편집 완료했습니다. 확인 부탁드립니다."
}
~~~

요청 본문은 JSON입니다. `message`는 앞뒤 공백을 제거한 후 1~2,000자인 필수 문자열입니다. `clientMessageId`는 새 메시지마다 생성하는 필수 UUID 문자열이며 비교·저장 시 소문자로 정규화합니다. 재시도에는 같은 UUID와 본문을 사용합니다.

발신 STOMP 세션의 응답 주소는 `/user/queue/chat-message-results`입니다. 응답은 `projectId`, `clientMessageId`, Boolean `success`를 포함합니다. 성공 시 [10.5 메시지 객체](#105-실시간-메시지-구독)를 `data`로 반환하고, 실패 시 문자열 `errorCode`와 사용자 안내 문자열 `message`를 반환합니다.

| 오류 코드 | 발생 조건 |
| --- | --- |
| `INVALID_INPUT_VALUE` | 요청 필드의 형식 또는 길이 오류 |
| `FORBIDDEN_CHAT_ACCESS` | Project에 접근할 수 없거나 현재 채팅방 참여 권한이 없음 |
| `CHAT_MESSAGE_ID_CONFLICT` | 같은 발신 참여자와 UUID로 다른 정규화 본문을 전송 |
| `ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN` | 보관 Project에 새 메시지 전송 |

최신 참여 권한이 유효하면 같은 발신 참여자·UUID·정규화 본문 재시도에 최초 커밋 메시지를 반환합니다. 보관 후 재시도에도 적용하며 새 이벤트는 발행하지 않습니다.

동시 전송이 UNIQUE 제약에 충돌하면 실패한 저장을 롤백한 뒤 해당 키의 최초 커밋 메시지를 재조회하여 trim한 본문에 같은 규칙을 적용합니다.

## 10.5. 실시간 메시지 구독

~~~text
/topic/projects/{projectId}
~~~

열린 방의 메시지만 구독합니다. 서버는 구독 시점과 전달 직전에 참여 권한을 확인합니다. 참여 종료·제작팀 접근 상실·Project 논리 삭제가 커밋되면 해당 구독을 무효화하고 대기 중인 메시지의 전달을 차단합니다.

수신 예:

~~~json
{
  "chatMessageId": 5003,
  "previousMessageId": 5001,
  "projectId": 12,
  "clientMessageId": "56384cf4-7ba5-4e5a-9644-87c04bb6efb4",
  "senderProjectMemberId": 45,
  "senderUserId": 2,
  "senderName": "김편집",
  "message": "수정본 업로드했습니다.",
  "sentAt": "2026-09-21T14:30:00+09:00"
}
~~~

`previousMessageId`는 같은 방에서 바로 앞에 확정된 메시지 ID이며 첫 메시지는 NULL입니다. 전송 성공 응답과 실시간 이벤트는 저장 커밋 후에 보냅니다.

`chatMessageId`, `projectId`, `senderProjectMemberId`, `senderUserId`는 양의 정수입니다. `previousMessageId`는 양의 정수 또는 null, `clientMessageId`는 UUID 문자열, `senderName`과 `message`는 문자열, `sentAt`은 ISO-8601 일시 문자열입니다.

과거 메시지 조회·전송 성공 응답·실시간 메시지는 저장된 `clientMessageId`를 포함합니다. 발신 화면은 프로젝트·발신 사용자·UUID가 일치하는 메시지의 저장을 확인하면 전송 대기 항목을 확정하고, 뒤늦게 도착한 전송 실패로 되돌리지 않습니다.

이벤트가 마지막으로 누락 없이 확보한 메시지에 연결되지 않거나 연결이 복구되면, 이벤트를 보관하고 최근 페이지부터 그 메시지까지 조회합니다. 마지막 확보 위치가 없으면 최근 페이지를 기준으로 시작합니다. 조회 결과와 대기 이벤트를 `chatMessageId`로 중복 제거하고 ID 순서로 병합합니다. 누락 구간을 채우기 전에는 복구 기준과 해당 구간을 건너뛰는 읽음 위치를 전진시키지 않습니다.

## 10.6. 참여 채팅방 요약 구독

`/user/queue/chat-room-updates`는 10.0의 `workspaceId`로 구독한 제작팀의 참여 방을 대상으로 하며 목록의 검색·페이지와 독립적입니다. 이벤트의 `workspaceId`, `projectId`는 양의 정수이고, `type`은 아래 표의 문자열입니다. `ROOM_UPDATED`와 `ROOM_STATE_CHANGED`는 같은 제작팀의 현재 접근 권한이 있는 수신자에게 전달합니다. `ROOM_REMOVED`는 해당 방의 접근을 잃은 사용자에게 기존 제작팀 구독을 통해 식별자만 전달합니다. 세션이 종료된 경우에는 재연결 후 조회로 접근 상태를 확인합니다.

| type | 발행 조건 | 추가 필드 |
| --- | --- | --- |
| ROOM_UPDATED | 메시지 저장 또는 해당 사용자의 읽음 갱신 커밋 후 | `room` (10.1의 방 요약) |
| ROOM_STATE_CHANGED | 참여 시작·재개, 보관·복원 또는 Project 제목 변경 커밋 후 | 없음 |
| ROOM_REMOVED | 참여 종료·제작팀 접근 상실·Project 논리 삭제 커밋 후 | 없음 |

상태 변경의 선후는 이벤트 도착 순서나 메시지 커서로 판단하지 않습니다. `ROOM_STATE_CHANGED`와 `ROOM_REMOVED`를 받으면 10.1의 단건 요약을 조회합니다. `ROOM_REMOVED` 수신 시 결과가 확인될 때까지 해당 방의 대화 접근·전송·읽음 갱신을 제한합니다. 단건 조회 성공 시 확인된 접근 권한과 `archived`를 적용하고, `403 FORBIDDEN_CHAT_ACCESS`면 목록·열린 대화·구독을 정리합니다. 일시적 조회 실패 시 확인 중 상태에서 재시도를 제공합니다. `ROOM_UPDATED`는 접근이 확인된 방의 메시지·읽음 집계만 갱신합니다.

제작팀을 선택할 때마다 새 조회 범위를 생성합니다. 같은 제작팀을 다시 선택해도 이전 범위의 요청 결과와 구독 이벤트는 폐기합니다. 같은 방을 연속 재조회하면 현재 범위의 마지막 요청 응답만 적용합니다. 상태 재조회 전에 시작한 목록·읽음 요청이나 대기 이벤트로 해당 방의 접근 제한을 해제하거나 보관 상태를 덮어쓰지 않습니다.

제작팀 전환 시 이전 방 상태·구독을 정리합니다. 열린 목록의 정렬·검색·페이지가 바뀔 수 있으면 현재 조건으로 목록을 다시 조회합니다. `NEW_CHAT`은 알림 API의 이벤트입니다.

재연결 시 요약 구독을 복구한 뒤 표시 중인 목록과 활성 방의 요약을 다시 조회합니다. 새 메시지 이벤트에서 확인한 ID도 방 요약의 `lastMessageId` 병합에 사용합니다. 목록·읽음 응답과 요약 이벤트의 `lastMessageId`, `lastReadMessageId`는 각각 큰 값을 유지합니다. 두 값 모두 병합한 커서와 일치하는 집계의 `unreadCount`만 적용합니다. 일치하는 집계가 없으면 10.1의 단건 요약을 다시 조회합니다. 미읽음 수는 메시지 ID 차이로 계산하지 않습니다.

---

# 11. 영상 결과물 및 YouTube 연동 API

이 절의 `VideoContent`와 `YouTubePublication`은 API·도메인 식별자이므로 유지합니다. 사용자에게 반환하는 안내 메시지와 화면 표시명은 각각 `콘텐츠`와 `YouTube 동영상`을 사용하며, `게시 이력`은 실제 상태·감사 이력에만 사용합니다. Route, DTO와 오류 코드는 이 표시명 변경으로 바꾸지 않습니다.

VideoContent 생성 요청에는 선택적으로 최초 YouTube 동영상 정보를 포함할 수 있습니다. 기존 콘텐츠에 게시물 추가, Project 연결, Project 상태 변경, 게시물별 공개 지표 동기화는 별도 요청으로 처리합니다.

동영상 등록 검증과 실제 동기화는 서버에서 API 키와 정규화한 Video ID로 [YouTube Data API의 `videos.list`](https://developers.google.com/youtube/data/reference/rest/v3/videos/list)를 호출합니다. 등록 검증은 `part=status`, 동기화는 `part=status,statistics`를 사용합니다. [`status.privacyStatus`](https://developers.google.com/youtube/data/reference/rest/v3/videos#status.privacyStatus)가 `public`일 때만 등록하거나 새 지표를 저장합니다.

대상 영상이 조회되지 않거나 `unlisted`·`private`이면 `404 YOUTUBE_VIDEO_NOT_FOUND`를 반환합니다. 대상 영상이 응답에 있으나 공개 상태 필드가 누락되거나 정의된 값이 아니면 `502 YOUTUBE_UPSTREAM_ERROR`를 반환합니다. 등록 검증에 실패하면 게시물을 생성하지 않습니다.

외부 호출 1회는 연결과 응답 수신을 합쳐 최대 5초입니다. 네트워크 오류, 타임아웃 또는 외부 HTTP 5xx에만 한 번 재시도합니다. 마지막 실패가 네트워크 오류, 타임아웃 또는 외부 HTTP 5xx이면 `503 YOUTUBE_API_UNAVAILABLE`을 반환합니다. 외부 할당량·요청 제한은 `503 YOUTUBE_QUOTA_EXCEEDED`, 잘못된 응답 형식과 그 밖의 외부 오류는 `502 YOUTUBE_UPSTREAM_ERROR`로 반환합니다. 영상 조회 불가, 할당량·요청 제한, 잘못된 응답 형식은 재시도하지 않습니다.

게시물 등록·채널 변경·생명주기 변경은 대상 `VideoContent` 행을 먼저 잠금한 뒤 게시물의 상태·버전·대체 관계를 다시 확인하고 변경합니다. 외부 등록 검증은 잠금 전에 완료합니다. [게시물 DB 정합성](데이터베이스%20설계%20및%20ERD.md#111-youtube_publications)

## 11.0. 콘텐츠 및 게시물 응답

아래 `VideoContent`는 연결된 Project 상세와 콘텐츠·게시물 변경 성공 응답에 사용합니다. ID는 양의 정수, `version`은 음이 아닌 정수입니다. 일시는 오프셋을 포함한 ISO 8601 문자열입니다. 이 절의 배열은 결과가 없으면 빈 배열입니다.

| `VideoContent` 필드 | 값 |
| --- | --- |
| `videoContentId`, `title`, `videoType`, `version` | 콘텐츠 ID, 제목 문자열, `LONG` / `SHORTS`, 콘텐츠 버전 |
| `primaryProjectId` | 대표 Project ID. 호출자가 해당 Project를 조회할 수 없으면 null |
| `connectedProjectIds`, `connectedProjectCount` | 조회 가능한 연결 Project ID 배열(오름차순), 전체 연결 수. 게시 전 삭제 가능 여부 계산에는 전체 연결 수 사용 |
| `primaryProjectHistory` | 대표 변경 이력 배열. `changedAt`·이력 ID 오름차순 |
| `publications` | 아래 `YouTubePublication` 배열. `createdAt`·`publicationId` 오름차순 |

대표 변경 이력 항목은 `fromProjectId`, `fromProjectName`, `toProjectId`, `toProjectName`, `fromProjectGroupId`, `fromProjectGroupName`, `toProjectGroupId`, `toProjectGroupName`, `changedByName`, `changedAt`, `reasonType`, `reason`을 반환합니다. 이전 Project가 없으면 해당 필드는 null입니다. 변경 당시 그룹이 없거나 그룹 이름을 확인할 수 없으면 해당 필드는 null입니다. `reasonType`은 [11.2](#112-영상-결과물의-project-연결-관리)의 사유 유형 또는 최초·시스템 이력의 null이며, `reason`은 문자열 또는 null입니다. 일반 MEMBER는 해당 변경에 연관된 모든 Project를 조회할 수 있는 이력만 받습니다. 그 이력에서도 Project 상세의 조회 범위 밖인 그룹은 ID와 이름을 null로 반환합니다.

| `YouTubePublication` 필드 | 값 |
| --- | --- |
| `publicationId`, `channelId`, `channelName`, `version` | 게시물 ID, 게시 채널 ID와 이름, 게시물 버전 |
| `youtubeVideoId`, `youtubeVideoUrl` | 정규화한 11자 ID와 `https://www.youtube.com/watch?v={youtubeVideoId}` |
| `lifecycleStatus`, `removalReason`, `supersededByPublicationId` | `CURRENT` / `SUPERSEDED` / `REMOVED`, `UNAVAILABLE` / `INCORRECT` 또는 null, 대체 게시물 ID 또는 null |
| `publishedAt`, `createdAt` | 실제 게시 일시 또는 null, 등록 일시 |
| `performance` | 동기화 전에는 null. 이후 게시물 자체의 YouTube 원본 `viewCount`, `likeCount`, `commentCount`(음이 아닌 정수 또는 null), `syncStatus`(`SUCCESS` / `ERROR`), `lastAttemptedAt`, `lastSuccessAt`(일시 또는 null), `lastErrorMessage`(공개 오류 요약 또는 null) |
| `statusHistory` | [11.4.2의 생명주기 이력](#1142-게시물-생명주기-이력) 배열 |

YouTube에서 누락된 값과 [보관 기간](데이터베이스%20설계%20및%20ERD.md#youtube-api-지표-보관-기간)이 지난 값은 해당 지표를 null로 반환합니다.

## 11.1. 영상 결과물 생성

POST /api/projects/{projectId}/video-contents

요청:

~~~json
{
  "title": "카메라 리뷰 본편",
  "videoType": "LONG",
  "initialPublication": {
    "channelId": 3,
    "youtubeVideo": "https://youtu.be/dQw4w9WgXcQ",
    "publishedAt": "2026-10-29T16:30:00+09:00"
  }
}
~~~

요청 Project를 `primaryProjectId`로 지정하고 `project_video_contents` 연결을 함께 생성합니다. 화면은 Project의 title과 defaultVideoType을 제안하지만 API 요청에서는 두 값을 필수로 전달합니다. `initialPublication`은 선택값이며 생략하거나 NULL이면 게시 전 VideoContent만 생성합니다. 값이 있으면 URL·ID, Channel과 게시 일시를 [11.3](#113-youtube-게시물-등록)에 따라 검증하고 VideoContent, Project 연결, 최초 YouTubePublication과 상태 이력을 한 트랜잭션으로 생성합니다. 어느 검증이나 저장이라도 실패하면 전체를 롤백합니다.

논리 삭제되지 않은 미보관 Project의 소유자·ACTIVE EDIT 참여자와 같은 Workspace의 활성 OWNER·ADMIN이 호출합니다. Project를 조회할 수 없으면 `404 PROJECT_NOT_FOUND`, 조회는 가능하지만 변경 권한이 없으면 `403 VIDEO_CONTENT_FORBIDDEN`, 보관 Project이면 `409 ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN`을 반환합니다.

API는 앞뒤 공백 제거 후 1~150자의 `title`과 `LONG` / `SHORTS` 중 하나인 `videoType`을 필수로 검증합니다. 필수값·형식 위반은 `400 INVALID_INPUT_VALUE`입니다. `201 Created`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)입니다. 콘텐츠와 최초 게시물의 version은 각각 0입니다. Project 상태와 성과 동기화는 자동 실행하지 않습니다.

### 11.1.1. 영상 결과물 일반 정보 수정

PATCH /api/video-contents/{videoContentId}

~~~json
{
  "title": "카메라 리뷰 쇼츠 편집본",
  "videoType": "SHORTS",
  "expectedVersion": 3
}
~~~

`title`과 `videoType` 중 하나 이상을 보냅니다. 제약은 생성과 같고, 생략한 필드는 유지하며 명시적 null을 받지 않습니다. `expectedVersion`은 필수인 음이 아닌 정수입니다. 연결된 미보관 비삭제 Project가 하나 이상 있어야 하며, 호출자는 그중 하나의 소유자·ACTIVE EDIT 참여자 또는 같은 Workspace의 활성 OWNER·ADMIN이어야 합니다. 접근 범위 밖의 콘텐츠는 `404 VIDEO_CONTENT_NOT_FOUND`, 조회만 가능한 콘텐츠는 `403 VIDEO_CONTENT_FORBIDDEN`입니다.

버전이 다르면 `409 VIDEO_CONTENT_VERSION_CONFLICT`입니다. 클라이언트는 최신 상세를 다시 조회합니다. 실제 변경 시 VideoContent의 버전만 증가시킵니다. `200 OK`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)입니다. 버전 검증 후 변경값이 없으면 기존 값을 반환합니다.

### 11.1.2. 게시 전 영상 결과물 삭제

DELETE /api/video-contents/{videoContentId}

~~~json
{
  "expectedVersion": 0
}
~~~

연결된 활성 Project 중 하나에서 소유자 또는 ACTIVE EDIT인 사용자와 Workspace OWNER·ADMIN이 호출할 수 있습니다. 서버는 최신 version을 먼저 검증한 뒤 YouTubePublication이 역사적으로 0건이고 Project 연결이 정확히 1건인지 확인합니다. 성공하면 VideoContent, 단일 `project_video_contents` 연결과 `video_content_primary_project_histories`를 한 트랜잭션에서 물리 삭제하고 갱신된 Project 상세를 반환합니다. 복원 API는 제공하지 않습니다.

`expectedVersion`은 필수인 음이 아닌 정수입니다. `200 OK`의 `data`는 [8.3의 Project 상세](#83-project-상세)입니다. 조회할 수 없는 콘텐츠는 `404 VIDEO_CONTENT_NOT_FOUND`를 반환합니다.

- 게시 이력이 한 건이라도 있으면 `409 VIDEO_CONTENT_HAS_PUBLICATIONS`
- Project 연결이 여러 건이면 `409 VIDEO_CONTENT_MULTIPLE_PROJECTS`
- version이 다르면 `409 VIDEO_CONTENT_VERSION_CONFLICT`
- 권한이 없거나 보관 Project만 연결되어 있으면 `403 VIDEO_CONTENT_FORBIDDEN`

## 11.2. 영상 결과물의 Project 연결 관리

GET /api/video-contents/{videoContentId}/project-candidates?sourceProjectId=12&keyword=&page=1&size=20

`sourceProjectId`는 필수인 양의 정수로, 호출자가 조회할 수 있고 해당 콘텐츠에 연결된 비삭제 Project의 ID입니다. 해당 관계가 없거나 조회할 수 없으면 `404 VIDEO_CONTENT_NOT_FOUND`, 미보관 기준 Project에서 연결 관리 권한이 없으면 `403 VIDEO_CONTENT_FORBIDDEN`을 반환합니다. `keyword`는 선택값이며 공백을 제거해 이름을 대소문자 구분 없이 부분 검색합니다. `page`는 양의 정수, 기본 1입니다. `size`는 1~100, 기본 20입니다. 형식 오류는 `400 INVALID_INPUT_VALUE`입니다.

`200 OK`의 `data.items`는 현재 사용자가 연결할 수 있는 같은 Workspace의 미보관 비삭제 Project 중 미연결 항목입니다. `page`, `pageSize`, `totalCount`, `totalPages`는 이 목록에만 적용합니다. 검색 결과가 없어도 `totalPages`는 1이며 범위를 넘는 페이지는 마지막 페이지로 보정합니다.

`data.connectedProjects`에는 조회 권한이 있는 현재 연결 Project를 검색·페이지와 무관하게 반환합니다. 두 목록은 `projectId` 오름차순이며 항목 필드는 `projectId`(양의 정수), `title`(문자열), `projectGroupId`(양의 정수 또는 null), `projectGroupName`(문자열 또는 null), `archived`, `connected`, `primary`, `canManage`(boolean)입니다. `canManage`는 호출자가 해당 미보관 대상 Project의 소유자·ACTIVE EDIT 참여자 또는 Workspace OWNER·ADMIN인 경우 true입니다. 보관 Project를 기준으로 조회하면 `items=[]`, `totalCount=0`이며 연결 항목의 `canManage=false`를 적용합니다.

POST /api/video-contents/{videoContentId}/projects/{projectId}

DELETE /api/video-contents/{videoContentId}/projects/{projectId}

연결·해제 본문의 `expectedVersion`은 필수인 음이 아닌 정수입니다. 호출자는 콘텐츠를 관리할 수 있고 대상 Project에서도 소유자·ACTIVE EDIT 참여자 또는 Workspace OWNER·ADMIN이어야 합니다. 대상 Project는 콘텐츠와 같은 Workspace에 속하며 논리 삭제되거나 보관된 상태이면 안 됩니다. 대표 Project와 마지막 Project 연결은 해제할 수 없습니다. 관계가 바뀌면 VideoContent version을 증가시킵니다.

- 연결 성공은 `200 OK`와 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)를 반환합니다. 실제 버전과 요청 버전이 일치하고 이미 연결되어 있으면 현재 값을 반환합니다.
- 해제 성공은 `200 OK`와 `data.videoContentId`, `data.version`을 반환합니다. 화면은 현재 Project 상세를 다시 조회합니다.
- 조회 범위 밖 또는 없는 Project·VideoContent는 `404 PROJECT_NOT_FOUND`·`404 VIDEO_CONTENT_NOT_FOUND`, 조회만 가능하면 `403 VIDEO_CONTENT_FORBIDDEN`을 반환합니다.
- 보관 Project는 `409 ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN`, 버전 충돌은 `409 VIDEO_CONTENT_VERSION_CONFLICT`를 반환합니다.
- 해제할 연결이 없으면 `409 PROJECT_NOT_LINKED_TO_VIDEO_CONTENT`, 마지막 연결이면 `409 LAST_VIDEO_CONTENT_PROJECT`, 한 개 이상 다른 연결이 있으나 대상이 대표이면 `409 PRIMARY_PROJECT_UNLINK_FORBIDDEN`을 반환합니다.

PATCH /api/video-contents/{videoContentId}/primary-project

~~~json
{
  "primaryProjectId": 12,
  "changeReasonType": "MERGED",
  "changeReason": "합본 영상의 주 제작 프로젝트 변경",
  "expectedVersion": 4
}
~~~

대표 Project는 같은 Workspace의 논리 삭제되지 않고 보관되지 않은 연결 Project 중에서만 선택할 수 있습니다. 같은 ProjectGroup 안의 변경 또는 양쪽 모두 그룹이 없는 변경은 두 Project를 모두 관리할 수 있는 프로젝트 소유자, EDIT 참여자와 Workspace OWNER·ADMIN이 수행할 수 있습니다. ProjectGroup 경계를 넘는 변경은 Workspace OWNER·ADMIN만 수행할 수 있습니다. changeReasonType은 `MERGED / CONNECTION_CORRECTION / PERFORMANCE_ATTRIBUTION / OTHER` 중 필수이고 changeReason은 모든 유형에서 255자 이하 선택값입니다.

`primaryProjectId`는 필수인 양의 정수, `expectedVersion`은 필수인 음이 아닌 정수입니다. 변경되지 않은 대표를 지정하면 버전 검증 후 현재 값을 반환합니다. `200 OK`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)입니다.

대표를 변경하면 변경 전후 Project·ProjectGroup, 사유, 변경자와 시각을 대표 이력에 기록합니다. 실제 Expense·Revenue는 기존 귀속 대상을 유지합니다.

## 11.3. YouTube 게시물 등록

POST /api/video-contents/{videoContentId}/youtube-publications

이미 존재하는 VideoContent의 재업로드, 다른 Channel 게시 또는 추가 게시 이력을 생성할 때 사용합니다. 최초 영상과 최초 게시를 함께 등록하는 일반 흐름은 11.1의 `initialPublication`을 사용합니다.

요청:

~~~json
{
  "channelId": 3,
  "youtubeVideo": "https://youtu.be/dQw4w9WgXcQ",
  "publishedAt": "2026-10-29T16:30:00+09:00",
  "supersedesPublicationId": null,
  "supersedesPublicationVersion": null
}
~~~

HTTP·HTTPS의 `youtube.com`, `www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be` 호스트에서 제공되는 `watch`, `shorts`, 단축 URL 또는 직접 입력한 Video ID를 받습니다. 입력의 앞뒤 공백을 제거하고, 추출하거나 직접 입력한 ID가 `[A-Za-z0-9_-]{11}`에 맞는지 검사합니다. 호스트 또는 ID 형식이 올바르지 않으면 `400 INVALID_YOUTUBE_VIDEO`를 반환합니다. ID의 대소문자를 보존하며 외부 조회, 중복 검사, 응답에 동일한 값을 사용합니다. 같은 Workspace 안에서 대소문자까지 일치하는 ID를 이미 등록했으면 `409 DUPLICATE_YOUTUBE_VIDEO`를 반환합니다. `channelId`를 생략하면 대표 Project의 담당 Channel을 기본값으로 사용합니다.

수정 권한은 11.1.1과 같습니다. `channelId`를 지정하면 같은 Workspace의 활성 채널이어야 하며, 기본 채널에도 같은 제약을 적용합니다. 일치하는 활성 채널이 없으면 `404 CHANNEL_NOT_FOUND`입니다. `publishedAt`은 오프셋이 포함된 ISO 8601 일시, 생략 또는 null입니다.

재업로드는 기존 게시물의 Video ID를 교체하지 않고 새 YouTubePublication으로 생성합니다. 서로 다른 Channel에는 CURRENT 게시물을 각각 둘 수 있지만 같은 VideoContent와 Channel에는 CURRENT를 최대 하나만 허용합니다. 같은 Channel의 기존 CURRENT가 있을 때는 `supersedesPublicationId`와 `supersedesPublicationVersion`을 명시하여 대체 의사를 확인해야 합니다. 값이 전달되면 대체 대상은 같은 Workspace, VideoContent와 Channel의 실제 CURRENT 게시물과 정확히 일치해야 하며, CURRENT가 없거나 ID·version이 다르면 전체 요청을 거부합니다. 등록·기존 게시물의 SUPERSEDED 전환·대체 관계 및 상태 이력 기록을 하나의 트랜잭션에서 처리합니다. 게시물 등록과 Project 상태 변경 및 성과 동기화는 서로 자동 실행하지 않습니다.

대체 ID와 버전은 각각 양의 정수와 음이 아닌 정수이며, 대체 의사가 있으면 두 값을 함께 보냅니다. 적법한 대체 대상을 찾지 못하면 `409 INVALID_PUBLICATION_REPLACEMENT`, 버전이 다르면 `409 YOUTUBE_PUBLICATION_VERSION_CONFLICT`입니다. 기존 CURRENT가 있지만 대체값을 보내지 않았으면 `409 CURRENT_PUBLICATION_EXISTS`를 반환합니다. `201 Created`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)이며 새 게시물의 `version`은 `0`입니다.

## 11.4. YouTube 게시물 일반 정보 및 생명주기 변경

PATCH /api/youtube-publications/{publicationId}

게시물 일반 정보는 Channel과 publishedAt만 수정할 수 있고 YouTube Video ID는 변경하지 않습니다. Channel 변경은 CURRENT에만 허용하고 publishedAt은 모든 상태에서 NULL을 포함해 수정할 수 있습니다.

~~~json
{
  "channelId": 4,
  "publishedAt": null,
  "expectedVersion": 2,
  "replaceCurrentPublicationId": 52,
  "replaceCurrentPublicationVersion": 1
}
~~~

`expectedVersion`은 필수인 음이 아닌 정수입니다. `channelId`는 같은 Workspace의 활성 채널 ID이며 null을 허용하지 않습니다. `publishedAt`은 오프셋을 포함한 ISO 8601 일시 또는 null입니다. 두 필드를 생략하면 각각 기존 값을 유지합니다. 게시물을 조회할 수 없으면 `404 PUBLICATION_NOT_FOUND`, 조회할 수 있지만 11.1.1의 변경 권한이 없으면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`입니다.

요청 버전이 다르면 `409 YOUTUBE_PUBLICATION_VERSION_CONFLICT`를 반환하고 클라이언트는 최신 상세를 다시 조회합니다. 실제 채널 변경은 `CURRENT`에서만 허용하며, 같은 채널의 `SUPERSEDED` 게시물이 대상 게시물을 현재 대체 대상으로 참조하면 `409 PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS`를 반환합니다. 해당 참조는 [게시물 DB 정합성](데이터베이스%20설계%20및%20ERD.md#111-youtube_publications)의 잠금 범위에서 다시 확인합니다. 차단되면 요청의 게시 일시·채널·버전과 관련 대체 관계·상태 이력을 모두 보존합니다. 기존 채널 ID를 유지하거나 게시 일시만 수정할 때는 이 제한을 적용하지 않습니다.

채널을 변경할 때 대상 Channel에 다른 CURRENT가 있으면 해당 게시물의 ID와 version으로 대체 의사를 전달합니다. 대체 ID·version의 검증과 충돌 오류는 11.3과 같습니다. Channel 변경, 기존 CURRENT의 SUPERSEDED 전환, 대체 관계·이력은 같은 트랜잭션에서 처리하고 실제로 변경된 게시물의 버전을 증가시킵니다.

`replaceCurrentPublicationId`와 `replaceCurrentPublicationVersion`은 각각 양의 정수와 음이 아닌 정수이며 대체 의사가 있을 때 함께 보냅니다. 등록·이동·복원에서 대체 확인이 필요한 경우 `409 CURRENT_PUBLICATION_EXISTS`의 `data`에 기존 CURRENT의 `publicationId`, `version`, `channelId`, `channelName`, `youtubeVideoId`를 반환합니다. 일반 정보 수정의 `200 OK`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)입니다.

### 11.4.1. 게시물 생명주기 변경

PATCH /api/youtube-publications/{publicationId}/lifecycle

상태 표시명은 CURRENT `게시 중`, SUPERSEDED `대체됨`, REMOVED `게시 종료`입니다. REMOVED로 바꿀 때는 `removalReason`에 `UNAVAILABLE` 또는 `INCORRECT`를 필수로 지정합니다.

~~~json
{
  "lifecycleStatus": "REMOVED",
  "removalReason": "UNAVAILABLE",
  "changeReason": "외부 게시 종료",
  "expectedVersion": 2,
  "replaceCurrentPublicationId": null,
  "replaceCurrentPublicationVersion": null
}
~~~

변경 권한은 11.4와 같습니다. `lifecycleStatus`에는 `REMOVED` 또는 `CURRENT`를 보냅니다. `SUPERSEDED`는 다른 게시물로 대체할 때 서버가 지정합니다. `expectedVersion`은 필수인 음이 아닌 정수이며 `changeReason`은 앞뒤 공백 제거 후 최대 255자인 선택 문자열입니다.

SUPERSEDED 또는 REMOVED를 CURRENT로 복원할 수 있습니다. 같은 Channel에 다른 CURRENT가 있으면 11.4의 대체 ID와 버전을 함께 보냅니다. 이미 CURRENT인 게시물의 복원은 `409 PUBLICATION_ALREADY_CURRENT`이며, 같은 사유로 이미 종료된 게시물을 다시 종료하면 버전을 유지합니다. 상태·종료 사유·대체 관계 변경과 생명주기 이력 기록은 하나의 트랜잭션에서 처리하며 자기 참조, 순환과 다른 Workspace·VideoContent·Channel 간 대체를 차단합니다. 외부 API의 조회 실패나 일시 오류만으로 REMOVED로 자동 변경하지 않습니다. `200 OK`의 `data`는 [11.0의 `VideoContent`](#110-콘텐츠-및-게시물-응답)입니다.

### 11.4.2. 게시물 생명주기 이력

GET /api/youtube-publications/{publicationId}/status-histories

양의 정수 `publicationId`를 받습니다. 게시물을 조회할 수 없으면 `404 PUBLICATION_NOT_FOUND`를 반환합니다. Query와 요청 본문은 없습니다.

`200 OK`의 `data`는 `changedAt` 오름차순, 동률이면 이력 ID 오름차순으로 정렬한 배열입니다. 각 항목의 필드는 다음과 같습니다.

| 필드 | 타입 및 값 |
| --- | --- |
| `fromStatus`, `toStatus` | `CURRENT` / `SUPERSEDED` / `REMOVED`. 최초 생성의 `fromStatus`는 null |
| `fromRemovalReason`, `toRemovalReason` | `UNAVAILABLE` / `INCORRECT` 또는 해당 상태에 사유가 없으면 null |
| `relatedPublicationId` | 관련 대체 게시물 ID 또는 null |
| `changedByName`, `changedAt` | 변경자 이름과 오프셋을 포함한 ISO 8601 일시 |
| `reason` | 변경 사유 문자열 또는 null |

## 11.6. YouTube 성과 동기화

POST /api/youtube-publications/{publicationId}/sync

`publicationId`는 양의 정수이며 요청 본문은 없습니다. 조회할 수 없는 게시물은 `404 PUBLICATION_NOT_FOUND`, 조회는 가능하지만 관리 권한이 없으면 `403 INSUFFICIENT_PROJECT_PERMISSIONS`를 반환합니다. 연결 Project의 소유자·활성 EDIT 참여자 또는 Workspace OWNER·ADMIN이 CURRENT 게시물을 동기화할 수 있습니다. 다른 상태에는 `409 PUBLICATION_NOT_CURRENT`를 반환합니다.

- 같은 게시물에 동시에 요청이 들어오면 하나의 외부 조회 작업과 저장 결과를 공유합니다. 가장 최근 시도가 성공했고 성공 후 60초 미만이면, 그때 공개 상태를 확인하고 저장한 지표로 응답합니다. 이 응답은 외부 API를 호출하거나 상태·시각을 갱신하지 않습니다. YouTube의 공개 상태 변경은 다음 실제 외부 조회에서 확인합니다. 가장 최근 시도가 실패했으면 60초 성공 제한을 적용하지 않습니다.
- 외부 호출을 마친 후 저장 트랜잭션에서 게시물의 CURRENT 상태와 호출을 시작한 시점의 version을 확인합니다. 다른 상태가 되면 `409 PUBLICATION_NOT_CURRENT`, CURRENT이지만 version이 바뀌면 `409 YOUTUBE_PUBLICATION_VERSION_CONFLICT`를 반환하고 이번 결과를 저장하지 않습니다. 동기화에 참여한 요청 중 하나 이상이 여전히 동기화 권한을 가질 때만 결과를 저장합니다.
- 공유 결과와 60초 이내 응답에도 요청자별 최신 접근·동기화 권한과 반환 필드 범위를 적용합니다. 실제 동기화는 `video_performances`만 갱신하며 Publication과 VideoContent version을 유지합니다.

응답: `200 OK` (`application/json`)

~~~json
{
  "success": true,
  "data": {
    "publicationId": 41,
    "viewCount": 50230,
    "likeCount": 2100,
    "commentCount": 320,
    "lastSuccessAt": "2026-09-21T15:00:00+09:00"
  }
}
~~~

| data 필드 | 타입 | 계약 |
| --- | --- | --- |
| publicationId | number | 동기화한 게시물 ID |
| viewCount, likeCount, commentCount | number 또는 null | 해당 영상의 마지막 성공 응답에 포함된 원본 공개 지표. 음이 아닌 정수이며 누락은 null |
| lastSuccessAt | string | 마지막 성공 시각, 시간대 오프셋을 포함한 ISO 8601 |

## 11.8. YouTube 관련 오류

| errorCode | HTTP | 의미 |
| --- | --- | --- |
| INVALID_YOUTUBE_VIDEO | 400 | URL / ID 형식 오류 |
| YOUTUBE_VIDEO_NOT_FOUND | 404 | API로 조회할 수 없거나 일부 공개·비공개 영상 |
| PUBLICATION_NOT_FOUND | 404 | 게시물이 없거나 요청자가 조회할 수 없음 |
| VIDEO_CONTENT_NOT_FOUND | 404 | 결과물이 없거나 요청자가 조회할 수 없음 |
| PUBLICATION_NOT_CURRENT | 409 | CURRENT가 아닌 게시물의 Channel 변경 또는 동기화 시도 |
| PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS | 409 | 같은 채널의 SUPERSEDED 게시물이 이동하려는 CURRENT 게시물을 참조 중 |
| DUPLICATE_YOUTUBE_VIDEO | 409 | 같은 Workspace에 이미 YouTubePublication으로 등록. 권한에 따라 기존 등록 위치 data 제공 |
| PROJECT_NOT_LINKED_TO_VIDEO_CONTENT | 409 | 대표 Project 또는 해제 대상 Project가 VideoContent에 연결되지 않음 |
| PRIMARY_PROJECT_UNLINK_FORBIDDEN | 409 | 현재 대표 Project 연결 해제 시도 |
| LAST_VIDEO_CONTENT_PROJECT | 409 | VideoContent의 마지막 Project 연결 해제 시도 |
| INVALID_PUBLICATION_REPLACEMENT | 409 | 자기 참조, 순환 또는 다른 VideoContent 게시물로 대체 관계 지정 |
| CURRENT_PUBLICATION_EXISTS | 409 | 같은 VideoContent와 Channel에 CURRENT 게시물이 있으나 명시적 대체 대상 누락 |
| INVALID_REMOVAL_REASON | 400 | REMOVED 상태의 종료 사유 누락 또는 허용되지 않은 값 |
| PUBLICATION_ALREADY_CURRENT | 409 | 게시 중인 동영상의 복원 요청 |
| PRIMARY_PROJECT_REASSIGNMENT_REQUIRED | 409 | Project 삭제 전 다른 활성 연결 Project로 대표 변경 필요 |
| VIDEO_CONTENT_VERSION_CONFLICT | 409 | 오래된 VideoContent version으로 변경 시도. 최신 상세 재조회 필요 |
| YOUTUBE_PUBLICATION_VERSION_CONFLICT | 409 | 오래된 YouTubePublication version으로 변경 시도 또는 성과 조회 중 게시물 version 변경. 최신 상세 재조회 필요 |
| ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN | 409 | 보관 Project 연결·해제·대표 변경 시도 |
| YOUTUBE_API_UNAVAILABLE | 503 | 외부 API 일시 장애 |
| YOUTUBE_QUOTA_EXCEEDED | 503 | 외부 API 할당량 또는 요청 제한 |
| YOUTUBE_UPSTREAM_ERROR | 502 | 외부 API 비정상 응답 |

외부 조회가 최종 실패하면 동기화 API는 위 외부 오류를 반환합니다. `404 YOUTUBE_VIDEO_NOT_FOUND`도 동기화 실패로 기록하고 보관 기간 내의 마지막 성공 지표와 게시물 생명주기를 유지합니다. 성과 조회는 성공값과 마지막 시도 시각·오류를 함께 제공합니다. 누락되거나 보관 기간이 지난 지표는 null입니다. [성과 저장 정책](데이터베이스%20설계%20및%20ERD.md#113-video_performances)

`DUPLICATE_YOUTUBE_VIDEO` 응답의 `data`는 권한에 따라 다음 형태를 사용합니다.

```json
{
  "canAccess": true,
  "videoContentId": 101,
  "contentTitle": "카메라 롱폼 리뷰 완성본",
  "projectId": 11,
  "projectTitle": "카메라 롱폼 리뷰",
  "channelName": "YMS 메인 채널"
}
```

Workspace OWNER·ADMIN은 대표 Project를 우선 이동 위치로 받고, MEMBER는 접근 가능한 연결 Project 중 대표를 우선합니다. 접근 가능한 연결 Project가 없으면 `{"canAccess": false}`만 반환하여 콘텐츠·Project 식별 정보를 노출하지 않습니다.

---

# 12. Expense 및 Revenue API

요청 Workspace의 활성 OWNER·ADMIN만 호출할 수 있습니다. 활성 MEMBER 요청은 `403 FORBIDDEN_FINANCE_ACCESS`, Workspace 접근 권한이 없는 요청은 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다. 경로의 항목 ID는 요청 Workspace와 항목 유형으로 조회합니다. 일치하는 항목이 없으면 `404 FINANCIAL_ENTRY_NOT_FOUND`를 반환합니다.

Expense와 Revenue 생성 시 `version`은 0입니다. 목록 항목과 생성·수정·무효화 성공 응답의 해당 항목은 `version`을 음이 아닌 정수로 반환합니다.

수정과 무효화 요청은 JSON 본문에 `expectedVersion`을 필수로 받습니다. 값이 없거나 음이 아닌 정수가 아니면 `400 INVALID_INPUT_VALUE`를 반환합니다. 접근 권한과 리소스 존재를 확인한 후 변경을 적용하기 전에 저장된 `version`과 비교합니다. 버전이 다르면 Expense는 `409 EXPENSE_VERSION_CONFLICT`, Revenue는 `409 REVENUE_VERSION_CONFLICT`를 반환하며 변경을 반영하지 않습니다. 실제 변경과 `version` 1 증가는 같은 트랜잭션에서 처리합니다. 버전이 일치하고 실제 변경될 값이 없는 수정 요청은 현재 `version`을 유지합니다. 버전 충돌을 받은 클라이언트는 목록을 다시 조회하여 사용자가 최신 상태에서 변경을 확인하도록 합니다.

## 12.1. Expense 목록

GET /api/workspaces/{workspaceId}/expenses

모든 Query는 선택입니다.

| Query | 적용 규칙 |
| --- | --- |
| `startDate`, `endDate` | `occurredOn` 하한·상한입니다. 실제 달력의 `YYYY-MM-DD`를 사용하고 양 끝 날짜를 포함합니다. 둘 다 있으면 시작일은 종료일 이하여야 합니다. |
| `expenseType` | [12.2절](#122-expense-등록)의 유형 코드와 일치하는 항목을 조회합니다. |
| `scopeType`, `channelId`, `projectGroupId`, `projectId` | 전달된 조건을 직접 귀속 값에 모두 적용합니다. 대상 ID는 양의 정수입니다. |
| `status` | `ACTIVE`, `VOIDED`, `ALL` 중 하나입니다. 기본값은 `ACTIVE`입니다. |
| `page`, `size` | 기본값은 각각 1과 20입니다. `size`는 1~100, `page`는 첫 페이지부터 마지막 유효 페이지까지 보정합니다. |

`occurredOn` 내림차순, 동일 날짜에는 `expenseId` 내림차순으로 정렬한 뒤 페이징합니다. `200`의 `data`는 `items`, `totalCount`, `page`, `size`입니다. `totalCount`는 필터와 일치하는 전체 건수입니다. 결과가 없으면 `items=[]`, `totalCount=0`, `page=1`을 반환합니다.

`items`의 각 항목은 다음 구조입니다. 등록·수정·무효화 성공 시 `data`에 같은 구조의 단건을 반환합니다.

~~~json
{
  "expenseId": 101,
  "scopeType": "PROJECT",
  "channelId": null,
  "projectGroupId": null,
  "projectId": 12,
  "expenseType": "STUDIO",
  "amount": "300000.00",
  "occurredOn": "2026-09-15",
  "memo": "촬영 스튜디오 대관",
  "targetName": "카메라 롱폼 리뷰",
  "targetDeleted": false,
  "status": "ACTIVE",
  "version": 0
}
~~~

귀속되지 않은 대상 ID와 빈 메모는 `null`입니다. 제작팀 직접 귀속의 `targetName`은 `제작팀`입니다. 논리 삭제된 Project에 귀속된 항목은 `targetName`에 `삭제된 프로젝트 · {기존 프로젝트명}`, `targetDeleted`에 `true`를 반환합니다. 응답 금액은 소수점 둘째 자리까지의 문자열입니다.

## 12.2. Expense 등록

POST /api/workspaces/{workspaceId}/expenses

요청:

~~~json
{
  "scopeType": "PROJECT",
  "channelId": null,
  "projectGroupId": null,
  "projectId": 12,
  "expenseType": "STUDIO",
  "amount": "300000.00",
  "occurredOn": "2026-09-15",
  "memo": "촬영 스튜디오 대관"
}
~~~

`scopeType`, `expenseType`, `amount`, `occurredOn`은 필수입니다. 대상 ID와 `memo`를 생략하면 `null`로 처리합니다. `memo`는 앞뒤 공백을 제거한 뒤 500자 이하이며 빈 값은 `null`로 저장합니다. `amount`는 `0`~`9999999999999.99` 범위의 십진 문자열이며 소수점 이하 최대 두 자리입니다. `occurredOn`은 실제 달력의 `YYYY-MM-DD`입니다.

`expenseType`은 `STUDIO`, `EQUIPMENT`, `CAST`, `OUTSOURCING`, `LICENSE`, `MATERIALS`, `ADVERTISING`, `TRANSPORT`, `OTHER` 중 하나입니다.

`scopeType`은 `WORKSPACE`, `CHANNEL`, `PROJECT_GROUP`, `PROJECT` 중 하나입니다. `WORKSPACE`는 모든 대상 ID가 `null`이어야 합니다. 나머지 귀속 단위에서는 해당 ID 하나에만 양의 정수를 보내며 대상은 요청 Workspace에 속해야 합니다. 보관 Project, 비활성 Channel, 완료·취소 ProjectGroup을 선택할 수 있습니다. 논리 삭제된 Project는 신규 귀속 대상으로 지정할 수 없습니다.

성공하면 `201`과 `ACTIVE` 항목을 반환합니다. 입력값·귀속 검증에 실패하면 `400 INVALID_INPUT_VALUE`를 반환합니다. 목록의 Query 검증에도 같은 오류 코드를 사용합니다.

## 12.3. Expense 수정

PATCH /api/workspaces/{workspaceId}/expenses/{expenseId}

본문에 12.2절의 등록 요청 필드와 `expectedVersion`을 보냅니다. 필수 여부, 필드 생략과 귀속 검증 규칙은 등록과 같습니다. 성공하면 `200`과 저장된 항목을 반환합니다.

`ACTIVE` 항목은 귀속을 변경할 수 있으며 귀속 단위와 대상 ID를 함께 갱신합니다. `VOIDED` 항목 또는 논리 삭제된 Project에 이미 귀속된 항목을 수정하면 `409 INVALID_RESOURCE_STATE`를 반환합니다. 논리 삭제된 Project에 귀속된 `ACTIVE` 항목은 조회·무효화할 수 있으며 무효화 전까지 실제 합계에 포함합니다.

## 12.4. Expense 무효 처리

POST /api/workspaces/{workspaceId}/expenses/{expenseId}/void

본문은 `{"expectedVersion": 0}` 구조입니다. 항목을 `ACTIVE`에서 `VOIDED`로 전환하며 `200`과 무효화된 항목을 반환합니다. 현재 버전으로 이미 `VOIDED`인 항목을 무효화하면 `409 INVALID_RESOURCE_STATE`를 반환합니다.

## 12.5. Revenue 목록 / 등록 / 수정 / 무효화

등록·수정과 무효화의 요청·응답은 `expenseType`, `expenseId` 대신 `revenueType`, `revenueId`를 사용합니다. 유형·식별자와 버전 충돌 오류를 제외한 규칙은 Expense와 같습니다.

~~~text
GET   /api/workspaces/{workspaceId}/revenues
POST  /api/workspaces/{workspaceId}/revenues
PATCH /api/workspaces/{workspaceId}/revenues/{revenueId}
POST  /api/workspaces/{workspaceId}/revenues/{revenueId}/void
~~~

목록은 `expenseType` 대신 `revenueType`으로 필터링하고 동일 발생일의 항목은 `revenueId` 내림차순으로 정렬합니다. `revenueType`은 `YOUTUBE_PLATFORM`, `SPONSORSHIP`, `AFFILIATE`, `MERCHANDISE`, `MEMBERSHIP`, `OTHER` 중 하나입니다.

등록 예:

~~~json
{
  "scopeType": "PROJECT_GROUP",
  "projectGroupId": 7,
  "channelId": null,
  "projectId": null,
  "revenueType": "SPONSORSHIP",
  "amount": "10000000.00",
  "occurredOn": "2026-09-01",
  "memo": "신제품 협찬 계약금"
}
~~~

Revenue에는 사용자가 입력한 실제 발생 또는 확정 금액을 저장합니다. YouTube에서 실제 받은 정산액은 `YOUTUBE_PLATFORM` Revenue로 직접 등록합니다.

ProjectGroup 상세 화면에서 Expense / Revenue를 등록·수정할 때는 `scopeType`을 `PROJECT_GROUP`으로, `projectGroupId`를 현재 상세 대상 ID로 고정합니다. 계약 예정액, 청구, 입금 여부, 미수금과 세금계산서는 이 API에서 관리하지 않습니다.

---

# 13. Settlement API

관리자 API는 현재 Workspace의 활성 OWNER·ADMIN만 호출할 수 있습니다. 활성 MEMBER에게는 `403 FORBIDDEN_FINANCE_ACCESS`, 활성 Workspace 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`를 반환합니다. Settlement ID는 요청 Workspace 안에서 조회하며 일치하는 정산이 없으면 `404 SETTLEMENT_NOT_FOUND`를 반환합니다.

재계산·초안 삭제·확정·지급 완료 요청의 JSON 본문은 `expectedVersion`(양의 정수)을 필수로 받습니다. 값이 없거나 잘못된 경우 `400 INVALID_INPUT_VALUE`를 반환합니다. 권한·존재 여부와 허용 상태를 검증한 뒤 저장 버전과 비교합니다. 버전이 다르면 변경 없이 `409 SETTLEMENT_VERSION_CONFLICT`를 반환합니다.

생성·재계산 시 후보 확정 후 정산 데이터를 저장하기 전에 [정산 DB 정책](데이터베이스%20설계%20및%20ERD.md#101-settlements)에 따라 합계를 검증합니다. 합계가 `9999999999999.99`를 넘으면 `400 INVALID_INPUT_VALUE`와 `정산 합계가 허용 범위를 초과합니다. 정산 기간을 나눠 주세요.`를 반환합니다. 이 경우 새 초안과 작업 점유는 생성하지 않으며 재계산 시 기존 초안·항목·합계·작업 점유·버전을 유지합니다.

후보 검증 이후 다른 정산이 작업을 선점하거나 작업 ID 유일 제약 충돌이 발생하면 전체를 롤백하고 `409 SETTLEMENT_TASK_CONFLICT`를 반환합니다. 재계산 실패 시 기존 초안의 항목·합계·버전을 유지합니다.

날짜는 실제 달력에 존재하는 `YYYY-MM-DD` 값이어야 하며 시작일은 종료일보다 늦을 수 없습니다. 생성과 후보 조회에서 두 날짜는 필수입니다. 날짜 형식이나 범위가 올바르지 않으면 `400 INVALID_SETTLEMENT_PERIOD`를 반환합니다.

## 13.1. 관리자 Settlement 목록

GET /api/workspaces/{workspaceId}/settlements

| Query (모두 선택) | 계약 |
| --- | --- |
| `periodStart`, `periodEnd` | 해당 기간과 하루라도 겹치는 정산을 조회합니다. 시작일만 있으면 정산 종료일의 하한, 종료일만 있으면 정산 시작일의 상한을 적용하며 각 경계를 포함합니다. |
| `workerMemberId` | 양의 정수. 요청 Workspace의 해당 작업자 정산만 조회합니다. |
| `status` | `DRAFT` / `CONFIRMED` / `PAID`. 생략하면 모든 상태를 조회합니다. |
| `page`, `size` | [13.7의 목록 페이징](#137-내-정산-조회)과 같은 규칙을 적용합니다. |

`200 OK`의 `data`는 `items`, `totalCount`, `page`, `size`입니다. 각 항목의 필드는 [13.3](#133-settlement-상세)에 따릅니다. `periodEnd` 내림차순과 `settlementId` 내림차순으로 정렬합니다. 정수·상태 형식 위반은 `400 INVALID_INPUT_VALUE`입니다.

## 13.2. Settlement 생성

POST /api/workspaces/{workspaceId}/settlements

요청:

~~~json
{
  "workerMemberId": 25,
  "periodStart": "2026-09-01",
  "periodEnd": "2026-09-30"
}
~~~

DRAFT 생성 후보:

- Task status = COMPLETED
- `completedAt`을 `Asia/Seoul`의 달력 날짜로 환산한 완료일이 시작일·종료일을 포함한 기간 안에 속함
- 요청 Workspace의 해당 작업자 Task
- REQ-08-04의 지급 대상 조건을 충족하고 다른 정산 항목에 포함되지 않음

`workerMemberId`는 같은 Workspace에 속한 멤버의 양의 정수 ID입니다. 요청 제약 위반은 `400 INVALID_INPUT_VALUE`입니다. 후보가 없으면 `409 SETTLEMENT_NO_PAYABLE_TASKS`를 반환하며 초안을 생성하지 않습니다. 성공하면 `201 Created`와 13.3의 상세를 반환합니다. 초기 `version`은 `1`입니다.

### 기간별 작업자 후보

GET /api/workspaces/{workspaceId}/settlement-candidates

Query는 `periodStart`, `periodEnd`를 필수로 받습니다. 생성 후보가 있는 작업자의 배열을 `data`에 반환합니다. 각 항목은 `workerMemberId`, `workerName`, `memberStatus`(ACTIVE / LEFT / REMOVED), `taskCount`, `totalAmount`를 포함합니다. 조회 결과는 작업을 예약하지 않습니다. `totalAmount`는 정산 저장 한도를 넘는 경우에도 조회한 작업의 합계를 소수점 둘째 자리까지 정확한 문자열로 반환합니다.

## 13.3. Settlement 상세

GET /api/workspaces/{workspaceId}/settlements/{settlementId}

`200 OK`의 `data` 필드:

- 헤더는 `settlementId`, `workerMemberId`, `workerName`, `memberStatus`, `periodStart`, `periodEnd`, `status`, `totalAmount`, `version`을 포함합니다.
- 상태 이력은 `createdByName`·`createdAt`, `confirmedByName`·`confirmedAt`, `paidByName`·`paidAt`을 사용합니다. 이름은 문자열, 일시는 오프셋을 포함한 ISO 8601입니다. 아직 실행되지 않은 단계의 값은 null입니다.
- `settlementItems`의 각 항목은 `settlementItemId`, `taskId`, `projectId`, `projectTitle`, `projectDeleted`, `taskTypeName`, `completedAt`, `amountSnapshot`을 포함합니다.
- DRAFT의 `projectTitle`은 보존된 원본 제목을 사용하고, CONFIRMED·PAID는 확정 제목 스냅샷을 사용합니다. `projectDeleted`는 모든 상태에서 현재 원본 Project의 논리 삭제 여부로 판정합니다.
- `settlementItems`는 `taskId` 오름차순입니다. 식별자와 `version`은 양의 정수, `projectDeleted`는 boolean, 금액은 소수점 둘째 자리까지의 문자열입니다. 목록 항목은 `settlementItems` 자리에 음이 아닌 정수 `taskCount`를 반환합니다.

## 13.4. DRAFT 재계산

POST /api/workspaces/{workspaceId}/settlements/{settlementId}/recalculate

DRAFT에서만 실행할 수 있습니다.

13.2의 후보 조건으로 다시 계산하되 현재 초안에 포함된 작업도 후보가 될 수 있습니다. 후보가 0건이면 초안을 빈 목록과 `0.00` 합계로 유지합니다. 성공 응답은 `settlement`(13.3 상세), `addedItems`·`removedItems`(13.3 항목 배열), `amountChanges`(`taskId`, `previousAmount`, `currentAmount` 배열), `previousTotalAmount`를 포함합니다.

### DRAFT 삭제

DELETE /api/workspaces/{workspaceId}/settlements/{settlementId}

DRAFT만 항목과 함께 삭제하며 성공 응답에 `settlementId`를 반환합니다. 다른 상태에는 `409 SETTLEMENT_NOT_DRAFT`를 반환합니다.

## 13.5. Settlement 확정

POST /api/workspaces/{workspaceId}/settlements/{settlementId}/confirm

DRAFT → CONFIRMED

요청은 확인 모달에서 검토한 상세의 `version`을 전달합니다. 버전이 일치하면 13.4와 같은 조건으로 최신 후보 전체의 작업 ID·완료 일시·지급액을 초안과 비교합니다. 차이가 있으면 변경 없이 `409 SETTLEMENT_RECALCULATION_REQUIRED`를 반환합니다. 일치하더라도 후보가 0건이면 `409 SETTLEMENT_NO_PAYABLE_TASKS`를 반환합니다.

확정 스냅샷 저장과 CONFIRMED 전환은 DB 설계 10장의 트랜잭션 규칙을 따릅니다. 성공 응답은 13.3 상세와 같은 구조입니다.

## 13.6. 지급 완료 처리

POST /api/workspaces/{workspaceId}/settlements/{settlementId}/mark-paid

CONFIRMED → PAID

실제 계좌이체를 수행하지 않고 지급 완료 여부만 기록합니다.

성공 응답은 13.3 상세와 같은 구조입니다.

### 관리자 정산 API 주요 오류

- SETTLEMENT_NOT_FOUND → 404
- SETTLEMENT_NOT_DRAFT → 409
- SETTLEMENT_NOT_CONFIRMED → 409
- SETTLEMENT_NO_PAYABLE_TASKS → 409
- SETTLEMENT_VERSION_CONFLICT → 409
- SETTLEMENT_TASK_CONFLICT → 409
- SETTLEMENT_RECALCULATION_REQUIRED → 409
- INVALID_SETTLEMENT_PERIOD → 400

## 13.7. 내 정산 조회

두 API 모두 `workspaceId`를 필수 Query Parameter로 받습니다. 해당 제작팀에서 상태가 ACTIVE이고 권한이 MEMBER인 사용자만 본인에게 귀속된 정산을 조회합니다. 사용자·작업자 식별자는 요청으로 받지 않습니다. 인증 누락·만료는 `401 UNAUTHORIZED_SESSION`, 활성 제작팀 멤버십이 없으면 `403 FORBIDDEN_WORKSPACE_ACCESS`, 해당 제작팀의 ACTIVE OWNER·ADMIN은 `403 FORBIDDEN_FINANCE_ACCESS`를 반환합니다.

`SETTLEMENT_UPDATE` 알림의 이동 전 조회에는 알림의 대상 `workspaceId`를 전달합니다. 확인과 전환 순서는 [화면 설계의 공통 알림 Drawer](./화면%20설계.md#공통-알림-drawer)를 따릅니다.

| 메서드와 경로 | Query | 성공 응답의 `data` |
| --- | --- | --- |
| `GET /api/users/me/settlements` | `workspaceId` (필수), `periodStart`, `periodEnd`, `status`, `page`, `size` (선택) | `items`, `totalCount`, `page`, `size`. 기간은 13.1의 겹침 기준을 적용하며 건수는 필터에 맞는 본인 정산만 셉니다. |
| `GET /api/users/me/settlements/{settlementId}` | `workspaceId` (필수) | 목록 필터·페이지와 독립적으로 조회한 본인 정산 한 건 |

- 목록 항목은 `settlementId`, `periodStart`, `periodEnd`, `status`(DRAFT / CONFIRMED / PAID), `taskCount`, `totalAmount`를 반환합니다.
- 목록은 `periodEnd` 내림차순, 같은 종료일에는 `settlementId` 내림차순으로 정렬한 뒤 페이징합니다. `size`는 기본 20, 범위 1~100입니다. `page`는 기본 1이며 1부터 마지막 페이지까지로 보정합니다. 결과가 없으면 `page=1`, `items=[]`를 반환합니다.
- 상세는 같은 필드와 `settlementItems`를 반환합니다. 각 항목은 `settlementItemId`, `taskId`, `projectId`, `projectTitle`, `projectDeleted`, `taskTypeName`, `completedAt`, `amountSnapshot`을 포함합니다. 프로젝트 출처와 금액 형식은 13.3을 따릅니다.
- 상세 조회 범위 밖의 ID(다른 작업자, 다른 Workspace)와 존재하지 않는 ID에는 동일하게 `404 SETTLEMENT_NOT_FOUND`를 반환합니다.

---

# 14. Analytics API

## 14.1. Project / ProjectGroup 분석 조회

GET /api/workspaces/{workspaceId}/analytics

요청 Workspace의 활성 OWNER·ADMIN만 조회할 수 있습니다. 활성 MEMBER 요청은 `403 FORBIDDEN_FINANCE_ACCESS`, Workspace 접근 권한이 없는 요청은 `403 FORBIDDEN_WORKSPACE_ACCESS`로 거부합니다.

### 요청 Query

| 필드 | 필수 | 설명 |
| --- | --- | --- |
| scopeType | Y | `PROJECT` / `PROJECT_GROUP`, 요약 범위와 비교 단위 |
| startDate | N | 재무 시작일 `YYYY-MM-DD`, 포함 |
| endDate | N | 재무 종료일 `YYYY-MM-DD`, 포함 |
| channelId | N | Project의 담당 Channel ID |
| projectGroupId | N | ProjectGroup ID. Project 조회에서는 소속 그룹을 제한 |
| projectId | N | Project ID |
| projectStatus | N | `PLANNING` / `EDITING` / `REVIEW` / `UPLOADED` / `CANCELLED` |

- 선택 필터를 AND로 적용합니다. 날짜 경계를 생략하면 해당 방향의 제한 없이 조회합니다. 기간은 재무 항목에 적용합니다.
- `PROJECT`의 상단 요약과 비교 행은 필터에 맞는 Project 자체 금액을 집계합니다. 그룹 미소속 Project도 조건에 맞으면 포함합니다.
- `PROJECT_GROUP`의 상단 요약은 기준에 맞는 그룹별 비교 행을 합산합니다. 그룹별 비교 행은 필터에 맞는 소속 Project의 금액과 포함 대상 그룹 직접 금액을 사용합니다. `channelId`, `projectId`, `projectStatus` 중 하나라도 지정하면 일치하는 소속 Project가 있는 그룹만 반환합니다. 명시한 `projectGroupId`는 일치하는 Project가 0개여도 반환합니다.
- Project의 담당 Channel·그룹·상태는 조회 시점 값을 사용하고, 삭제 Project는 삭제 당시의 값을 사용합니다.
- 잘못된 날짜 또는 역전된 기간은 `400 INVALID_DATE_RANGE`, 잘못된 분석 단위·상태·ID 형식은 `400 INVALID_FILTER_OPTION`을 반환합니다. ID는 현재 Workspace 안에서 검증하고, 다른 Workspace의 대상은 존재하지 않는 ID와 동일한 `404 CHANNEL_NOT_FOUND` / `PROJECT_GROUP_NOT_FOUND` / `PROJECT_NOT_FOUND`로 처리합니다.

### 응답 data

아래 표의 필드는 모두 반환합니다. 금액은 원 단위 소수 문자열입니다.

| 필드 | 타입 | 계약 |
| --- | --- | --- |
| scopeType | string | 적용된 분석 단위 |
| financial | Financial | 분석 단위와 필터에 따른 상단 재무 합계. 손익·ROI·수익/비용 배수는 합계 금액으로 계산 |
| revenueByType | RevenueTotal[] | 합계에 포함된 ACTIVE Revenue를 유형별로 합산 |
| projects | ProjectRow[] | 집계 대상 Project. 삭제 Project의 재무 출처 포함 |
| projectGroups | ProjectGroupRow[] | 그룹별 비교 행. `PROJECT`이면 빈 배열 |

| 타입 | 필드 |
| --- | --- |
| Financial | `actualCost`, `actualRevenue`, `profit`(각 string, 소수 2자리), `roi`, `revenueCostRatio`(각 string, 소수 6자리, 분모 0이면 null) |
| RevenueTotal | `revenueType`(REQ-09-01의 Revenue 유형), `amount`(string, 소수 2자리) |
| ProjectRow | `projectId`(number), `title`(string), `channelId`(number), `channelName`(string), `projectGroupId`(number 또는 null), `status`(Project 상태), `archived`, `deleted`(각 boolean), `financial`(Financial) |
| ProjectGroupRow | `projectGroupId`(number), `name`(string), `status`(ProjectGroup 상태), `financial`(Financial), `directFinancial`(GroupDirectFinancial). 소속 Project는 `projects[].projectGroupId`로 연결 |
| GroupDirectFinancial | `actualCost`, `actualRevenue`(각 string, 소수 2자리), `includedInTotals`(boolean) |

- 재무 계산은 [DB 설계 15장](./데이터베이스%20설계%20및%20ERD.md#15-집계-및-파생-데이터-정책)을 따릅니다. Channel·Workspace 직접 항목은 합계와 `revenueByType`에서 제외합니다. `PROJECT_GROUP`에서 선택 기간의 그룹 직접 금액은 그룹별 `directFinancial`로 반환합니다. `channelId`가 있으면 `includedInTotals=false`이며 해당 금액을 그룹·상단 합계와 `revenueByType`에서 제외합니다. `channelId`가 없으면 `projectId`와 `projectStatus` 적용 여부와 관계없이 `includedInTotals=true`이며 반환된 각 그룹의 직접 금액을 한 번 포함합니다.
- 그룹 현황의 포함 Project 수는 해당 그룹에 연결된 `projects` 중 `deleted=false`인 행의 수입니다. 삭제 Project 행은 재무 출처입니다.
- 조건에 일치하는 분석 대상이 없으면 빈 배열, 재무 합계 `0.00`, ROI·배수 null을 반환합니다.

---

# 15. 공통 오류 코드

## 인증 / 권한

| errorCode | HTTP | 설명 |
| --- | --- | --- |
| INVALID_CREDENTIALS | 401 | 로그인 실패 |
| UNAUTHORIZED_SESSION | 401 | 인증 누락 / 만료 |
| INVALID_AUTH_ORIGIN | 403 | 인증 POST 요청의 출처 불일치 |
| POLICY_CONSENT_REQUIRED | 403 | 현재 이용약관·개인정보 처리방침에 동의하지 않음 |
| AUTH_SESSION_CHANGED | 409 | 서버 세션 또는 브라우저 인증 시점이 요청을 시작할 때와 달라짐 |
| INVALID_GOOGLE_RESULT | 400 | Google 로그인 완료에 사용할 결과가 없거나 만료·사용됨 |
| POLICY_VERSION_CHANGED | 409 | 제출한 동의 버전이 현재 정책 버전과 다름 |
| INVALID_SIGNUP_TOKEN | 400 | 가입 확인 토큰 만료·재사용·부재 또는 가입 완료 |
| AUTH_RATE_LIMITED | 429 | 인증 요청 한도 초과 |
| WORKSPACE_INVITATION_RATE_LIMITED | 429 | 제작팀 초대 생성 한도 도달 |
| SERVICE_UNAVAILABLE | 503 | 요청을 접수할 수 없는 서비스 장애 |
| FORBIDDEN_WORKSPACE_ACCESS | 403 | Workspace 접근 불가 |
| FORBIDDEN_WORKSPACE_ADMIN | 403 | Workspace 관리 권한 없음 |
| FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT | 403 | Workspace 멤버 권한 변경 또는 제외 권한 없음 |
| FORBIDDEN_WORKSPACE_INVITATION | 403 | 현재 사용자가 수신한 Workspace 초대가 아님 |
| FORBIDDEN_PROJECT_ACCESS | 403 | Project 접근 불가 |
| INSUFFICIENT_PROJECT_PERMISSIONS | 403 | Project 수정 권한 없음 |
| FORBIDDEN_FINANCE_ACCESS | 403 | 재무 정보 접근 권한 없음 |
| FORBIDDEN_CHAT_ACCESS | 403 | 채팅 접근 권한 없음 |
| CHAT_MESSAGE_ID_CONFLICT | 409 | 같은 클라이언트 메시지 ID의 본문 불일치 |
| ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN | 409 | 보관 Project에 새 메시지 전송 불가 |

## 입력 / 리소스

| errorCode | HTTP | 설명 |
| --- | --- | --- |
| INVALID_INPUT_VALUE | 400 | 일반 입력 검증 실패 |
| INVALID_DATE_RANGE | 400 | 날짜 범위 오류 |
| INVALID_FILTER_OPTION | 400 | 허용되지 않은 필터 |
| RESOURCE_NOT_FOUND | 404 | 일반 리소스 없음 |
| PROJECT_NOT_FOUND | 404 | Project 없음 |
| WORKSPACE_NOT_FOUND | 404 | Workspace 없음 |
| WORKSPACE_MEMBER_NOT_FOUND | 404 | Workspace 멤버 없음 |
| PROJECT_MEMBER_NOT_FOUND | 404 | 대상 Project의 참여 이력이 없음 |
| WORKSPACE_INVITATION_NOT_FOUND | 404 | Workspace 초대 없음 |
| PROJECT_GROUP_NOT_FOUND | 404 | ProjectGroup 없음 |
| CHANNEL_NOT_FOUND | 404 | Channel 없음 |
| TASK_TYPE_NOT_FOUND | 404 | 현재 제작팀의 작업 종류 없음 |
| TASK_NOT_FOUND | 404 | Task 없음 또는 현재 Project에 속하지 않음 |
| NOTIFICATION_NOT_FOUND | 404 | 알림 없음 또는 현재 인증 사용자의 알림이 아님 |

## 충돌 / 상태 전이

| errorCode | HTTP | 설명 |
| --- | --- | --- |
| ALREADY_WORKSPACE_MEMBER | 409 | 이미 ACTIVE 상태인 Workspace 멤버 |
| PENDING_INVITATION_EXISTS | 409 | 대기 초대 중복 |
| WORKSPACE_INVITATION_NOT_PENDING | 409 | 처리할 수 없는 Workspace 초대 상태 |
| WORKSPACE_INVITATION_EXPIRED | 409 | 만료된 Workspace 초대 |
| ALREADY_PROJECT_MEMBER | 409 | 이미 Project 참여자 |
| LAST_OWNER_REQUIRED | 409 | 마지막 Workspace OWNER 변경 불가 |
| PROJECT_OWNER_CANNOT_BE_REMOVED | 409 | 현재 Project Owner 제거 불가 |
| PROJECT_OWNERSHIP_TRANSFER_REQUIRED | 409 | 멤버 제외·탈퇴 전 비삭제 Project 소유권 이전 필요 |
| PROJECT_MEMBER_STATE_CHANGED | 409 | 동시 요청으로 Project Member 또는 Owner 조건 변경, 최신 목록 재조회 필요 |
| PROJECT_VERSION_CONFLICT | 409 | Project 버전 불일치, 최신 목록 또는 상세 재조회 필요 |
| PROJECT_STATUS_NOT_ARCHIVABLE | 409 | 보관 가능한 제작 상태가 아님 |
| EXPENSE_VERSION_CONFLICT | 409 | Expense 버전 불일치, 최신 목록 재조회 필요 |
| REVENUE_VERSION_CONFLICT | 409 | Revenue 버전 불일치, 최신 목록 재조회 필요 |
| DUPLICATE_YOUTUBE_VIDEO | 409 | Workspace 내 YouTubePublication Video ID 중복 |
| CURRENT_PUBLICATION_EXISTS | 409 | 같은 VideoContent와 Channel의 CURRENT 게시물 대체 확인 필요 |
| INVALID_PUBLICATION_REPLACEMENT | 409 | 허용되지 않는 게시물 대체 관계 |
| PRIMARY_PROJECT_REASSIGNMENT_REQUIRED | 409 | Project 삭제 전 대표 Project 재지정 필요 |
| PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS | 409 | 대체 관계가 남은 CURRENT 게시물의 채널 변경 |
| CHANNEL_IN_USE | 409 | 기존 Project나 업무 데이터에서 사용 중인 Channel 삭제 불가 |
| DUPLICATE_YOUTUBE_CHANNEL_ID | 409 | 제작팀 내 YouTube 채널 ID 중복 |
| INVALID_TASK_STATUS_TRANSITION | 409 | 잘못된 Task 상태 전이 |
| TASK_ASSIGNEE_REASSIGNMENT_REQUIRED | 409 | 담당자가 ACTIVE EDIT가 아니어서 재지정 필요 |
| TASK_VERSION_CONFLICT | 409 | 다른 요청이 Task를 먼저 변경하여 최신 내용 재조회 필요 |
| TASK_ALREADY_SETTLED | 409 | 이미 정산된 Task |
| TASK_TYPE_IN_USE | 409 | 기존 작업에서 사용 중인 작업 종류 삭제 불가 |
| TASK_TYPE_NAME_DUPLICATED | 409 | 제작팀 내 작업 종류 이름 중복 |
| INACTIVE_TASK_TYPE_NAME_DUPLICATED | 409 | 같은 이름의 비활성 작업 종류 존재. 기존 항목 재활성화 안내 |
| DUPLICATE_PROJECT_GROUP_NAME | 409 | Workspace 내 정규화된 ProjectGroup 이름 중복 |
| PROJECT_ALREADY_GROUPED | 409 | 연결 요청한 Project가 이미 다른 ProjectGroup에 속함 |
| PROJECT_GROUP_CLOSED | 409 | 완료 또는 취소된 ProjectGroup에 새 Project 연결 불가 |
| PROJECT_GROUP_IN_USE | 409 | Project, Expense 또는 Revenue가 연결된 ProjectGroup 삭제 불가 |
| INVALID_RESOURCE_STATE | 409 | 현재 상태에서 수행할 수 없는 동작 |

---

# 16. 화면별 API 매핑

## SCR-01 로그인 / 회원가입

~~~text
POST /api/auth/signup
POST /api/auth/signup/confirm
POST /api/auth/login
POST /api/auth/session
POST /api/auth/logout
POST /api/auth/session-issuance
POST /api/auth/session-issuance/resolve
POST /api/auth/google/start
GET  /api/auth/google/callback
POST /api/auth/google/complete
POST /api/auth/google/confirm-email
GET  /api/auth/policy
POST /api/auth/policy/accept
~~~

## SCR-02 프로필 설정

~~~text
GET   /api/users/me/profile
PATCH /api/users/me/profile
POST  /api/auth/google/link
GET   /api/auth/google/callback
~~~

## SCR-03 Workspace 선택 / 생성 / 초대

~~~text
GET  /api/workspaces
POST /api/workspaces
GET  /api/workspaces/{workspaceId}
GET  /api/workspaces/{workspaceId}/members/{workspaceMemberId}/departure-impact
DELETE /api/workspaces/{workspaceId}/members/me
GET  /api/workspace-invitations?status=PENDING
POST /api/workspace-invitations/{id}/accept
POST /api/workspace-invitations/{id}/reject
~~~

## SCR-04 Workspace 관리

~~~text
GET/PATCH/DELETE Workspace Member API
GET/POST/DELETE Invitation API
GET/POST/PATCH/DELETE Channel API
GET/POST/PATCH/DELETE Task Type API
~~~

## SCR-05 Dashboard / Scheduler

~~~text
GET /api/workspaces/{workspaceId}/dashboard/summary
GET /api/workspaces/{workspaceId}/dashboard/operations
GET /api/workspaces/{workspaceId}/dashboard/schedule
GET /api/notifications
PATCH /api/notifications/{notificationId}/read
/user/queue/notifications
~~~

## SCR-06 ProjectGroup

~~~text
GET   /api/workspaces/{workspaceId}/project-groups
POST  /api/workspaces/{workspaceId}/project-groups
GET   /api/workspaces/{workspaceId}/project-groups/{projectGroupId}
PATCH /api/workspaces/{workspaceId}/project-groups/{projectGroupId}
DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}
POST   /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects
DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects/{projectId}
GET/POST/PATCH/VOID Expense API, scopeType=PROJECT_GROUP
GET/POST/PATCH/VOID Revenue API, scopeType=PROJECT_GROUP
~~~

## SCR-07 Project 목록 / 생성 / 보관함

~~~text
GET  /api/workspaces/{workspaceId}/projects
GET  /api/workspaces/{workspaceId}/projects/filter-options
POST /api/workspaces/{workspaceId}/projects
POST /api/projects/{projectId}/archive
DELETE /api/projects/{projectId}/archive
~~~

## SCR-08 Project 상세 / 협업

~~~text
GET/PATCH/DELETE /api/projects/{projectId}
Project Member API
GET    /api/projects/{projectId}/tasks
GET    /api/projects/{projectId}/tasks/{taskId}
POST   /api/projects/{projectId}/tasks
PATCH  /api/projects/{projectId}/tasks/{taskId}
PATCH  /api/projects/{projectId}/tasks/{taskId}/status
DELETE /api/projects/{projectId}/tasks/{taskId}
POST   /api/projects/{projectId}/tasks/{taskId}/restore
GET    /api/projects/{projectId}/tasks/{taskId}/histories
YouTube API
Chat REST / WebSocket API
~~~

## SCR-09 메신저

~~~text
GET /api/workspaces/{workspaceId}/chat-rooms
GET /api/projects/{projectId}/messages
PATCH /api/projects/{projectId}/messages/read
/app/projects/{projectId}/messages
/topic/projects/{projectId}
~~~

## SCR-10 비용 / 수익

~~~text
Expense API
Revenue API
~~~

## SCR-11A 제작팀 정산 관리

~~~text
Workspace Settlement API
~~~

## SCR-11B 내 정산

~~~text
GET /api/users/me/settlements
GET /api/users/me/settlements/{settlementId}
~~~

## SCR-12 재무 분석

~~~text
GET /api/workspaces/{workspaceId}/analytics
~~~
