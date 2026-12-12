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
- 금액과 조회수 1회당 수익 단가처럼 BigDecimal 성격의 값은 JSON에서 String으로 전달합니다.
- 실제 Revenue와 조회수 기반 예상 수익을 구분합니다.
- 예상 플랫폼 수익은 응답 시 계산할 수 있지만 DB에는 저장하지 않습니다.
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

## 2.3. 날짜와 시간

| 종류 | 형식 | 예 |
| --- | --- | --- |
| 날짜 | YYYY-MM-DD | 2026-09-21 |
| 연월 | YYYY-MM | 2026-09 |
| 날짜/시간 | ISO-8601 | 2026-09-21T14:30:00+09:00 |

## 2.4. 금액과 소수 단가

DB의 DECIMAL / Java의 BigDecimal 값을 JavaScript Number로 자동 변환하지 않도록 API에서는 String으로 전달합니다.

예:

~~~json
{
  "workerAmount": "400000.00",
  "longFormRate": "3.125000",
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
| 204 No Content | 응답 본문이 필요 없는 삭제 / 상태 해제 성공 |
| 400 Bad Request | 필드 형식, 값 범위, 날짜 관계 등 입력 검증 실패 |
| 401 Unauthorized | 인증 누락 또는 만료 |
| 403 Forbidden | 인증됐으나 해당 리소스 또는 기능 권한 없음 |
| 404 Not Found | 존재하지 않거나 접근 범위에서 찾을 수 없는 리소스 |
| 409 Conflict | 중복, 현재 상태 충돌, 잘못된 상태 전이 |
| 502 Bad Gateway | 외부 API 응답 오류 |
| 503 Service Unavailable | 외부 API 또는 서비스 일시 장애 |

---

# 3. 인증 및 내 프로필 API

## 3.1. 회원가입

POST /api/auth/signup

요청:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| email | String | Y | 이메일 형식, 최대 255자 |
| password | String | Y | 6~100자 |
| name | String | Y | 2~50자, trim 후 공백 불가 |

가입·로그인·초대는 이메일의 앞뒤 공백을 제거하고 대소문자를 무시해 계정을 식별합니다. 정규화한 이메일이 이미 등록되어 있으면 회원가입은 `DUPLICATE_EMAIL`을 반환합니다.

전문 역할은 회원가입 단계에서 받지 않고 SCR-02 프로필 설정에서 처리합니다. 예상 수익 기본 단가는 개인 프로필이 아니라 Channel 관리 API에서 설정합니다.

요청 예:

~~~json
{
  "email": "user@example.com",
  "password": "pwd123",
  "name": "김편집"
}
~~~

응답: 201 Created

~~~json
{
  "success": true,
  "message": "회원가입이 완료되었습니다.",
  "data": {
    "userId": 1,
    "email": "user@example.com",
    "name": "김편집",
    "accessToken": "eyJ...",
    "tokenType": "Bearer",
    "profileSetupRequired": true
  }
}
~~~

주요 오류:

- DUPLICATE_EMAIL → 409
- INVALID_INPUT_VALUE → 400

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
    "accessToken": "eyJ...",
    "tokenType": "Bearer",
    "profileSetupRequired": false
  }
}
~~~

로그인 실패 사유는 계정 존재 여부가 드러나지 않도록 통합합니다.

`profileSetupRequired`는 전문 역할 배열과 독립된 서버 판정값입니다. 클라이언트는 `roles.length`로 이 값을 추론하지 않고 회원가입·로그인 응답과 프로필 설정 완료 결과를 기준으로 갱신합니다.

브라우저에 저장된 인증 세션을 복원한 뒤 Workspace API에서 인증 만료가 확인되면 모든 탭의 인증 상태를 만료 처리합니다.

~~~json
{
  "success": false,
  "errorCode": "INVALID_CREDENTIALS",
  "message": "이메일 또는 비밀번호가 올바르지 않습니다.",
  "errors": null
}
~~~

## 3.3. 내 프로필 조회

GET /api/users/me/profile

응답 항목:

- userId
- email
- name
- roles

## 3.4. 내 프로필 수정

PATCH /api/users/me/profile

요청:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| name | String | N | 2~50자 |
| roles | Array(String) | N | CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER, 최소 1개 |

전문 역할은 전역 고정 Enum으로 관리하며 CREATOR를 포함한 모든 값은 담당자 검색과 업무 분류에 동일하게 사용합니다. 프로필 API는 예상 수익 단가를 조회하거나 수정하지 않습니다.

---

# 4. Workspace 및 Invitation API

## 4.1. Workspace 목록 조회

GET /api/workspaces

현재 사용자가 ACTIVE MEMBER인 Workspace를 조회합니다.

응답 항목:

- workspaceId
- name
- myRole
- activeProjectCount

## 4.2. Workspace 생성

POST /api/workspaces

요청:

~~~json
{
  "name": "YMS Media Team",
  "description": "영상 제작 운영팀"
}
~~~

생성한 사용자는 자동으로 OWNER가 됩니다.

응답: 201 Created

## 4.3. Workspace 상세 조회

GET /api/workspaces/{workspaceId}

현재 사용자의 Workspace 권한과 기본 정보를 함께 반환합니다.

## 4.4. Workspace 수정

PATCH /api/workspaces/{workspaceId}

권한:

- OWNER
- ADMIN

수정 가능:

- name
- description

## 4.5. Workspace 멤버 목록

GET /api/workspaces/{workspaceId}/members

Query:

- `status`: ACTIVE / LEFT / REMOVED / ALL, 기본 ACTIVE
- `keyword`: 이름·이메일 검색
- `professionalRole`: ALL / CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER
- `workspaceRole`: ALL / OWNER / ADMIN / MEMBER
- `page`
- `size`

여러 검색 조건은 AND로 결합하고 `professionalRole`은 사용자의 활성 전문 역할 중 하나라도 일치하면 포함합니다.

멤버 응답 항목:

- workspaceMemberId
- userId
- name
- email
- professionalRoles
- workspaceRole
- status
- joinedAt
- leftAt
- ownedProjectCount: 논리 삭제되지 않은 소유 Project 수, 보관 Project 포함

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

#18 Task 관리 구현 전 Mock의 `incompleteAssignedTaskCount`는 대상 멤버의 ACTIVE Project Member 메타에 저장된 `incompleteTaskCount`를 합산한 샘플 값입니다. Project의 전체 `taskCount - completedTaskCount`를 #53에서 새로 배분하지 않으며 실제 Task별 담당 관계를 보장하지 않습니다. #18 구현 후에는 `project_tasks.assignee_project_member_id`가 대상 Project Member이고 `status <> 'COMPLETED'`인 행을 집계하도록 교체합니다.

화면은 `isLastActiveOwner`와 `ownedProjects`를 함께 평가하여 차단 사유가 여러 개이면 한 번에 표시합니다. 이 조회 결과는 작업 가능성을 예약하지 않으며 최종 제외·탈퇴 API가 최신 상태를 다시 검증합니다.

## 4.6. Workspace 멤버 권한 변경

PATCH /api/workspaces/{workspaceId}/members/{workspaceMemberId}

요청:

~~~json
{
  "workspaceRole": "ADMIN"
}
~~~

주요 오류:

- LAST_OWNER_REQUIRED → 409
- FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT → 403
- WORKSPACE_MEMBER_NOT_FOUND → 404

OWNER만 ACTIVE 멤버의 Workspace Role을 변경할 수 있습니다. OWNER 승격을 포함해 복수 OWNER를 허용하지만 마지막 ACTIVE OWNER를 MEMBER 또는 ADMIN으로 내릴 수 없습니다.

OWNER는 다른 ACTIVE OWNER가 있을 때만 자신의 권한을 ADMIN 또는 MEMBER로 낮출 수 있습니다. 현재 사용자가 MEMBER로 변경된 이후 관리 API와 SCR-04 접근은 403으로 처리합니다.

SCR-04는 마지막 OWNER에게 불필요한 이메일 확인 절차를 요구하지 않도록 기존 4.5 멤버 목록 API를 `status=ACTIVE&workspaceRole=OWNER` 조건으로 호출해 사전 확인합니다. 별도 사전 검증 API는 추가하지 않으며, 조회와 변경 사이의 경합에 대비해 이 PATCH 요청이 `LAST_OWNER_REQUIRED`를 최종 검증합니다.

## 4.7. Workspace 멤버 제외

DELETE /api/workspaces/{workspaceId}/members/{workspaceMemberId}

실제 row 물리 삭제가 아니라 status를 REMOVED로 변경합니다.

권한 규칙:

- OWNER: 자기 자신을 제외할 수 없고 마지막 ACTIVE OWNER를 제외할 수 없으며, 그 외 ACTIVE 멤버를 제외할 수 있음
- ADMIN: 일반 MEMBER만 제외할 수 있음
- MEMBER: 제외 API 사용 불가

LEFT 또는 REMOVED 멤버에는 제외 요청을 보내지 않습니다. 자기 자신이 제작팀을 나가는 동작은 4.7.1의 전용 API를 사용합니다.

대상 멤버가 논리 삭제되지 않은 Project를 하나라도 소유하면 `409 PROJECT_OWNERSHIP_TRANSFER_REQUIRED`를 반환합니다. 보관 Project도 포함하고 논리 삭제 Project는 제외합니다. 화면의 `ownedProjectCount`는 위험 확인 전 사전 안내에 사용하지만 최종 판단은 이 요청의 서버 검증을 기준으로 합니다.

제외가 가능하면 Workspace Member를 REMOVED로 변경하면서 대상 멤버의 ACTIVE Project Member를 같은 트랜잭션에서 비활성화하고 참여 종료 시각을 기록합니다. 대상 Workspace Member와 소유 Project를 잠근 상태에서 재검증하여 소유권 이전 요청과의 경합을 차단합니다.

## 4.7.1. 현재 사용자 Workspace 탈퇴

DELETE /api/workspaces/{workspaceId}/members/me

현재 인증 사용자의 ACTIVE Workspace Member를 LEFT로 변경합니다. 화면의 제작팀 이름 재입력은 오조작을 줄이는 확인 절차이며, API는 인증 사용자와 Workspace Member의 일치 여부를 기준으로 대상을 결정합니다.

최종 처리 전에 다음 조건을 같은 트랜잭션에서 다시 검증합니다.

- 현재 사용자가 해당 Workspace의 ACTIVE 멤버인지
- 마지막 ACTIVE OWNER가 아닌지
- 논리 삭제되지 않은 소유 Project가 없는지

주요 오류:

- LAST_OWNER_REQUIRED → 409
- PROJECT_OWNERSHIP_TRANSFER_REQUIRED → 409
- WORKSPACE_MEMBER_NOT_FOUND → 404

탈퇴가 가능하면 Workspace Member를 LEFT로 변경하고 `leftAt`을 기록합니다. 대상 멤버의 ACTIVE Project Member를 같은 트랜잭션에서 비활성화하며 각 Project Member에 LEFT·`WORKSPACE_MEMBERSHIP` 이력을 추가합니다. 재초대 후 수락해도 이전 Project 소유권과 Project Member 상태를 자동 복구하지 않습니다.

응답 성공 후 클라이언트는 탈퇴 대상이 현재 선택한 Workspace이면 해당 탭의 선택을 해제하고 SCR-03에 머뭅니다. 다른 Workspace가 현재 선택되어 있으면 선택 상태를 유지합니다. 같은 Workspace를 사용하는 다른 탭에는 접근 상실을 전파합니다.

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

SCR-03은 `status=PENDING`으로 호출하며, 가입 전에 이메일로 발송된 초대도 로그인 사용자의 현재 이메일과 일치하면 반환합니다.

## 4.9. Workspace 발송 초대 목록

GET /api/workspaces/{workspaceId}/invitations

권한:

- OWNER
- ADMIN

Query:

- `status`: PENDING / ACCEPTED / REJECTED / CANCELLED / EXPIRED / ALL, 기본 PENDING
- `keyword`: 초대 이메일 검색
- `page`
- `size`

`PENDING`은 현재 시각 기준으로 만료되지 않은 초대만 반환합니다. `EXPIRED`는 DB 상태를 추가하지 않고 `status=PENDING AND expiresAt <= now` 조건으로 조회하는 파생 필터입니다. 결과는 `sentAt` 내림차순으로 정렬합니다.

응답 항목:

- invitationId
- email
- inviterName
- status
- sentAt
- expiresAt
- respondedAt

## 4.10. Workspace 초대 생성

POST /api/workspaces/{workspaceId}/invitations

요청:

~~~json
{
  "email": "editor@example.com"
}
~~~

가입 여부와 관계없이 초대할 수 있습니다.

초대 요청에는 Workspace Role을 포함하지 않으며 수락 시 항상 MEMBER로 참여합니다. ACTIVE 멤버는 초대할 수 없지만 LEFT 또는 REMOVED 멤버는 다시 초대할 수 있습니다. 재참여 수락 시 기존 Workspace Member 행을 ACTIVE로 복구하고 Workspace Role을 MEMBER로 초기화합니다.

재전송 전용 API는 제공하지 않습니다. 기존 유효한 PENDING 초대가 없을 때 같은 생성 API로 새 초대를 발송합니다.

주요 오류:

- ALREADY_WORKSPACE_MEMBER → 409
- PENDING_INVITATION_EXISTS → 409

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

