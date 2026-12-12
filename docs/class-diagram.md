# 클래스 다이어그램

## 백엔드 구성

[코드 컨벤션](convention.md) · [인증 설계](design/인증%20설계.md) · [실시간 통신 명세](design/REST%20API%20명세.md#100-stomp-연결과-구독-복구)

```mermaid
classDiagram
    direction LR
    class DomainApiController["도메인 API Controller"]
    class DomainService["도메인 Service"]
    class DomainRepository["도메인 Repository"]
    class DomainEntity["도메인 Entity"]
    class StompHandler["STOMP 처리기"]
    class SessionAuthentication["세션 인증"]
    class AuthSessionRepository["세션 Repository"]
    class AccessGuard["공통 권한 검사"]
    class ApiExceptionHandler["전역 REST 예외 처리기"]
    class BusinessException["업무 예외"]

    DomainApiController --> DomainService
    DomainService --> DomainRepository
    DomainRepository ..> DomainEntity
    SecurityFilterChain --> SessionAuthentication : REST 인증
    StompHandler --> SessionAuthentication : 연결 인증
    SessionAuthentication --> AuthSessionRepository
    StompHandler --> AccessGuard : 구독 권한 확인
    StompHandler --> DomainService : 메시지 처리
    DomainService --> AccessGuard : 리소스 권한 확인
    DomainService ..> BusinessException : 발생
    ApiExceptionHandler ..> BusinessException : 공통 오류 응답
```

## 주요 도메인 관계

[전체 ERD](design/데이터베이스%20설계%20및%20ERD.md#13-전체-개념-erd)

```mermaid
classDiagram
    User "1" -- "0..*" AuthSession : 로그인 세션
    User "1" -- "0..1" GoogleIdentity : Google 계정
    User "1" -- "0..*" UserPolicyConsent : 정책 버전별 동의
    AuthSession "1" -- "0..*" AuthAccessToken : 액세스 토큰
    AuthSession "0..1" -- "0..1" AuthSessionIssuance : 발급 결과
    User "1" -- "0..*" WorkspaceMember : 제작팀 멤버십
    Workspace "1" -- "0..*" WorkspaceMember : 멤버
    Workspace "1" -- "0..*" Project : 프로젝트
    WorkspaceMember "1" -- "0..*" ProjectMember : 프로젝트 참여
    Project "1" -- "0..*" ProjectMember : 참여자
    Project "1" -- "0..*" ProjectTask : 작업
    ProjectMember "1" -- "0..*" ProjectTask : 배정
    Project "1" -- "0..*" ChatMessage : 채팅 메시지
    WorkspaceMember "1" -- "0..*" Settlement : 정산 대상
    Settlement "1" -- "0..*" SettlementItem : 정산 항목
    ProjectTask "1" -- "0..1" SettlementItem : 작업별 정산 항목
    Project "1" -- "0..*" VideoContent : 대표 프로젝트
    VideoContent "1" -- "0..*" YouTubePublication : 게시물
    YouTubePublication "1" -- "0..1" VideoPerformance : 영상별 공개 지표
```