초대 목록을 조회한 뒤 취소 또는 만료될 수 있으므로 수락과 거절 시점에 상태, 수신 사용자와 만료 시각을 서버에서 다시 검증합니다.

## 4.12. Workspace 초대 취소

DELETE /api/workspace-invitations/{invitationId}

권한:

- 해당 Workspace OWNER / ADMIN

현재 시각 기준으로 유효한 PENDING 초대를 CANCELLED로 변경합니다. OWNER와 ADMIN 모두 취소할 수 있으며 이미 처리되거나 만료된 초대는 변경하지 않습니다.

---

# 5. Channel 및 Task Type API

## 5.1. Channel 목록

GET /api/workspaces/{workspaceId}/channels

Query:

- activeOnly: 기본 true
- keyword

관리 화면은 비활성 Channel도 함께 표시하기 위해 `activeOnly=false`로 조회합니다. Project 생성과 일반 선택 UI는 기본값인 `activeOnly=true`를 사용합니다.

Channel의 `integrationStatus`는 다음 값을 사용합니다.

- `MANUAL`: 실제 YouTube 연동 없이 등록
- `CONNECTED`: YouTube 연동과 검증 완료
- `DISCONNECTED`: 기존 연동이 해제됨
- `ERROR`: 연동 또는 동기화 오류

응답에는 OWNER와 ADMIN에게만 `longFormRate`, `shortFormRate`를 String으로 제공합니다. 일반 프로젝트 선택용 Channel 응답과 MEMBER 응답에서는 두 필드를 반환하지 않습니다.

#36 Mock 데이터는 화면 표시 검증을 위해 `MANUAL`, `CONNECTED`, `ERROR` 상태를 모두 포함합니다.

## 5.2. Channel 생성

POST /api/workspaces/{workspaceId}/channels

요청:

~~~json
{
  "name": "테크 리뷰",
  "youtubeChannelId": "UCxxxxxxxx",
  "youtubeChannelUrl": "https://youtube.com/@example",
  "description": "메인 테크 채널",
  "longFormRate": "3.000000",
  "shortFormRate": "0.200000"
}
~~~

- `name`: 필수
- `youtubeChannelId`: 선택, null 허용
- `youtubeChannelUrl`: 선택, null 허용
- `description`: 선택, null 허용
- `longFormRate`: 선택, 0 이상·소수 6자리 이내, 미입력 시 `"0"`
- `shortFormRate`: 선택, 0 이상·소수 6자리 이내, 미입력 시 `"0"`

이름만으로 생성할 수 있으며 생성 시 실제 연동 절차를 거치지 않았으면 `integrationStatus=MANUAL`로 저장합니다. YouTube 채널 ID나 URL이 입력됐다는 이유만으로 `CONNECTED`로 변경하지 않습니다.

권한:

- OWNER
- ADMIN

응답: 201 Created

## 5.3. Channel 수정 / 비활성화 / 재활성화

PATCH /api/workspaces/{workspaceId}/channels/{channelId}

수정 가능:

- name
- youtubeChannelId
- youtubeChannelUrl
- description
- longFormRate
- shortFormRate
- active

비활성 Channel은 `active=true`로 다시 활성화할 수 있습니다. `integrationStatus`는 별도의 실제 YouTube 연동 흐름에서 관리하며 일반 정보 수정 요청이 임의로 변경하지 않습니다. 기본 단가 변경은 기존 YouTubePublication의 `appliedRevenuePerView`를 자동 변경하지 않습니다.

## 5.4. Channel 삭제

DELETE /api/workspaces/{workspaceId}/channels/{channelId}

서버는 삭제 요청 시점에 Project와 Channel을 직접 참조하는 비용·수익 등 업무 데이터의 연결 여부를 최종 확인하며, 연결 이력이 없을 때만 Channel을 물리 삭제합니다.

기존 Project나 업무 데이터에서 사용 중이면 삭제하지 않고 `409 CHANNEL_IN_USE`를 반환합니다. 화면은 삭제 불가 사유와 함께 더 이상 새 Project에서 사용하지 않으려면 비활성화하도록 안내합니다. 연결 여부 확인과 삭제는 하나의 트랜잭션에서 처리하고, 데이터베이스 외래 키도 참조 중 삭제를 제한합니다.

## 5.5. Task Type 목록

GET /api/workspaces/{workspaceId}/task-types

Query:

- activeOnly: 기본 true

관리 화면은 비활성 Task Type도 함께 표시하기 위해 `activeOnly=false`로 조회합니다. 신규 작업 생성 UI는 기본값인 `activeOnly=true`를 사용합니다.

## 5.6. Task Type 생성

POST /api/workspaces/{workspaceId}/task-types

요청:

~~~json
{
  "name": "자막"
}
~~~

Workspace 내 동일 이름은 중복 생성할 수 없습니다. 비교 전 앞뒤 공백을 제거하고 영문 대소문자를 구분하지 않습니다. 같은 이름의 비활성 Task Type이 있으면 중복 생성 오류와 함께 기존 항목 재활성화를 안내합니다.

## 5.7. Task Type 수정 / 비활성화 / 재활성화

PATCH /api/workspaces/{workspaceId}/task-types/{taskTypeId}

기본 제공 Task Type과 사용자 정의 Task Type은 모두 이름 수정, 비활성화와 재활성화가 가능합니다. 비활성 Task Type은 기존 작업 응답에서 유지하지만 신규 작업 생성 후보에서는 제외합니다.

## 5.8. Task Type 삭제

DELETE /api/workspaces/{workspaceId}/task-types/{taskTypeId}

기본 제공 Task Type과 사용자 정의 Task Type에 같은 삭제 규칙을 적용합니다. 서버는 삭제 요청 시점에 `project_tasks` 참조 여부를 최종 확인하며, 참조가 없을 때만 물리 삭제합니다.

기존 작업에서 사용 중이면 삭제하지 않고 `409 TASK_TYPE_IN_USE`를 반환합니다. 화면은 삭제 불가 사유와 함께 더 이상 새 작업에서 사용하지 않으려면 비활성화하도록 안내합니다. 사용 여부 확인과 삭제는 동시 요청으로 참조가 생기는 상황을 막을 수 있도록 하나의 트랜잭션에서 처리하고, 데이터베이스 외래 키도 참조 중 삭제를 제한합니다.

---

# 6. Dashboard 및 Notification API

## 6.1. Dashboard 요약 카드 조회

GET /api/workspaces/{workspaceId}/dashboard/summary

현재 사용자의 Workspace 내 업무 기준으로 집계합니다. 사용자 식별자와 제작팀 권한은 인증 세션 및 제작팀 멤버십에서 결정하며 Query Parameter로 전달받지 않습니다.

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

OWNER와 ADMIN은 현재 제작팀의 관리 가능 업무 범위에서 집계합니다. 일반 MEMBER는 자신이 참여한 Project와 접근 가능한 Task 범위에서 집계하며, 클라이언트가 별도 필터를 조작해도 범위를 넓힐 수 없습니다.

## 6.2. 스케줄러 조회

GET /api/workspaces/{workspaceId}/dashboard/schedule

Query:

| 필드 | 필수 | 설명 |
| --- | --- | --- |
| startDate | Y | YYYY-MM-DD |
| endDate | Y | YYYY-MM-DD |
| status | N | ALL / PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED |
| role | N | ALL / MY_TASK / CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER |
| channelId | N | Channel 필터 |
| keyword | N | Project / Task 검색, 최대 50자 |

보관된 Project와 CANCELLED Project는 기본 조회에서 제외하고 명시적인 조건에서만 포함합니다.

사용자 식별자와 제작팀 권한은 인증 세션 및 제작팀 멤버십에서 결정합니다. OWNER와 ADMIN은 현재 제작팀의 관리 가능 일정을 조회하고 MEMBER는 자신이 참여한 Project와 접근 가능한 Task 일정만 조회합니다. `role=MY_TASK`는 권한 범위를 확장하지 않으며 허용된 일정 중 현재 사용자에게 배정된 Task만 반환합니다. Workspace, 권한, 날짜 범위와 모든 필터를 적용한 뒤 `calendarEvents`와 `todayDeadlines`를 같은 기준으로 생성합니다.

`calendarEvents.workerAmount`는 Workspace OWNER·ADMIN과 해당 Project의 Owner·ACTIVE EDIT 참여자 응답에 포함합니다. VIEW 참여자에게는 자신이 담당자인 작업의 금액만 포함하고 다른 작업에서는 필드를 제거합니다. 제작팀 전체 재무 정보와 개인 정산 정보의 기존 접근 권한은 그대로 유지합니다.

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

- workspaceId: 선택
- unreadOnly: 기본 true
- limit: 기본 20, 최대 100

수신 사용자는 Query Parameter로 받지 않고 인증 세션에서 결정합니다. 응답과 `unreadCount`는 항상 현재 인증 사용자의 알림으로 제한하며, `workspaceId`는 이 범위를 넓히지 않고 자신의 알림을 관련 Workspace 기준으로만 좁힙니다. 수신자 식별자는 서버 내부 소유권 검증에 사용하고 응답에는 노출하지 않습니다.

응답:

~~~json
{
  "success": true,
  "data": {
    "unreadCount": 2,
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
        "timestamp": "2026-09-21T08:31:00+09:00",
        "read": false
      }
    ]
  }
}
~~~

각 알림은 `workspaceId`, `projectId`, `taskId`, `settlementId`, `workspaceInvitationId`를 모두 포함합니다. 대상 ID는 양의 정수 또는 null이며, 사용하지 않는 ID는 null로 반환합니다.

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

단건 읽음 처리는 인증 사용자에게 귀속된 알림만 변경합니다. 알림이 없거나 다른 사용자에게 귀속되어 있으면 존재 여부를 구분하지 않고 `404 NOTIFICATION_NOT_FOUND`를 반환합니다.

read-all은 선택적으로 workspaceId를 Query Parameter로 받을 수 있으며, 현재 인증 사용자의 알림만 읽음 처리합니다. 다른 사용자의 알림은 같은 Workspace에 있더라도 변경하지 않습니다.

## 6.5. 글로벌 실시간 알림

WebSocket / STOMP

구독 주소:

~~~text
/user/queue/notifications
~~~

CONNECT 단계에서 Access Token 인증이 필요합니다.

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

실시간 이벤트의 대상 ID는 6.3의 nullable 필드와 유형별 유효 대상 ID 계약을 동일하게 적용합니다.

---

# 7. ProjectGroup(프로젝트 그룹) API

## 7.1. ProjectGroup 목록

GET /api/workspaces/{workspaceId}/project-groups

Query:

- status
- startDate
- endDate
- keyword
- page
- size

기간 필터는 ProjectGroup 기간과 요청 기간이 하루라도 겹치면 포함합니다. 시작일 또는 종료일이 null이면 해당 방향의 제한이 없는 기간으로 취급합니다.

기본 정렬은 ACTIVE, PLANNING, COMPLETED, CANCELLED 순서이며, 같은 상태에서는 startDate 내림차순, startDate가 없으면 createdAt 내림차순으로 정렬합니다.

권한:

- OWNER
- ADMIN

## 7.2. ProjectGroup 생성

POST /api/workspaces/{workspaceId}/project-groups

요청:

~~~json
{
  "name": "신제품 카메라 협찬",
  "description": "롱폼 1편 + Shorts 2편",
  "startDate": "2026-09-01",
  "endDate": "2026-09-30",
  "projectIds": [12, 13, 14],
  "confirmContentPerformanceMove": true
}
~~~

응답: 201 Created

검증:

- name: 필수, 앞뒤 공백 제거 후 1자 이상 150자 이하
- 같은 Workspace에서 앞뒤 공백을 제거하고 영문 대소문자를 구분하지 않은 이름 중복 → 409
- projectIds: 선택, 같은 Workspace에 속하고 아직 다른 ProjectGroup에 연결되지 않은 Project만 허용
- confirmContentPerformanceMove: 선택 Project가 대표인 VideoContent의 콘텐츠 성과를 새 그룹으로 이동하는 경우의 명시적 확인값

생성 상태는 PLANNING입니다. 콘텐츠 성과 이동이 필요한데 확인값이 없으면 `409 CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED`를 반환하며 ProjectGroup을 생성하지 않습니다. 여러 Project를 선택한 경우 모든 대상을 먼저 검증하고 ProjectGroup 생성과 연결을 한 번에 반영하여 부분 적용을 금지합니다.

## 7.3. ProjectGroup 상세

GET /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

반환 정보:

- 기본 정보
- 연결 Project 요약
- ProjectGroup 직접 Expense / Revenue 목록 요약
- 연결 Project의 Channel과 상태
- 실제 비용, 실제 수익, 손익과 ROI

그룹 상세의 비용 요약은 그룹 직접 ACTIVE Expense, 소속 Project의 삭제되지 않은 Task 지급 예정 금액과 Project 직접 ACTIVE Expense를 합산합니다. 실제 수익은 그룹 직접 ACTIVE Revenue와 Project 직접 ACTIVE Revenue를 합산합니다. 비용이 0이면 ROI는 null로 반환합니다. 기간·완료일 기준의 SCR-12 재무 분석은 [14.1절](#141-project--projectgroup-분석-조회)을 따릅니다.

## 7.4. ProjectGroup 수정

PATCH /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

수정 가능:

- name
- description
- startDate
- endDate
- status

상태:

- PLANNING
- ACTIVE
- COMPLETED
- CANCELLED

COMPLETED / CANCELLED로 변경해도 Expense와 Revenue 등록 및 정정은 허용합니다. 해당 상태에는 새 Project를 연결할 수 없으며 다시 연결하려면 먼저 ACTIVE로 변경합니다.

## 7.5. ProjectGroup에 Project 연결

POST /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects

요청:

~~~json
{
  "projectIds": [12, 13],
  "confirmContentPerformanceMove": true
}
~~~

OWNER와 ADMIN만 호출할 수 있습니다. 같은 Workspace에 속하고 다른 ProjectGroup에 연결되지 않은 Project만 연결할 수 있습니다.

선택 Project가 대표인 VideoContent에 동기화된 성과 또는 계산 가능한 예상 플랫폼 수익이 있으면 확인값이 없을 때 `409 CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED`를 반환합니다. 모든 Project와 확인값 검증이 끝난 뒤 전체 연결을 한 번에 반영하며 하나라도 실패하면 일부만 연결하지 않습니다.

다른 ProjectGroup에 속한 Project의 이동은 Project 수정 API에서 projectGroupId를 변경합니다. 변경 전 사용자 확인을 거치며 Project 직접 비용·수익의 집계 대상도 함께 바뀝니다.

## 7.6. ProjectGroup에서 Project 연결 해제

DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}/projects/{projectId}?confirmContentPerformanceMove=true

Project 자체와 Project 직접 Expense / Revenue는 유지하고 projectGroupId만 null로 변경합니다.

해제 대상 Project가 대표인 VideoContent에 동기화된 성과 또는 계산 가능한 예상 플랫폼 수익이 있으면 확인값이 없을 때 `409 CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED`를 반환하고 연결을 유지합니다.

## 7.7. ProjectGroup 삭제

DELETE /api/workspaces/{workspaceId}/project-groups/{projectGroupId}

연결 Project, 직접 Expense와 직접 Revenue가 모두 없을 때만 삭제합니다. 서버가 삭제 직전에 다시 확인하며 하나라도 존재하면 409와 함께 COMPLETED 또는 CANCELLED 상태 변경을 안내합니다.

---

# 8. Project 및 Project Member API

## 8.1. Project 목록

GET /api/workspaces/{workspaceId}/projects

Query:

| 필드 | 설명 |
| --- | --- |
| status | Project 상태 |
| channelId | Channel 필터 |
| projectGroupId | ProjectGroup 필터 |
| participation | ALL / MINE, MEMBER는 항상 MINE으로 제한 |
| view | ACTIVE / ARCHIVED, 기본 ACTIVE |
| keyword | 제목·기획 내용 검색 |
| page / size | 페이징 |

일반 MEMBER는 자신에게 접근 권한이 있는 Project만 조회합니다. Workspace OWNER와 ADMIN은 전체 Project를 조회하고 participation=MINE으로 자신의 참여 Project만 좁힐 수 있습니다. 기본 정렬은 최근 수정 순이며 논리 삭제 Project는 모든 목록에서 제외합니다.

## 8.2. Project 생성

POST /api/workspaces/{workspaceId}/projects

요청:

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

title, channelId와 defaultVideoType은 필수입니다. title은 공백 제거 후 1~150자, content는 선택이며 최대 2,000자입니다. defaultVideoType은 새 VideoContent의 초기값으로 LONG / SHORTS 중 하나이고 기본 미선택입니다. status는 PLANNING / EDITING만 허용하며 누락 시 PLANNING을 사용합니다. dueDate와 plannedUploadDate는 각각 생략할 수 있지만 둘 다 있으면 dueDate가 plannedUploadDate보다 늦을 수 없습니다. 과거 날짜를 허용합니다.

projectGroupId는 null 허용입니다.

projectGroupId는 OWNER 또는 ADMIN만 지정할 수 있습니다. MEMBER가 생성하는 Project는 projectGroupId를 null로 처리하며, 기존 ProjectGroup 연결을 변경하거나 해제할 수도 없습니다.

생성 시:

- 생성자를 owner_member_id로 설정
- 생성자를 Project Member EDIT로 자동 등록
- 요청한 PLANNING 또는 EDITING 상태를 저장하고 최초 상태 이력을 기록
- VideoContent와 YouTubePublication은 자동 생성하지 않음

주요 오류:

- CHANNEL_NOT_IN_WORKSPACE → 400
- PROJECT_GROUP_NOT_IN_WORKSPACE → 400
- PROJECT_GROUP_CLOSED → 409

## 8.3. Project 상세

GET /api/projects/{projectId}

응답 핵심 구조:

~~~json
{
  "success": true,
  "data": {
    "myPermission": "EDIT",
    "workspaceRole": "MEMBER",
    "projectInfo": {
      "projectId": 12,
      "workspaceId": 1,
      "title": "카메라 리뷰",
      "channelId": 3,
      "channelName": "테크 리뷰",
      "projectGroupId": 7,
      "projectGroupName": "신제품 카메라 협찬",
      "defaultVideoType": "LONG",
      "projectStatus": "REVIEW",
      "dueDate": "2026-09-22",
      "plannedUploadDate": "2026-09-23",
      "archived": false
    },
    "projectMembers": [],
    "tasks": [],
    "videoContents": []
  }
}
~~~

일반 MEMBER인 프로젝트 비참여자는 403을 반환합니다. Workspace OWNER와 ADMIN은 Project Member가 아니어도 같은 Workspace의 모든 Project를 조회하고 관리할 수 있으며, 이 조회만으로 채팅 읽음 상태를 만들지 않습니다.

연결된 VideoContent와 YouTubePublication을 함께 반환합니다. Channel 기본 단가, revenueOption, appliedRevenuePerView와 estimatedPlatformRevenue는 Workspace OWNER와 ADMIN 응답에만 포함합니다. 일반 MEMBER에게는 YouTube 조회수·좋아요·댓글 등 공개 성과 지표만 반환합니다.

## 8.4. Project 수정

PATCH /api/projects/{projectId}

수정 가능:

- title
- content
- channelId
- projectGroupId
- defaultVideoType
- dueDate
- plannedUploadDate
- status

권한:

- Owner
- EDIT
- 필요한 Workspace 관리자

VIEW는 수정할 수 없습니다. 프로젝트 소유자와 EDIT 참여자는 기본 정보·일정·상태를 수정할 수 있고 Workspace OWNER와 ADMIN은 참여 여부와 무관하게 같은 권한을 가집니다.

projectGroupId의 지정, 변경과 null 해제는 Workspace OWNER와 ADMIN만 수행할 수 있습니다. Project Owner 또는 EDIT 권한만 가진 사용자는 다른 수정 가능 필드를 변경할 수 있더라도 projectGroupId는 변경할 수 없습니다.

ProjectGroup을 변경하면 Project 직접 Expense / Revenue와 Task 지급 금액의 그룹 집계 대상도 변경됩니다. 해당 Project가 대표인 VideoContent에 동기화된 성과 또는 계산 가능한 예상 플랫폼 수익이 있으면 콘텐츠 성과의 그룹 귀속도 이동합니다. 이 조건 중 하나라도 충족하면 클라이언트가 실제 재무와 참고용 콘텐츠 성과의 영향을 구분해 확인하고, 영향 데이터가 없으면 바로 저장합니다. COMPLETED / CANCELLED ProjectGroup은 지정할 수 없습니다.

channelId와 defaultVideoType 변경은 앞으로 생성하는 VideoContent와 YouTubePublication의 기본값에만 영향을 줍니다. 기존 결과물의 영상 유형, 게시 Channel과 적용 단가를 자동 변경하지 않습니다.

상태는 모든 값 사이의 변경을 허용하고 변경 전후 상태, 변경자와 변경 시각을 이력으로 기록합니다. UPLOADED 변경이 YouTube 연결이나 동기화를 실행하지 않으며 보관 Project를 PLANNING / EDITING / REVIEW로 변경하면 보관을 자동 해제합니다.

상세 정보 탭의 인라인 상태 변경은 같은 PATCH API에 `status`만 전달합니다. 서버는 전달되지 않은 기본 정보 필드를 기존 값으로 유지하여 다른 사용자의 제목·일정·Channel 변경을 덮어쓰지 않습니다. 현재 상태와 같은 요청은 새 이력을 만들지 않습니다.

## 8.5. Project 보관 / 보관 해제

POST /api/projects/{projectId}/archive

DELETE /api/projects/{projectId}/archive

보관은 Project 상태와 별개입니다.

UPLOADED / CANCELLED Project만 보관할 수 있습니다. 프로젝트 소유자와 Workspace OWNER / ADMIN만 호출할 수 있으며 보관 시 archived_at과 archived_by_member_id를 기록합니다.

## 8.6. Project 논리 삭제

DELETE /api/projects/{projectId}

요청 본문은 삭제할 Project가 대표인 VideoContent마다 새 대표 Project를 지정할 때 사용합니다.

~~~json
{
  "primaryProjectReassignments": [
    {
      "videoContentId": 31,
      "newPrimaryProjectId": 12
    }
  ],
  "confirmContentPerformanceMove": true
}
~~~

프로젝트 소유자와 Workspace OWNER / ADMIN만 호출할 수 있습니다. 다른 활성 연결 Project가 있는 VideoContent는 새 대표를 반드시 명시해야 하며, 후보가 하나뿐이어도 서버가 임의 이전하지 않습니다. 대표 변경과 논리 삭제는 하나의 트랜잭션으로 처리합니다. 후보가 없으면 삭제된 Project를 역사적 대표로 계속 참조하고 연결을 유지하되 활성 Project·ProjectGroup 콘텐츠 성과 집계에서 제외합니다.

새 대표가 같은 ProjectGroup에 있거나 양쪽 모두 그룹이 없으면 삭제 요청자에게 두 Project의 관리 권한이 있어야 합니다. 그룹 경계를 넘으면 Workspace OWNER 또는 ADMIN만 수행할 수 있습니다. 콘텐츠 성과 또는 계산 가능한 예상 플랫폼 수익이 다른 그룹으로 이동할 때 `confirmContentPerformanceMove`가 없으면 영향 정보를 포함한 409를 반환합니다. 하위 업무 이력과 대표 변경 이력을 유지하고 deleted_at / deleted_by_member_id를 기록합니다. 삭제 Project는 업무 목록, 보관함, 일정, 검색과 콘텐츠 성과에서 제외합니다. 재무·정산 이력과 Project 출처를 보존하며 SCR-12 합계는 [DB 설계 15장](./데이터베이스%20설계%20및%20ERD.md#15-집계-및-파생-데이터-정책)을 따릅니다.

## 8.7. Project Member 목록 및 추가 후보 조회

GET /api/projects/{projectId}/members

현재 Project의 활성 참여자를 먼저 반환하고 현재 참여 종료자는 별도 목록으로 구분합니다. 공통 Project 헤더를 구성할 `projectTitle`, `channelName`, `ownerName`, `status`와 함께 이름, 이메일, 전문 역할, EDIT / VIEW 권한, 참여 상태, 소유자 여부, 현재 Workspace Member 상태(`ACTIVE / LEFT / REMOVED`), 현재 참여·종료 시각을 제공합니다. Project 참여자와 Workspace OWNER / ADMIN이 조회할 수 있습니다. 화면은 현재 참여 종료자라도 Workspace Member가 ACTIVE일 때만 재참여 동작을 제공해야 합니다.

Task 담당자 후보를 조회할 때는 `active=true&permissionLevel=EDIT` 조건을 사용합니다. 이 목록은 #18의 Task 생성·수정 화면에서 재사용하며 VIEW와 참여 종료 사용자는 기존 담당 이력에만 표시합니다.

GET /api/projects/{projectId}/member-candidates

같은 Workspace의 ACTIVE Member 중 현재 ACTIVE Project Member가 아닌 사용자를 반환합니다. 현재 비활성 Project Member인 멤버에는 기존 `projectMemberId`를 함께 제공하여 재참여임을 구분합니다.

GET /api/projects/{projectId}/members/{projectMemberId}/histories

Project Owner와 Workspace OWNER / ADMIN만 호출할 수 있습니다. Project Member의 BASELINE·참여·재참여·권한 변경·참여 종료 이력과 해당 멤버가 이전 또는 신규 Owner였던 소유권 이전 이력을 시간순으로 조합해 반환합니다. 화면 응답에는 처리자 이름을 제공하되 이메일은 포함하지 않습니다.

기존 Project Member의 BASELINE은 기존 `joinedAt`, 현재 권한·활성 상태와 SYSTEM 처리자를 사용합니다. 알 수 없는 과거 권한 변경이나 재참여는 생성하지 않습니다.

### Project Member 변경 API 공통 동시성 규칙

Project Member 추가·재참여·권한 변경·제외·소유권 이전과 Workspace 멤버 제외·탈퇴는 Workspace 단위 직렬화 경계에서 처리합니다. 실제 데이터베이스에서는 관련 `workspace_members`를 ID 오름차순으로 잠그고 `video_projects`, `project_members`를 각각 ID 오름차순으로 잠급니다.

각 요청은 잠금 이후 요청자 권한, Workspace Member 상태, Project 보관·삭제 상태와 Project Member의 최신 상태를 다시 검증합니다. 저장 직전에는 `video_projects.owner_member_id`가 같은 Project의 ACTIVE EDIT Project Member를 가리키는지 재검증합니다. 먼저 완료된 요청으로 조건이 달라졌으면 현재 요청 전체를 롤백하고 최신 목록 재조회가 필요한 409를 반환합니다.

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

한 명만 추가할 때도 길이 1의 `workspaceMemberIds` 배열을 사용합니다. Workspace에 속하지 않은 사용자, 비활성 Workspace Member 또는 이미 ACTIVE인 Project Member를 직접 추가할 수 없습니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 추가할 수 있습니다. 화면에서는 제작팀 초대와 혼동하지 않도록 `참여자 추가`로 표시하며 검색 결과가 없으면 새 멤버 초대를 제작팀 관리자에게 요청하도록 안내합니다.

요청 대상 전체를 공통 직렬화·잠금 경계에서 검증한 뒤 하나의 트랜잭션으로 추가합니다. 한 명이라도 검증에 실패하면 아무도 추가하지 않고 충돌 대상을 반환합니다. 현재 참여 종료 상태이면 기존 Project Member를 재활성화하고 요청 권한과 새 참여 시각을 기록하며 `leftAt`을 비웁니다.

EDIT로 재참여하면 여전히 같은 Project Member를 담당자로 참조하는 미완료 Task의 담당 자격이 자동 회복됩니다. 응답에는 `restoredIncompleteTaskCount`를 포함하여 화면이 영향을 안내할 수 있게 합니다. 다른 담당자로 변경된 Task와 완료 Task는 변경하지 않으며 VIEW 재참여는 담당 자격을 회복하지 않습니다.

최초 추가는 JOINED, 기존 Project Member 재활성화는 REJOINED 이력을 같은 트랜잭션에서 기록합니다.

## 8.9. Project Member 권한 수정

PATCH /api/projects/{projectId}/members/{projectMemberId}

요청:

~~~json
{
  "permissionLevel": "VIEW"
}
~~~

현재 Owner의 Project Member를 VIEW로 내릴 수 없습니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 권한을 변경할 수 있습니다. EDIT 참여자는 참여자와 권한을 조회할 수 있지만 변경할 수 없습니다.

VIEW에서 EDIT로 변경하는 요청은 즉시 처리할 수 있습니다. EDIT에서 VIEW로 변경해도 기존 Task 담당자 참조는 보존하며, 미완료 Task에는 담당자 재지정 필요 상태를 응답합니다.

성공한 변경은 PERMISSION_CHANGED 이력을 같은 트랜잭션에서 기록합니다.

## 8.10. Project Member 제거

DELETE /api/projects/{projectId}/members/{projectMemberId}

현재 Owner는 제거할 수 없습니다.

프로젝트 소유자와 Workspace OWNER / ADMIN만 제거할 수 있습니다.

제거는 Project Member를 삭제하지 않고 비활성화하여 `leftAt`을 기록합니다. 기존 Task 담당자 참조와 완료 이력은 보존하며 미완료 Task에는 담당자 재지정 필요 상태를 응답합니다. Workspace OWNER·ADMIN이 자신의 Project Member를 제거해도 Workspace 관리 권한은 유지되지만 프로젝트 채팅 참여는 종료됩니다.

성공한 제거는 LEFT 이력을 같은 트랜잭션에서 기록합니다. Workspace 제외·탈퇴로 비활성화된 경우 `changeSource=WORKSPACE_MEMBERSHIP`을 사용합니다.

## 8.11. Project Owner 이전

POST /api/projects/{projectId}/transfer-owner

요청:

~~~json
{
  "newOwnerProjectMemberId": 45
}
~~~

현재 Project 소유자와 Workspace OWNER / ADMIN만 논리 삭제되지 않은 Project의 소유권을 이전할 수 있습니다. 새 Owner는 같은 Project의 다른 ACTIVE EDIT Project Member여야 합니다. 보관 Project에서도 이 조건을 만족하는 소유권 이전만 허용하고 보관 상태는 유지합니다.

VIEW 참여자, 참여 종료 사용자나 Project 미참여자를 자동 추가·재활성화·승격하지 않습니다. 화면에서는 대상 이름과 이메일 및 이전 영향을 표시하고 대상 이메일을 정확히 입력한 경우에만 요청을 전송합니다.

응답 성공 후 기존 Owner는 일반 EDIT Member로 남습니다.

소유권 변경과 `project_owner_histories` 추가는 같은 트랜잭션에서 처리합니다. 제외 요청은 공통 잠금 순서에 따라 커밋 직전에 남은 비삭제 소유 Project를 다시 검증합니다. 초기 범위에는 일괄 이전 API를 추가하지 않습니다.

보관된 Project의 8.8~8.10 변경 API는 `INVALID_RESOURCE_STATE`를 반환합니다. 8.11 소유권 이전과 참여자·감사 이력 조회는 허용합니다.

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

Query:

- keyword: 작업 내용, 작업 종류 또는 담당자 이름
- taskTypeId
- assigneeProjectMemberId
- status
- mineOnly
- deletedState: ACTIVE / DELETED, 기본 ACTIVE
- anchorTaskId: 직접 이동할 Task ID
- page: 기본 0
- size: 기본 20

`deletedState=ACTIVE`의 기본 정렬은 `createdAt DESC, taskId DESC`입니다. 상태 변경으로 목록 위치가 바뀌지 않게 하여 조작 직후 같은 작업을 계속 추적할 수 있도록 하며, 상태별 우선 확인은 `status` 필터와 대시보드 요약으로 제공합니다. `deletedState=DELETED`는 `deletedAt DESC, taskId DESC`로 정렬합니다. 일반 작업과 삭제된 작업은 화면에서 각각 독립된 Query와 페이지 상태를 사용합니다.

응답에는 현재 상태, 담당 자격 이상 사유, 최근 반려 정보, version과 현재 사용자가 수행할 수 있는 액션을 포함합니다. 전체 변경 이력은 9.7의 별도 API로 조회합니다.

`deletedState=ACTIVE`는 논리 삭제되지 않은 작업만, `deletedState=DELETED`는 논리 삭제된 작업만 반환합니다. 활성 작업과 삭제된 작업을 한 응답에 섞는 ALL 값은 제공하지 않습니다. 두 목록은 필터와 페이지 상태를 독립적으로 관리합니다.

`anchorTaskId`가 있으면 서버는 `page` 대신 현재 `size`와 기본 정렬을 기준으로 대상 작업이 포함된 페이지를 계산해 반환합니다. 일반 필터가 대상 작업을 제외하는 경우 직접 이동을 우선하여 해당 페이지를 반환하고 응답 메타데이터에 `filtersOverridden=true`를 포함합니다. 화면은 작업 필터 Query를 제거하고 필터 초기화 안내를 표시합니다. 사용자가 직접 이전·다음 페이지를 선택한 뒤에는 클라이언트가 `anchorTaskId`를 보내지 않고 선택한 `page`로 일반 목록을 조회합니다. `anchorTaskId`가 요청한 Project 또는 `deletedState` 범위에 없거나 처리 중 상태가 바뀌면 `anchorMatched=false`를 반환하며 클라이언트는 9.1.1 단건 조회로 최신 상태를 다시 확인합니다.

### 9.1.1. Task 단건 조회와 직접 이동

GET /api/projects/{projectId}/tasks/{taskId}

논리 삭제 여부와 관계없이 현재 Project에서 조회 가능한 Task 한 건을 반환합니다. 금액 필드와 변경 가능 액션은 9장의 공통 권한 규칙에 따라 마스킹합니다.

대시보드·캘린더에서 `taskId`로 직접 진입하면 클라이언트는 먼저 단건 조회로 접근 가능 여부와 삭제 상태를 확인합니다. 활성 작업이면 `deletedState=ACTIVE`, 삭제된 작업이면 `deletedState=DELETED`와 `anchorTaskId`를 사용해 목록을 조회합니다. 삭제된 작업이면 접이식 영역을 자동으로 엽니다. 알림 선택의 사전 확인과 이동은 [화면 설계의 공통 알림 Drawer](./화면%20설계.md#공통-알림-drawer)를 따릅니다.

Task가 존재하지 않거나 요청한 Project에 속하지 않거나 현재 사용자가 조회할 수 없으면 리소스 존재 여부를 구분하지 않고 `TASK_NOT_FOUND`를 반환합니다. 작업 관리 화면에서 이 응답을 받으면 현재 화면에서 `요청한 작업을 확인할 수 없습니다.`라고 안내합니다.

## 9.2. Task 생성

POST /api/projects/{projectId}/tasks

요청:

| 필드 | 타입 | 필수 | 제약 |
| --- | --- | --- | --- |
| taskTypeId | Long | Y | 같은 Workspace의 활성 Task Type |
| assigneeProjectMemberId | Long | Y | ACTIVE EDIT Project Member |
| content | String | N | 앞뒤 공백 제거 후 1~150자, 빈 문자열은 null 처리 |
| startDate | String | N | YYYY-MM-DD |
| endDate | String | N | YYYY-MM-DD |
| workerAmount | String | Y | 0 이상 |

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

생성 상태는 WAITING입니다.

전문 역할은 검증하지 않으며 프로필 표시와 담당자 검색·필터에만 사용합니다. 생성 성공 시 `CREATED` 작업 이력을 함께 저장합니다.

Project dueDate 이후의 endDate는 저장을 허용하되 응답 warning에 정확한 Project 마감일을 제공합니다. 화면은 요청 전 사용자 확인도 수행합니다.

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
- Project dueDate 이후 → 저장 허용, 응답 warning 제공 가능
- WAITING / PROGRESS 상태에서만 일반 수정 허용
- 현재 작업의 비활성 Task Type은 그대로 유지할 수 있지만 다른 Task Type으로 변경할 때는 활성 Task Type만 선택 가능
- 담당자는 현재 Project의 ACTIVE EDIT Project Member만 지정 가능
- 실제 값이 변경된 필드만 한 개의 UPDATED 이력으로 기록
- 담당자 변경 시 기존 담당자와 새 담당자에게 알림. 요청자 자신에게 보내는 자기 알림은 생략
- version 불일치 → TASK_VERSION_CONFLICT 409

`expectedVersion`은 값 비교보다 먼저 검증합니다. 오래된 version이면 정규화된 요청값이 현재 값과 같더라도 `TASK_VERSION_CONFLICT`를 반환하고 화면은 최신 작업 목록을 다시 조회합니다.

version이 일치하고 정규화 후 실제 변경 필드가 없으면 성공으로 처리하되 현재 Task를 그대로 반환합니다. 이 경우 version과 updatedAt을 바꾸지 않고 `UPDATED` 이력, 알림, 집계 재계산을 수행하지 않습니다.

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

논리 삭제되지 않은 작업이 하나 이상이고 마지막 미완료 작업을 COMPLETED로 바꾼 경우, Project가 UPLOADED / CANCELLED가 아니면 응답에 선택적 Project 상태 전환 안내를 포함합니다. Task 상태 변경과 Project 상태 변경은 별도 요청이며 자동으로 연동하지 않습니다.

잘못된 상태 전이:

- INVALID_TASK_STATUS_TRANSITION → 409
- TASK_ASSIGNEE_REASSIGNMENT_REQUIRED → 409
- TASK_VERSION_CONFLICT → 409

## 9.5. Task 논리 삭제

DELETE /api/projects/{projectId}/tasks/{taskId}

요청은 `expectedVersion`을 전달합니다. Task 상태와 관계없이 논리 삭제할 수 있으며 정산으로 인한 변경 제한은 9장의 공통 규칙을 따릅니다.

성공 시 deleted_at / deleted_by_member_id를 기록하고 version을 증가시키며 `DELETED` 이력을 추가합니다. 삭제된 작업은 일반 목록, 일정, 작업 수, 완료 수, 작업자 지급 예정 금액, ProjectGroup 비용, 미완료 작업 수와 검수 요청 집계에서 제외합니다. 영구 삭제 API는 제공하지 않습니다.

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

## 9.7. Task 변경 이력

GET /api/projects/{projectId}/tasks/{taskId}/histories

이력 이벤트:

- CREATED
- UPDATED
- STATUS_CHANGED
- REJECTED
- DELETED
- RESTORED

응답은 이벤트, 이전·이후 상태, 변경 필드의 이전·변경 값, 반려 사유, 처리자와 처리 시각을 제공합니다. 금액 변경 값은 현재 금액 조회 권한에 따라 제거합니다.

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

채팅 접근·보관 정책은 REQ-06-01을 따릅니다. 목록에는 조회 가능한 방만 포함합니다. 개별 방의 조회·전송·읽음 갱신·구독 시 현재 참여 권한을 검증하며, 권한 상실 시 기존 구독에도 메시지를 전달하지 않습니다. 접근 불가 시 `FORBIDDEN_CHAT_ACCESS`를 반환합니다.

메시지 저장·읽음 갱신은 권한 변경과 같은 순서인 Workspace Member → Project → Project Member로 잠급니다. 잠금 후 최신 참여 상태와 Project의 삭제·보관 상태를 재검증합니다. 보관 상태는 새 메시지 저장에만 제한을 적용합니다. 최초 참여와 읽음 초기화는 DB 설계 8.2를 따릅니다.

## 10.1. 참여 Project 채팅방 목록

GET /api/workspaces/{workspaceId}/chat-rooms

Query:

- `keyword`: 선택. 앞뒤 공백을 제거하고 대소문자를 무시해 `projectTitle` 또는 최근 메시지 요약(`lastMessage`)의 부분 일치를 검색합니다. 생략하거나 공백만 입력하면 검색 조건을 적용하지 않습니다.
- `page`: 1부터 시작하며 기본값은 1입니다.
- `size`: 1~100이며 기본값은 20입니다.

검색 결과를 `lastMessageAt` 내림차순으로 정렬합니다. 메시지가 없는 방은 뒤에 배치하고, 시각이 같거나 모두 NULL이면 `projectId` 오름차순으로 정렬합니다.

응답 `data`:

| 필드 | 타입 | 의미 |
| --- | --- | --- |
| `items` | 방 요약 배열 | 보정된 페이지의 채팅방 목록 |
| `page` | 정수 | 실제 반환한 페이지 |
| `size` | 정수 | 적용한 페이지 크기 |
| `totalCount` | 정수 | 검색 조건에 일치하는 전체 방 수 |

요청 페이지가 마지막 페이지를 넘으면 마지막 유효 페이지를 반환합니다. 결과가 0건이면 `page: 1`, `items: []`, `totalCount: 0`을 반환합니다.

방 요약 필드:

- projectId
- projectTitle
- archived
- lastMessage
- lastMessageId
- lastSenderName
- lastMessageAt
- lastReadMessageId
- unreadCount

메시지가 없는 방의 최근 메시지 관련 필드와 읽음 위치가 없는 방의 `lastReadMessageId`는 NULL입니다.

GET /api/workspaces/{workspaceId}/chat-rooms/{projectId}

검색·페이지와 무관하게 해당 방의 요약을 `data`로 반환합니다. URL의 `workspaceId`를 기준으로 대상 제작팀과 Project의 현재 참여 권한을 확인하므로, 알림 이동 전에 제작팀 선택을 바꾸지 않고 조회할 수 있습니다. 두 조회 모두 `lastMessageId`, `lastReadMessageId`, `unreadCount`를 같은 집계 시점에서 읽습니다.

## 10.2. 과거 메시지 조회

GET /api/projects/{projectId}/messages

Query:

- beforeMessageId: 선택
- size: 기본 50, 최대 100

`beforeMessageId`를 생략하면 최근 메시지부터 조회합니다. 지정하면 해당 ID 미만의 가장 최근 메시지를 조회합니다. 각 페이지의 `messages`는 ID 오름차순이며, 추가 페이지가 있으면 현재 페이지의 최소 ID를 `nextBeforeMessageId`로 반환합니다. 마지막 페이지는 `nextBeforeMessageId: null`, `hasMore: false`입니다.

응답:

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

PATCH /api/projects/{projectId}/messages/read

요청:

~~~json
{
  "lastReadMessageId": 5001
}
~~~

현재 Project의 실제 메시지 ID만 허용하며 그 외에는 `400 INVALID_INPUT_VALUE`를 반환합니다. 기존 위치보다 오래된 요청은 현재 위치를 유지합니다. 성공 시 `data.lastReadMessageId`, `data.lastMessageId`, `data.unreadCount`를 같은 집계 시점에서 반환합니다. 미읽음 집계 규칙은 REQ-06-04를 따릅니다.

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

제약:

- 최대 2,000자
- trim 후 공백 메시지 금지
- `clientMessageId`는 새 메시지마다 생성하는 UUID입니다. 재시도에는 같은 UUID와 본문을 사용합니다.
- 보관 Project에 대한 새 메시지 전송은 `ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN`으로 거부합니다.

발신자 전용 응답 주소는 `/user/queue/chat-message-results`입니다. 응답에는 `projectId`와 `clientMessageId`를 포함하고, 성공 시 10.5의 메시지 객체를 `data`로, 실패 시 `errorCode`와 `message`를 반환합니다. 저장된 메시지와 동일한 발신 참여자·UUID·본문으로 재시도하면 최초 메시지를 반환하며 새 이벤트는 발행하지 않습니다. 같은 키의 다른 본문은 `CHAT_MESSAGE_ID_CONFLICT`로 거부합니다.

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

과거 메시지 조회·전송 성공 응답·실시간 메시지는 저장된 `clientMessageId`를 포함합니다. 발신 화면은 프로젝트·발신 사용자·UUID가 일치하는 메시지의 저장을 확인하면 전송 대기 항목을 확정하고, 뒤늦게 도착한 전송 실패로 되돌리지 않습니다.

이벤트가 마지막으로 누락 없이 확보한 메시지에 연결되지 않거나 연결이 복구되면, 이벤트를 보관하고 최근 페이지부터 그 메시지까지 조회합니다. 마지막 확보 위치가 없으면 최근 페이지를 기준으로 시작합니다. 조회 결과와 대기 이벤트를 `chatMessageId`로 중복 제거하고 ID 순서로 병합합니다. 누락 구간을 채우기 전에는 복구 기준과 해당 구간을 건너뛰는 읽음 위치를 전진시키지 않습니다.

## 10.6. 참여 채팅방 요약 구독

`/user/queue/chat-room-updates`는 활성 제작팀의 모든 참여 방을 대상으로 합니다. 이 구독 범위는 목록의 검색·페이지와 독립적입니다. 이벤트 공통 필드는 `workspaceId`, `projectId`, `type`입니다.

| type | 발행 조건 | 추가 필드 |
| --- | --- | --- |
| ROOM_UPDATED | 메시지 저장 또는 해당 사용자의 읽음 갱신 커밋 후 | `room` (10.1의 방 요약) |
| ROOM_STATE_CHANGED | 참여 시작·재개 또는 보관·복원 커밋 후 | 없음 |
| ROOM_REMOVED | 참여 종료·제작팀 접근 상실·Project 논리 삭제 커밋 후 | 없음 |

상태 변경의 선후는 이벤트 도착 순서나 메시지 커서로 판단하지 않습니다. `ROOM_STATE_CHANGED`와 `ROOM_REMOVED`를 받으면 10.1의 단건 요약을 조회합니다. `ROOM_REMOVED` 수신 시 결과가 확인될 때까지 해당 방의 대화 접근·전송·읽음 갱신을 제한합니다. 단건 조회 성공 시 확인된 접근 권한과 `archived`를 적용하고, `403 FORBIDDEN_CHAT_ACCESS`면 목록·열린 대화·구독을 정리합니다. 일시적 조회 실패 시 확인 중 상태에서 재시도를 제공합니다. `ROOM_UPDATED`는 접근이 확인된 방의 메시지·읽음 집계만 갱신합니다.

제작팀을 선택할 때마다 새 조회 범위를 생성합니다. 같은 제작팀을 다시 선택해도 이전 범위의 요청 결과와 구독 이벤트는 폐기합니다. 같은 방을 연속 재조회하면 현재 범위의 마지막 요청 응답만 적용합니다. 상태 재조회 전에 시작한 목록·읽음 요청이나 대기 이벤트로 해당 방의 접근 제한을 해제하거나 보관 상태를 덮어쓰지 않습니다.

제작팀 전환 시 이전 방 상태·구독을 정리합니다. 열린 목록의 정렬·검색·페이지가 바뀔 수 있으면 현재 조건으로 목록을 다시 조회합니다. `NEW_CHAT`은 알림 API의 이벤트입니다.

재연결 시 요약 구독을 복구한 뒤 표시 중인 목록과 활성 방의 요약을 다시 조회합니다. 새 메시지 이벤트에서 확인한 ID도 방 요약의 `lastMessageId` 병합에 사용합니다. 목록·읽음 응답과 요약 이벤트의 `lastMessageId`, `lastReadMessageId`는 각각 큰 값을 유지합니다. 두 값 모두 병합한 커서와 일치하는 집계의 `unreadCount`만 적용합니다. 일치하는 집계가 없으면 10.1의 단건 요약을 다시 조회합니다. 미읽음 수는 메시지 ID 차이로 계산하지 않습니다.

---

# 11. 영상 결과물 및 YouTube 연동 API

이 절의 `VideoContent`와 `YouTubePublication`은 API·도메인 식별자이므로 유지합니다. 사용자에게 반환하는 안내 메시지와 화면 표시명은 각각 `콘텐츠`와 `YouTube 동영상`을 사용하며, `게시 이력`은 실제 상태·감사 이력에만 사용합니다. Route, DTO와 오류 코드는 이 표시명 변경으로 바꾸지 않습니다.

VideoContent와 YouTubePublication은 독립 자원으로 유지합니다. 다만 화면의 최초 `콘텐츠 추가`는 사용자의 한 번 저장이 부분 성공하지 않도록 VideoContent 생성 요청에 선택적인 최초 YouTube 동영상 정보를 포함할 수 있습니다. 기존 콘텐츠의 추가 YouTubePublication, Project 연결, Project 상태 변경, 외부 API 동기화와 예상 수익 계산은 별도 요청으로 유지합니다.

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
    "publishedAt": "2026-10-29T16:30:00+09:00",
    "revenueOption": "DEFAULT",
    "customRevenuePerView": null
  }
}
~~~

요청 Project를 `primaryProjectId`로 지정하고 `project_video_contents` 연결을 함께 생성합니다. 화면은 Project의 title과 defaultVideoType을 제안하지만 API 요청에서는 두 값을 필수로 전달합니다. `initialPublication`은 선택값이며 생략하거나 NULL이면 게시 전 VideoContent만 생성합니다. 값이 있으면 URL·ID, Channel, 게시 일시, 권한별 수익 설정을 11.3과 같은 규칙으로 검증하고 VideoContent, Project 연결, 최초 YouTubePublication과 상태 이력을 한 트랜잭션으로 생성합니다. 어느 검증이나 저장이라도 실패하면 전체를 롤백합니다.

프로젝트 소유자, EDIT 참여자와 Workspace OWNER / ADMIN이 호출할 수 있습니다. 결과물 생성은 Project 상태를 자동 변경하지 않습니다.

화면은 Project 제목과 defaultVideoType을 초기값으로 제안하지만 API는 trim 후 1~150자의 title과 LONG / SHORTS videoType을 필수로 검증합니다. 생성 응답의 VideoContent와 선택적으로 생성한 최초 YouTubePublication version은 각각 0입니다. Project 상태와 성과 동기화는 자동 실행하지 않습니다.

### 11.1.1. 영상 결과물 일반 정보 수정

PATCH /api/video-contents/{videoContentId}

~~~json
{
  "title": "카메라 리뷰 쇼츠 편집본",
  "videoType": "SHORTS",
  "expectedVersion": 3,
  "defaultRateChangeConfirmationToken": "opaque-single-use-token"
}
~~~

첫 요청에서는 `defaultRateChangeConfirmationToken`을 생략합니다. 연결된 논리 삭제되지 않은 활성 Project 중 하나에서 소유자 또는 ACTIVE EDIT인 사용자와 Workspace OWNER·ADMIN이 호출할 수 있습니다. 영상 유형 변경으로 DEFAULT 게시물의 적용 단가가 달라지면 `409 DEFAULT_REVENUE_RATE_CHANGE_CONFIRMATION_REQUIRED`와 일회성 확인 토큰 및 영향 게시물 목록을 반환합니다. OWNER·ADMIN 응답에는 게시물별 Channel, 기존·새 단가와 예상 금액 영향을 포함하고 일반 MEMBER 응답에는 게시물·Channel과 `rateWillChange=true`만 포함하며 모든 단가·예상 금액 필드를 제거합니다.

확인 토큰은 불투명한 짧은 유효기간의 단일 사용 값이며 요청자, Workspace, VideoContent, 요청한 제목·영상 유형, VideoContent version, 영향받는 YouTubePublication의 ID·version·수익 방식·적용 단가와 만료 시각에 결합합니다. 토큰을 제출한 요청은 VideoContent와 영향받는 YouTubePublication을 잠근 뒤 다음 순서로 검증합니다.

1. 요청의 `expectedVersion`과 토큰에 결합된 영향 YouTubePublication version을 현재 값과 비교합니다.
2. VideoContent version이 다르면 `409 VIDEO_CONTENT_VERSION_CONFLICT`, 영향 Publication version이 하나라도 다르면 `409 YOUTUBE_PUBLICATION_VERSION_CONFLICT`를 반환합니다. 두 경우 모두 새 확인 토큰을 발급하지 않습니다.
3. version이 모두 유효할 때만 토큰 만료 여부와 최신 Channel 기본 단가·영향 범위를 다시 계산합니다.
4. 토큰이 만료되었거나 단가·영향 범위가 달라졌으면 저장하지 않고 `409 DEFAULT_REVENUE_RATE_CHANGE_CONFIRMATION_REQUIRED`와 최신 영향에 대한 새 토큰을 반환합니다. 유형·게시 채널 변경 모두 제출된 토큰은 최신 영향이 0건이어도 검증합니다. 최신 영향이 0건으로 바뀌면 `impacts: []`로 새 토큰을 발급하며, 그 토큰의 검증을 통과하면 적용 단가를 유지한 채 변경을 저장합니다.

version 충돌 응답을 받은 클라이언트는 기존 토큰과 오래된 `expectedVersion`을 폐기하고 최신 VideoContent 상세를 다시 조회해야 합니다. 최신 version만 요청에 대입하여 자동 재시도해서는 안 되며 사용자가 최신 상태에서 변경과 영향을 다시 확인하게 합니다.

검증이 끝나면 제목·유형·DEFAULT 단가 스냅샷을 한 트랜잭션으로 변경합니다. VideoContent version과 실제 적용 단가가 달라진 각 YouTubePublication version을 증가시키고 CUSTOM·DISABLED 또는 계산 결과가 같은 게시물 version은 유지합니다. 한 건이라도 충돌하거나 검증에 실패하면 전체 변경을 롤백합니다.

### 11.1.2. 게시 전 영상 결과물 삭제

DELETE /api/video-contents/{videoContentId}

~~~json
{
  "expectedVersion": 0
}
~~~

연결된 활성 Project 중 하나에서 소유자 또는 ACTIVE EDIT인 사용자와 Workspace OWNER·ADMIN이 호출할 수 있습니다. 서버는 최신 version을 먼저 검증한 뒤 YouTubePublication이 역사적으로 0건이고 Project 연결이 정확히 1건인지 확인합니다. 성공하면 VideoContent, 단일 `project_video_contents` 연결과 `video_content_primary_project_histories`를 한 트랜잭션에서 물리 삭제하고 갱신된 Project 상세를 반환합니다. 복원 API는 제공하지 않습니다.

- 게시 이력이 한 건이라도 있으면 `409 VIDEO_CONTENT_HAS_PUBLICATIONS`
- Project 연결이 여러 건이면 `409 VIDEO_CONTENT_MULTIPLE_PROJECTS`
- version이 다르면 `409 VIDEO_CONTENT_VERSION_CONFLICT`
- 권한이 없거나 보관 Project만 연결되어 있으면 `403 VIDEO_CONTENT_FORBIDDEN`

## 11.2. 영상 결과물의 Project 연결 관리

GET /api/video-contents/{videoContentId}/project-candidates?keyword=&page=1&size=20

`data.items`는 현재 사용자가 연결할 수 있는 같은 Workspace의 활성 Project 중 미연결 항목을 반환합니다. 이름 부분 검색은 대소문자를 무시합니다. `page`는 1부터 시작하고 `size`는 기본 20, 최대 100입니다. 응답에 `page`, `pageSize`, `totalCount`, `totalPages`를 포함합니다. 검색 결과가 없어도 `totalPages`는 1이며 범위를 넘는 페이지는 마지막 페이지로 보정합니다.

`data.connectedProjects`에는 조회 권한이 있는 현재 연결 Project를 검색·페이지와 무관하게 반환합니다. 두 목록의 항목 필드는 `projectId`, `title`, `projectGroupId`, `projectGroupName`, `archived`, `connected`, `primary`, `canManage`입니다. 보관 Project를 기준으로 조회하면 연결 목록만 반환하며 `canManage=false`를 적용합니다.

POST /api/video-contents/{videoContentId}/projects/{projectId}

DELETE /api/video-contents/{videoContentId}/projects/{projectId}

연결·해제 요청은 `expectedVersion`을 전달합니다. 여러 Project를 하나의 VideoContent에 연결하거나 해제하며 요청자는 기존 VideoContent를 관리할 수 있고 대상 Project에서도 소유자 또는 ACTIVE EDIT이거나 Workspace OWNER·ADMIN이어야 합니다. 모든 대상은 같은 Workspace에 속한 논리 삭제되지 않은 활성 Project여야 하며 보관 Project는 복원 전까지 변경할 수 없습니다. 대표 Project와 마지막 Project 연결은 해제할 수 없습니다. 성공하면 VideoContent version을 증가시키고 연결된 모든 Project 상세에 같은 결과를 반영합니다.

PATCH /api/video-contents/{videoContentId}/primary-project

~~~json
{
  "primaryProjectId": 12,
  "changeReasonType": "MERGED",
  "changeReason": "합본 영상의 주 제작 프로젝트 변경",
  "expectedVersion": 4,
  "confirmContentPerformanceMove": true
}
~~~

대표 Project는 같은 Workspace의 논리 삭제되지 않고 보관되지 않은 연결 Project 중에서만 선택할 수 있습니다. 같은 ProjectGroup 안의 변경 또는 양쪽 모두 그룹이 없는 변경은 두 Project를 모두 관리할 수 있는 프로젝트 소유자, EDIT 참여자와 Workspace OWNER·ADMIN이 수행할 수 있습니다. ProjectGroup 경계를 넘는 변경은 Workspace OWNER·ADMIN만 수행할 수 있습니다. changeReasonType은 `MERGED / CONNECTION_CORRECTION / PERFORMANCE_ATTRIBUTION / OTHER` 중 필수이고 changeReason은 모든 유형에서 255자 이하 선택값입니다.

동기화된 성과 또는 계산 가능한 예상 플랫폼 수익의 ProjectGroup 귀속이 바뀌는데 확인값이 없으면 `409 CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED`와 영향 정보를 반환합니다. 대표 변경 시 이전·새 Project, 양쪽 ProjectGroup 스냅샷, 사유, 변경자와 시각을 이력으로 기록합니다. 실제 Expense, Revenue, 손익과 ROI는 대표 변경으로 이동하지 않습니다.

## 11.3. YouTube 게시물 등록

POST /api/video-contents/{videoContentId}/youtube-publications

이미 존재하는 VideoContent의 재업로드, 다른 Channel 게시 또는 추가 게시 이력을 생성할 때 사용합니다. 최초 영상과 최초 게시를 함께 등록하는 일반 흐름은 11.1의 `initialPublication`을 사용합니다.

요청:

~~~json
{
  "channelId": 3,
  "youtubeVideo": "https://youtu.be/dQw4w9WgXcQ",
  "publishedAt": "2026-10-29T16:30:00+09:00",
  "revenueOption": "DEFAULT",
  "customRevenuePerView": null,
  "supersedesPublicationId": null,
  "supersedesPublicationVersion": null
}
~~~

HTTP·HTTPS의 `youtube.com`, `www.youtube.com`, `m.youtube.com`, `music.youtube.com`, `youtu.be` 호스트에서 제공되는 `watch`, `shorts`, 단축 URL 또는 11자리 Video ID를 받아 정규화한 ID를 저장합니다. 호스트 이름은 정확히 일치해야 하며 YouTube가 아닌 호스트에서 같은 형식의 ID를 제공해도 `INVALID_YOUTUBE_VIDEO`로 거부합니다. 동일 Workspace 안에서 이미 등록된 YouTube Video ID는 다시 등록할 수 없습니다. channelId를 생략하면 대표 Project의 담당 Channel을 기본값으로 사용합니다.

publishedAt은 선택값이며 화면은 사용자 현지 기준 현재 날짜·시각을 분 단위 초기값으로 제안합니다. OWNER·ADMIN은 등록 요청에서 DEFAULT / CUSTOM / DISABLED를 선택하고 CUSTOM일 때 최대 소수점 여섯째 자리의 부호 없는 문자열 customRevenuePerView를 필수로 전달합니다. 일반 MEMBER 요청은 수익 설정을 받지 않고 서버가 DEFAULT를 적용하며 응답에서 방식·단가·예상 수익을 제거합니다. 새 게시물 version은 0입니다.

재업로드는 기존 게시물의 Video ID를 교체하지 않고 새 YouTubePublication으로 생성합니다. 서로 다른 Channel에는 CURRENT 게시물을 각각 둘 수 있지만 같은 VideoContent와 Channel에는 CURRENT를 최대 하나만 허용합니다. 같은 Channel의 기존 CURRENT가 있을 때는 `supersedesPublicationId`와 `supersedesPublicationVersion`을 명시하여 대체 의사를 확인해야 합니다. 값이 전달되면 대체 대상은 같은 Workspace, VideoContent와 Channel의 실제 CURRENT 게시물과 정확히 일치해야 하며, CURRENT가 없거나 ID·version이 다르면 전체 요청을 거부합니다. 등록·기존 게시물의 SUPERSEDED 전환·대체 관계 및 상태 이력 기록을 하나의 트랜잭션에서 처리합니다. 게시물 등록과 Project 상태 변경 및 성과 동기화는 서로 자동 실행하지 않습니다.

## 11.4. YouTube 게시물 일반 정보 및 생명주기 변경

PATCH /api/youtube-publications/{publicationId}

게시물 일반 정보는 Channel과 publishedAt만 수정할 수 있고 YouTube Video ID는 변경하지 않습니다. Channel 변경은 CURRENT에만 허용하고 publishedAt은 모든 상태에서 NULL을 포함해 수정할 수 있습니다.

~~~json
{
  "channelId": 4,
  "publishedAt": null,
  "expectedVersion": 2,
  "replaceCurrentPublicationId": 52,
  "replaceCurrentPublicationVersion": 1,
  "defaultRateChangeConfirmationToken": "opaque-single-use-token"
}
~~~

대상 Channel에 다른 CURRENT가 있으면 그 ID와 version으로 명시적 대체 의사를 전달합니다. 첫 요청에서는 `defaultRateChangeConfirmationToken`을 생략합니다. DEFAULT 단가가 달라지면 `409 DEFAULT_REVENUE_RATE_CHANGE_CONFIRMATION_REQUIRED`와 최신 영향에 결합된 일회성 토큰을 반환하며 OWNER·ADMIN에게만 기존·새 단가와 예상 금액 영향을 포함합니다. 일반 MEMBER에게는 이동·대체 대상, Channel과 단가 변경 사실만 반환합니다.

토큰을 제출한 요청은 이동·대체 대상 게시물을 잠근 뒤 `expectedVersion`, `replaceCurrentPublicationVersion`과 토큰에 결합된 영향 Publication version을 먼저 검증합니다. 하나라도 다르면 `409 YOUTUBE_PUBLICATION_VERSION_CONFLICT`를 반환하고 새 토큰을 발급하지 않습니다. 클라이언트는 기존 토큰과 오래된 version을 폐기하고 최신 게시물 상세를 다시 조회합니다.

모든 version이 유효할 때만 토큰 만료 여부, 최신 상태, 대상 Channel과 적용 단가 영향을 다시 검증합니다. 토큰이 만료되었거나 Channel 기본 단가·영향 범위가 달라졌으면 저장하지 않고 `409 DEFAULT_REVENUE_RATE_CHANGE_CONFIRMATION_REQUIRED`와 최신 영향 및 새 토큰으로 다시 확인받습니다. 검증이 끝나면 Channel 변경, 기존 CURRENT의 SUPERSEDED 전환, 대체 관계·이력 및 DEFAULT 단가를 한 트랜잭션으로 반영하고 실제로 변경된 각 게시물 version을 증가시킵니다. 실제 게시 일시만 바꾸면 대체·단가 확인은 필요하지 않습니다.

### 11.4.1. 게시물 생명주기 변경

PATCH /api/youtube-publications/{publicationId}/lifecycle

일반 정보 수정과 구분하여 생명주기 변경 의도만 요청합니다. 상태 표시명은 CURRENT `게시 중`, SUPERSEDED `대체됨`, REMOVED `게시 종료`입니다. REMOVED로 바꿀 때는 `removalReason`에 `UNAVAILABLE` 또는 `INCORRECT`를 필수로 지정합니다. UNAVAILABLE은 누적 성과에 포함하고 INCORRECT는 현재·누적 집계에서 제외합니다.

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

SUPERSEDED 또는 REMOVED를 CURRENT로 복원할 수 있습니다. 같은 Channel에 다른 CURRENT가 있으면 `replaceCurrentPublicationId`로 대체 대상을 명시해야 합니다. 상태·종료 사유·대체 관계 변경과 생명주기 이력 기록은 하나의 트랜잭션에서 처리하며 자기 참조, 순환과 다른 Workspace·VideoContent·Channel 간 대체를 차단합니다. 외부 API의 조회 실패나 일시 오류만으로 REMOVED로 자동 변경하지 않습니다.

### 11.4.2. 게시물 생명주기 이력

GET /api/youtube-publications/{publicationId}/status-histories

변경 전후 상태와 종료 사유, 관련 대체 게시물, 변경자, 시각과 사유를 시간순으로 반환합니다.

## 11.5. YouTube 게시물 예상 수익 설정

PATCH /api/youtube-publications/{publicationId}/revenue-settings

요청:

~~~json
{
  "revenueOption": "DEFAULT",
  "customRevenuePerView": null,
  "expectedVersion": 3
}
~~~

revenueOption:

- DEFAULT: 현재 게시 Channel과 VideoContent의 videoType에 맞는 Channel 기본 단가를 새 스냅샷으로 적용
- CUSTOM: customRevenuePerView 필수
- DISABLED: appliedRevenuePerView를 0으로 적용

Workspace OWNER와 ADMIN만 조회·변경할 수 있습니다. CURRENT, SUPERSEDED와 REMOVED/UNAVAILABLE에서 변경할 수 있고 REMOVED/INCORRECT는 거부합니다. Channel 기본 단가가 0이어도 DEFAULT를 정상 저장하며 설정 누락 오류로 처리하지 않습니다. 성공하면 해당 Publication version만 증가시키고 VideoContent version은 바꾸지 않은 채 현재·누적 예상 수익을 다시 계산합니다.

## 11.6. YouTube 성과 동기화

POST /api/youtube-publications/{publicationId}/sync

외부 API에서 최신 성과를 조회하여 해당 publication_id의 video_performances를 갱신합니다.

성과 동기화는 YouTubePublication의 일반 정보나 생명주기를 바꾸지 않으므로 Publication과 VideoContent version을 증가시키지 않습니다.

응답:

~~~json
{
  "success": true,
  "data": {
    "publicationId": 41,
    "viewCount": 50230,
    "likeCount": 2100,
    "commentCount": 320,
    "appliedRevenuePerView": "0.313000",
    "estimatedPlatformRevenue": "15721.990000",
    "lastSuccessAt": "2026-09-21T15:00:00+09:00"
  }
}
~~~

estimatedPlatformRevenue는 응답 시 계산하는 파생값이며 실제 Revenue가 아닙니다.

연결 Project의 소유자, EDIT 참여자와 Workspace OWNER / ADMIN이 동기화를 요청할 수 있습니다. 일반 MEMBER 응답에는 조회수, 좋아요, 댓글과 마지막 성공 시각만 포함하고 적용 단가와 예상 플랫폼 수익은 OWNER / ADMIN에게만 포함합니다.

## 11.7. 콘텐츠 성과 집계 조회

GET /api/video-contents/{videoContentId}/performance-summary

현재 성과와 누적 게시 성과를 함께 반환합니다. 현재 성과는 CURRENT, 누적 게시 성과는 CURRENT·SUPERSEDED·REMOVED/UNAVAILABLE의 마지막 성공값을 게시물별로 합산하며 REMOVED/INCORRECT는 모두 제외합니다. 예상 플랫폼 수익도 같은 게시물 범위에서 `viewCount × appliedRevenuePerView`를 게시물별 계산한 뒤 합산합니다.

응답에는 각 집계의 `completeness`(COMPLETE / PARTIAL / UNAVAILABLE), 포함 게시물 수, 한 번도 성공하지 못한 미집계 게시물 수와 게시물별 마지막 성공·시도 시각을 포함합니다. 마지막 성공값에는 임의의 만료 기간을 적용하지 않습니다. 프로젝트 목록은 현재 성과, 프로젝트 상세는 현재·누적, ProjectGroup과 분석 화면은 누적을 주 지표로 사용합니다.

## 11.8. YouTube 관련 오류

| errorCode | HTTP | 의미 |
| --- | --- | --- |
| INVALID_YOUTUBE_VIDEO | 400 | URL / ID 형식 오류 |
| YOUTUBE_VIDEO_NOT_FOUND | 404 | API에서 영상을 확인할 수 없음 |
| DUPLICATE_YOUTUBE_VIDEO | 409 | 같은 Workspace에 이미 YouTubePublication으로 등록. 권한에 따라 기존 등록 위치 data 제공 |
| PROJECT_NOT_LINKED_TO_VIDEO_CONTENT | 409 | 대표 Project 또는 해제 대상 Project가 VideoContent에 연결되지 않음 |
| LAST_VIDEO_CONTENT_PROJECT | 409 | VideoContent의 마지막 Project 연결 해제 시도 |
| INVALID_PUBLICATION_REPLACEMENT | 409 | 자기 참조, 순환 또는 다른 VideoContent 게시물로 대체 관계 지정 |
| CURRENT_PUBLICATION_EXISTS | 409 | 같은 VideoContent와 Channel에 CURRENT 게시물이 있으나 명시적 대체 대상 누락 |
| INVALID_REMOVAL_REASON | 400 | REMOVED 상태의 종료 사유 누락 또는 허용되지 않은 값 |
| PUBLICATION_ALREADY_CURRENT | 409 | 게시 중인 동영상의 복원 요청 |
| PRIMARY_PROJECT_REASSIGNMENT_REQUIRED | 409 | Project 삭제 전 다른 활성 연결 Project로 대표 변경 필요 |
| CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED | 409 | 대표 또는 ProjectGroup 변경으로 콘텐츠 성과 귀속 이동 확인 필요 |
| DEFAULT_REVENUE_RATE_CHANGE_CONFIRMATION_REQUIRED | 409 | version은 유효하지만 Channel·영상 유형 변경에 따른 DEFAULT 단가 영향 확인 또는 만료·불일치한 확인 토큰의 재확인 필요 |
| VIDEO_CONTENT_VERSION_CONFLICT | 409 | 오래된 VideoContent version으로 변경 시도. 단가 확인 토큰 재발급 없이 최신 상세 재조회 필요 |
| YOUTUBE_PUBLICATION_VERSION_CONFLICT | 409 | 오래된 YouTubePublication version으로 변경 시도. 단가 확인 토큰 재발급 없이 최신 상세 재조회 필요 |
| ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN | 409 | 보관 Project 연결·해제·대표 변경 시도 |
| CUSTOM_REVENUE_RATE_REQUIRED | 400 | CUSTOM인데 단가 누락 |
| YOUTUBE_API_UNAVAILABLE | 503 | 외부 API 일시 장애 |
| YOUTUBE_QUOTA_EXCEEDED | 503 | API 할당량 제한 |
| YOUTUBE_UPSTREAM_ERROR | 502 | 외부 API 비정상 응답 |

동기화 실패 시 마지막 성공 데이터를 삭제하거나 게시물 생명주기를 변경하지 않습니다. 성공 이력이 없는 게시물은 0이 아닌 미집계로 응답하고, 성공 이력이 있으면 마지막 성공값과 마지막 시도 시각·오류를 함께 반환합니다.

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

접근 권한:

- OWNER
- ADMIN

## 12.1. Expense 목록

GET /api/workspaces/{workspaceId}/expenses

Query:

- startDate / endDate
- expenseType
- scopeType
- channelId
- projectGroupId
- projectId
- status: ACTIVE / VOIDED / ALL
- page / size

`scopeType`과 대상 ID 필터는 항목의 직접 귀속을 기준으로 적용합니다. 프로젝트 그룹 필터에는 그룹 직접 항목만, 채널 필터에는 채널 직접 항목만 포함합니다.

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

scopeType:

- WORKSPACE
- CHANNEL
- PROJECT_GROUP
- PROJECT

대상은 요청 제작팀에 속해야 합니다. `WORKSPACE`는 세 대상 FK가 모두 NULL이어야 하며, 나머지 귀속 단위는 해당 FK 하나만 값을 가집니다. 보관 프로젝트, 비활성 채널, 완료·취소 프로젝트 그룹은 귀속 대상으로 지정할 수 있습니다. 논리 삭제된 프로젝트는 신규 귀속 대상으로 지정할 수 없습니다.

## 12.3. Expense 수정

PATCH /api/workspaces/{workspaceId}/expenses/{expenseId}

VOIDED Expense는 일반 수정할 수 없습니다.

`ACTIVE` 항목은 귀속을 변경할 수 있습니다. 새 귀속은 등록과 같은 규칙으로 검증하고, 귀속 단위와 대상 FK는 함께 갱신합니다. 논리 삭제된 프로젝트에 이미 귀속된 항목은 출처와 함께 조회하거나 무효 처리할 수 있으며 수정은 차단합니다. `ACTIVE`인 기존 항목은 무효 처리 전까지 실제 합계에 포함합니다.

## 12.4. Expense 무효 처리

POST /api/workspaces/{workspaceId}/expenses/{expenseId}/void

물리 삭제하지 않고 ACTIVE → VOIDED로 변경합니다.

## 12.5. Revenue 목록 / 등록 / 수정 / 무효화

다음 구조를 Expense와 동일하게 사용합니다.

~~~text
GET   /api/workspaces/{workspaceId}/revenues
POST  /api/workspaces/{workspaceId}/revenues
PATCH /api/workspaces/{workspaceId}/revenues/{revenueId}
POST  /api/workspaces/{workspaceId}/revenues/{revenueId}/void
~~~

목록 Query는 Expense와 동일하게 startDate, endDate, revenueType, scopeType, channelId, projectGroupId, projectId, status와 page / size를 사용합니다.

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

Revenue에는 실제 금액만 저장합니다.

조회수 기반 예상 플랫폼 수익을 Revenue API로 등록하거나 자동 생성하지 않습니다.

ProjectGroup 상세 화면에서 Expense / Revenue를 등록·수정할 때는 `scopeType`을 `PROJECT_GROUP`으로, `projectGroupId`를 현재 상세 대상 ID로 고정합니다. 계약 예정액, 청구, 입금 여부, 미수금과 세금계산서는 이 API에서 관리하지 않습니다.

---

# 13. Settlement API

관리자 API는 현재 Workspace의 활성 OWNER·ADMIN만 호출할 수 있습니다. Settlement ID는 요청 Workspace 안에서 조회하며 일치하는 정산이 없으면 `404 SETTLEMENT_NOT_FOUND`를 반환합니다.

재계산·초안 삭제·확정·지급 완료 요청의 JSON 본문은 `expectedVersion`(양의 정수)을 필수로 받습니다. 값이 없거나 잘못된 경우 `400 INVALID_INPUT_VALUE`를 반환합니다. 권한·존재 여부와 허용 상태를 검증한 뒤 저장 버전과 비교합니다. 버전이 다르면 변경 없이 `409 SETTLEMENT_VERSION_CONFLICT`를 반환합니다.

생성·재계산 시 후보 검증 이후 다른 정산이 작업을 선점하거나 작업 ID 유일 제약 충돌이 발생하면 전체를 롤백하고 `409 SETTLEMENT_TASK_CONFLICT`를 반환합니다. 재계산 실패 시 기존 초안의 항목·합계·버전을 유지합니다.

날짜는 실제 달력에 존재하는 `YYYY-MM-DD` 값이어야 하며 시작일은 종료일보다 늦을 수 없습니다. 생성과 후보 조회에서 두 날짜는 필수입니다. 날짜 형식이나 범위가 올바르지 않으면 `400 INVALID_SETTLEMENT_PERIOD`를 반환합니다.

## 13.1. 관리자 Settlement 목록

GET /api/workspaces/{workspaceId}/settlements

Query:

- periodStart
- periodEnd
- workerMemberId
- status
- page / size

`periodStart`와 `periodEnd`는 선택입니다. 해당 기간과 하루라도 겹치는 정산을 반환합니다. 시작일만 있으면 정산 종료일이 그날 이후인 건을, 종료일만 있으면 정산 시작일이 그날 이전인 건을 포함합니다. 두 경우 모두 설정한 날짜 당일도 포함합니다.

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

후보가 없으면 `409 SETTLEMENT_NO_PAYABLE_TASKS`를 반환하며 초안을 생성하지 않습니다. 성공 응답은 13.3의 상세와 같은 구조입니다.

### 기간별 작업자 후보

GET /api/workspaces/{workspaceId}/settlement-candidates

Query는 `periodStart`, `periodEnd`를 필수로 받습니다. 생성 후보가 있는 작업자의 배열을 `data`에 반환합니다. 각 항목은 `workerMemberId`, `workerName`, `memberStatus`(ACTIVE / LEFT / REMOVED), `taskCount`, `totalAmount`를 포함합니다. 조회 결과는 작업을 예약하지 않습니다.

## 13.3. Settlement 상세

GET /api/workspaces/{workspaceId}/settlements/{settlementId}

반환:

- 헤더는 `settlementId`, `workerMemberId`, `workerName`, `memberStatus`, `periodStart`, `periodEnd`, `status`, `totalAmount`, `version`을 포함합니다.
- 상태 이력은 `createdByName`·`createdAt`, `confirmedByName`·`confirmedAt`, `paidByName`·`paidAt`을 사용합니다. 아직 실행되지 않은 단계의 값은 null입니다.
- `settlementItems`의 각 항목은 `settlementItemId`, `taskId`, `projectId`, `projectTitle`, `projectDeleted`, `taskTypeName`, `completedAt`, `amountSnapshot`을 포함합니다.
- DRAFT의 `projectTitle`은 보존된 원본 제목을 사용하고, CONFIRMED·PAID는 확정 제목 스냅샷을 사용합니다. `projectDeleted`는 모든 상태에서 현재 원본 Project의 논리 삭제 여부로 판정합니다.
- 금액은 소수점 둘째 자리까지의 문자열로 반환합니다. 목록은 항목 대신 `taskCount`를 제공하며 페이지 응답은 `items`, `totalCount`, `page`, `size`를 반환합니다.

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

두 API 모두 `workspaceId`를 필수 Query Parameter로 받습니다. 서버는 인증된 사용자의 해당 Workspace 내 ACTIVE MEMBER 자격을 확인하고 그 멤버에게 귀속된 정산만 조회합니다. 사용자·작업자 식별자는 요청으로 받지 않습니다. 인증·권한 실패는 공통 401·403 규칙을 따릅니다.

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

- 선택 필터를 AND로 적용합니다. 날짜 경계를 생략하면 해당 방향의 제한 없이 조회합니다. 기간은 재무 항목을 좁히며 Project 선정과 콘텐츠 성과에는 적용하지 않습니다.
- `PROJECT`의 상단 요약과 비교 행은 필터에 맞는 Project 자체 금액과 콘텐츠 성과를 집계합니다. 그룹 미소속 Project도 조건에 맞으면 포함합니다.
- `PROJECT_GROUP`의 상단 요약은 기준에 맞는 그룹별 비교 행을 합산합니다. 그룹별 비교 행은 필터에 맞는 소속 Project와 포함 대상 그룹 직접 금액을 사용하며, 콘텐츠는 해당 소속 Project의 성과를 집계합니다. `channelId`, `projectId`, `projectStatus` 중 하나라도 지정하면 일치하는 소속 Project가 있는 그룹만 반환합니다. 명시한 `projectGroupId`는 일치하는 Project가 0개여도 반환합니다.
- Project의 Channel·그룹·상태는 조회 시점 값을 사용하고, 삭제 Project는 삭제 당시의 값을 사용합니다. Channel 필터는 담당 Channel로 Project를 선택하며, 선택된 Project의 콘텐츠 성과는 대표 Project 기준으로 집계합니다.
- 잘못된 날짜 또는 역전된 기간은 `400 INVALID_DATE_RANGE`, 잘못된 분석 단위·상태·ID 형식은 `400 INVALID_FILTER_OPTION`을 반환합니다. ID는 현재 Workspace 안에서 검증하고, 다른 Workspace의 대상은 존재하지 않는 ID와 동일한 `404 CHANNEL_NOT_FOUND` / `PROJECT_GROUP_NOT_FOUND` / `PROJECT_NOT_FOUND`로 처리합니다.

### 응답 data

아래 표의 필드는 모두 반환합니다. 금액은 원 단위 소수 문자열, 시각은 시간대 오프셋을 포함한 ISO 8601 문자열입니다.

| 필드 | 타입 | 계약 |
| --- | --- | --- |
| scopeType | string | 적용된 분석 단위 |
| financial | Financial | 분석 단위와 필터에 따른 상단 재무 합계. 손익·ROI·수익/비용 배수는 합계 금액으로 계산 |
| revenueByType | RevenueTotal[] | 합계에 포함된 ACTIVE Revenue를 유형별로 합산 |
| contentMetrics | ContentMetrics | 필터 결과의 최신 콘텐츠 성과 |
| projects | ProjectRow[] | 집계 대상 Project. 삭제 Project의 재무 출처 포함 |
| projectGroups | ProjectGroupRow[] | 그룹별 비교 행. `PROJECT`이면 빈 배열 |
| publicationSync | PublicationSync[] | 현재 또는 누적 집계 대상 게시물의 동기화 상태. 게시물당 한 행 |

| 타입 | 필드 |
| --- | --- |
| Financial | `actualCost`, `actualRevenue`, `profit`(각 string, 소수 2자리), `roi`, `revenueCostRatio`(각 string, 소수 6자리, 분모 0이면 null) |
| RevenueTotal | `revenueType`(REQ-09-01의 Revenue 유형), `amount`(string, 소수 2자리) |
| ProjectRow | `projectId`(number), `title`(string), `channelId`(number), `channelName`(string), `projectGroupId`(number 또는 null), `status`(Project 상태), `archived`, `deleted`(각 boolean), `financial`(Financial), `contentMetrics`(ContentMetrics, 삭제 Project이면 null) |
| ProjectGroupRow | `projectGroupId`(number), `name`(string), `status`(ProjectGroup 상태), `financial`(Financial), `contentMetrics`(ContentMetrics), `directFinancial`(GroupDirectFinancial). 소속 Project는 `projects[].projectGroupId`로 연결 |
| GroupDirectFinancial | `actualCost`, `actualRevenue`(각 string, 소수 2자리), `includedInTotals`(boolean) |
| ContentMetrics | `current`, `cumulative`(각 PerformanceAggregate) |
| PerformanceAggregate | `viewCount`, `likeCount`, `commentCount`(각 number 또는 null), `estimatedPlatformRevenue`(string, 소수 6자리, 또는 null), `completeness`(`COMPLETE` / `PARTIAL` / `UNAVAILABLE`), `includedPublicationCount`, `missingPublicationCount`(각 number) |
| PublicationSync | `publicationId`, `projectId`, `videoContentId`(각 number), `youtubeVideoId`, `contentTitle`, `channelName`(각 string), `lifecycleStatus`(`CURRENT` / `SUPERSEDED` / `REMOVED`), `syncStatus`(`SUCCESS` / `ERROR` 또는 미시도 시 null), `lastSuccessAt`, `lastAttemptedAt`(각 string 또는 null), `lastErrorMessage`(string 또는 null, 사용자용 오류 요약) |

- 재무 계산은 [DB 설계 15장](./데이터베이스%20설계%20및%20ERD.md#15-집계-및-파생-데이터-정책)을 따릅니다. Channel·Workspace 직접 항목은 합계와 `revenueByType`에서 제외합니다. `PROJECT_GROUP`에서 선택 기간의 그룹 직접 금액은 그룹별 `directFinancial`로 반환합니다. `channelId`가 있으면 `includedInTotals=false`이며 해당 금액을 그룹·상단 합계와 `revenueByType`에서 제외합니다. `channelId`가 없으면 `projectId`와 `projectStatus` 적용 여부와 관계없이 `includedInTotals=true`이며 반환된 각 그룹의 직접 금액을 한 번 포함합니다.
- 그룹 현황의 포함 Project 수는 해당 그룹에 연결된 `projects` 중 `deleted=false`인 행의 수입니다. 삭제 Project 행은 재무 출처입니다.
- 콘텐츠 집계는 [11.7절](#117-콘텐츠-성과-집계-조회)을 따릅니다. 삭제 Project가 대표인 콘텐츠의 게시물은 성과 값, 게시물 수와 `publicationSync`에서 제외합니다. 포함 수는 마지막 성공값이 있는 게시물 수이고, 미집계 수는 집계 대상 중 성공 이력이 없는 게시물 수입니다. 포함 수가 0이면 `UNAVAILABLE`이며 성과 값은 모두 null입니다. 두 수가 모두 양수이면 `PARTIAL`, 포함 수만 양수이면 `COMPLETE`입니다. 마지막 시도 실패는 성공값과 함께 표시할 수 있도록 `publicationSync`로 제공합니다.
- 조건에 일치하는 분석 대상이 없으면 빈 배열, 재무 합계 `0.00`, ROI·배수 null, 집계 불가 콘텐츠 성과를 성공 응답으로 반환합니다.

---

# 15. 공통 오류 코드

## 인증 / 권한

| errorCode | HTTP | 설명 |
| --- | --- | --- |
| INVALID_CREDENTIALS | 401 | 로그인 실패 |
| UNAUTHORIZED_SESSION | 401 | 인증 누락 / 만료 |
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
| WORKSPACE_INVITATION_NOT_FOUND | 404 | Workspace 초대 없음 |
| PROJECT_GROUP_NOT_FOUND | 404 | ProjectGroup 없음 |
| CHANNEL_NOT_FOUND | 404 | Channel 없음 |
| TASK_NOT_FOUND | 404 | Task 없음 또는 현재 Project에 속하지 않음 |
| NOTIFICATION_NOT_FOUND | 404 | 알림 없음 또는 현재 인증 사용자의 알림이 아님 |

## 충돌 / 상태 전이

| errorCode | HTTP | 설명 |
| --- | --- | --- |
| DUPLICATE_EMAIL | 409 | 이메일 중복 |
| ALREADY_WORKSPACE_MEMBER | 409 | 이미 ACTIVE 상태인 Workspace 멤버 |
| PENDING_INVITATION_EXISTS | 409 | 대기 초대 중복 |
| WORKSPACE_INVITATION_NOT_PENDING | 409 | 처리할 수 없는 Workspace 초대 상태 |
| WORKSPACE_INVITATION_EXPIRED | 409 | 만료된 Workspace 초대 |
| ALREADY_PROJECT_MEMBER | 409 | 이미 Project 참여자 |
| LAST_OWNER_REQUIRED | 409 | 마지막 Workspace OWNER 변경 불가 |
| PROJECT_OWNER_CANNOT_BE_REMOVED | 409 | 현재 Project Owner 제거 불가 |
| PROJECT_OWNERSHIP_TRANSFER_REQUIRED | 409 | 멤버 제외·탈퇴 전 비삭제 Project 소유권 이전 필요 |
| PROJECT_MEMBER_STATE_CHANGED | 409 | 동시 요청으로 Project Member 또는 Owner 조건 변경, 최신 목록 재조회 필요 |
| DUPLICATE_YOUTUBE_VIDEO | 409 | Workspace 내 YouTubePublication Video ID 중복 |
| CURRENT_PUBLICATION_EXISTS | 409 | 같은 VideoContent와 Channel의 CURRENT 게시물 대체 확인 필요 |
| INVALID_PUBLICATION_REPLACEMENT | 409 | 허용되지 않는 게시물 대체 관계 |
| PRIMARY_PROJECT_REASSIGNMENT_REQUIRED | 409 | Project 삭제 전 대표 Project 재지정 필요 |
| CONTENT_PERFORMANCE_MOVE_CONFIRMATION_REQUIRED | 409 | 콘텐츠 성과의 ProjectGroup 귀속 이동 확인 필요 |
| CHANNEL_IN_USE | 409 | 기존 Project나 업무 데이터에서 사용 중인 Channel 삭제 불가 |
| INVALID_TASK_STATUS_TRANSITION | 409 | 잘못된 Task 상태 전이 |
| TASK_ASSIGNEE_REASSIGNMENT_REQUIRED | 409 | 담당자가 ACTIVE EDIT가 아니어서 재지정 필요 |
| TASK_VERSION_CONFLICT | 409 | 다른 요청이 Task를 먼저 변경하여 최신 내용 재조회 필요 |
| TASK_ALREADY_SETTLED | 409 | 이미 정산된 Task |
| TASK_TYPE_IN_USE | 409 | 기존 작업에서 사용 중인 작업 종류 삭제 불가 |
| DUPLICATE_PROJECT_GROUP_NAME | 409 | Workspace 내 정규화된 ProjectGroup 이름 중복 |
| PROJECT_GROUP_CLOSED | 409 | 완료 또는 취소된 ProjectGroup에 새 Project 연결 불가 |
| PROJECT_GROUP_IN_USE | 409 | Project, Expense 또는 Revenue가 연결된 ProjectGroup 삭제 불가 |
| INVALID_RESOURCE_STATE | 409 | 현재 상태에서 수행할 수 없는 동작 |

---

# 16. 화면별 API 매핑

## SCR-01 로그인 / 회원가입

~~~text
POST /api/auth/signup
POST /api/auth/login
~~~

## SCR-02 프로필 설정

~~~text
GET   /api/users/me/profile
PATCH /api/users/me/profile
~~~

## SCR-03 Workspace 선택 / 생성 / 초대

~~~text
GET  /api/workspaces
POST /api/workspaces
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

## SCR-12 콘텐츠 성과 / 재무 분석

~~~text
GET /api/workspaces/{workspaceId}/analytics
~~~

---

# 17. 기존 API 설계에서의 주요 변경사항

- 회원가입에서 전문 역할과 수익 단가 설정을 분리하고 SCR-02 Profile API로 이동
- 인증 관련 profile-setup Endpoint를 users/me/profile로 재구성
- Workspace를 모든 업무 데이터의 API 경계로 추가
- Workspace Member / Invitation API 신규 추가
- Workspace 멤버 제외·탈퇴 영향 조회와 현재 사용자 탈퇴 API 추가
- Channel API 신규 추가
- 고정 Task Enum 대신 Workspace Task Type API 도입
- ProjectGroup API 신규 추가
- Project 생성에 Channel, 선택적 ProjectGroup, 일정 정보 추가
- Project Member 추가 대상을 이메일이 아닌 workspaceMemberId로 변경
- Project Owner 이전 API와 Owner 정합성 검증 추가
- Project Member 일괄 추가, 재참여 담당 자격 회복과 멤버별 감사 이력 조회 API 추가
- 보관 Project의 기존 ACTIVE EDIT 참여자 대상 소유권 이전 예외와 공통 동시성 규칙 추가
- assignment 용어를 task로 통일
- assignmentId → taskId
- taskType 문자열 Enum → taskTypeId + taskTypeName
- cost → workerAmount
- Dashboard summary를 최근 활동 목록이 아니라 요약 카드 집계 API로 정리
- 알림 조회와 WebSocket 실시간 알림을 함께 유지하고 읽음 처리 API 추가
- WebSocket 개인 알림 주소를 /user/queue/notifications로 사용
- close-sync API를 영상 결과물, YouTube 게시물 등록과 성과 동기화 API로 분리
- RPM 용어를 제거하고 조회수 1회당 수익 단가로 통일
- calculatedRevenue 저장 개념을 제거하고 estimatedPlatformRevenue를 파생 응답값으로 사용
- YouTube 입력 오류, 영상 없음, 중복 연결, 외부 API 장애를 구분
- Expense / Revenue API 신규 추가
- 재무 데이터 삭제 대신 VOID 처리 Action Endpoint 사용
- 단순 월별 isSettled 조회를 Settlement DRAFT → CONFIRMED → PAID 상태 전이 API로 재설계
- Chat 과거 메시지 조회를 page 방식에서 cursor 방식으로 변경
- Analytics 응답을 특정 차트 UI 구조가 아닌 Project / ProjectGroup 도메인 데이터로 변경
- 400에 몰려 있던 중복 및 상태 충돌을 409 Conflict로 구분

이 문서를 이후 Spring Boot Controller, Request / Response DTO, Service 권한 검증과 React API 모듈 구현의 기준으로 사용합니다.
