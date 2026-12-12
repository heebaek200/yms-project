package com.yms._core.error;

import org.springframework.http.HttpStatus;

/** REST와 STOMP가 사용하는 공통 오류의 상태와 사용자 안내 문구를 정의한다. */
public enum ApiErrorCode {
    INVALID_INPUT_VALUE(HttpStatus.BAD_REQUEST, "입력값 검증에 실패했습니다."),
    INVALID_FILTER_OPTION(HttpStatus.BAD_REQUEST, "허용되지 않은 검색 조건입니다."),
    INVALID_DATE_RANGE(HttpStatus.BAD_REQUEST, "날짜 범위가 올바르지 않습니다."),
    INVALID_YOUTUBE_VIDEO(HttpStatus.BAD_REQUEST, "YouTube 영상 주소 또는 ID가 올바르지 않습니다."),
    INVALID_REMOVAL_REASON(HttpStatus.BAD_REQUEST, "허용된 종료 사유를 선택해 주세요."),
    INVALID_SETTLEMENT_PERIOD(HttpStatus.BAD_REQUEST, "정산 기간이 올바르지 않습니다."),
    CHANNEL_NOT_IN_WORKSPACE(HttpStatus.BAD_REQUEST, "해당 제작팀의 채널을 선택해 주세요."),
    PROJECT_GROUP_NOT_IN_WORKSPACE(HttpStatus.BAD_REQUEST, "해당 제작팀의 프로젝트 그룹을 선택해 주세요."),
    INVALID_GOOGLE_RESULT(HttpStatus.BAD_REQUEST, "Google 인증을 다시 시작해 주세요."),
    INVALID_SIGNUP_TOKEN(HttpStatus.BAD_REQUEST, "유효한 가입 확인 링크가 아닙니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    UNAUTHORIZED_SESSION(HttpStatus.UNAUTHORIZED, "다시 로그인해 주세요."),
    INVALID_AUTH_ORIGIN(HttpStatus.FORBIDDEN, "허용되지 않은 인증 요청 출처입니다."),
    POLICY_CONSENT_REQUIRED(HttpStatus.FORBIDDEN, "현재 이용약관과 개인정보 처리방침에 동의해 주세요."),
    FORBIDDEN_WORKSPACE_ACCESS(HttpStatus.FORBIDDEN, "제작팀에 접근할 수 없습니다."),
    FORBIDDEN_WORKSPACE_ADMIN(HttpStatus.FORBIDDEN, "제작팀을 관리할 권한이 없습니다."),
    FORBIDDEN_WORKSPACE_MEMBER_MANAGEMENT(HttpStatus.FORBIDDEN, "해당 제작팀 멤버를 관리할 권한이 없습니다."),
    FORBIDDEN_WORKSPACE_INVITATION(HttpStatus.FORBIDDEN, "현재 계정에 보낸 제작팀 초대가 아닙니다."),
    FORBIDDEN_PROJECT_ACCESS(HttpStatus.FORBIDDEN, "프로젝트에 접근할 수 없습니다."),
    INSUFFICIENT_PROJECT_PERMISSIONS(HttpStatus.FORBIDDEN, "프로젝트를 수정할 권한이 없습니다."),
    FORBIDDEN_CHAT_ACCESS(HttpStatus.FORBIDDEN, "채팅방에 접근할 수 없습니다."),
    VIDEO_CONTENT_FORBIDDEN(HttpStatus.FORBIDDEN, "영상 결과물을 변경할 권한이 없습니다."),
    FORBIDDEN_FINANCE_ACCESS(HttpStatus.FORBIDDEN, "재무 정보를 관리할 권한이 없습니다."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."),
    PROJECT_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트를 찾을 수 없습니다."),
    PROJECT_GROUP_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트 그룹을 찾을 수 없습니다."),
    PROJECT_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "프로젝트 참여자를 찾을 수 없습니다."),
    TASK_NOT_FOUND(HttpStatus.NOT_FOUND, "작업을 찾을 수 없습니다."),
    WORKSPACE_NOT_FOUND(HttpStatus.NOT_FOUND, "제작팀을 찾을 수 없습니다."),
    WORKSPACE_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "제작팀 멤버를 찾을 수 없습니다."),
    WORKSPACE_INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "제작팀 초대를 찾을 수 없습니다."),
    CHANNEL_NOT_FOUND(HttpStatus.NOT_FOUND, "채널을 찾을 수 없습니다."),
    TASK_TYPE_NOT_FOUND(HttpStatus.NOT_FOUND, "작업 종류를 찾을 수 없습니다."),
    VIDEO_CONTENT_NOT_FOUND(HttpStatus.NOT_FOUND, "영상 결과물을 찾을 수 없습니다."),
    PUBLICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "게시물을 찾을 수 없습니다."),
    NOTIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND, "알림을 찾을 수 없습니다."),
    FINANCIAL_ENTRY_NOT_FOUND(HttpStatus.NOT_FOUND, "재무 항목을 찾을 수 없습니다."),
    SETTLEMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "정산을 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방법입니다."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 형식입니다."),
    AUTH_SESSION_CHANGED(HttpStatus.CONFLICT, "인증 상태가 바뀌었습니다. 다시 시도해 주세요."),
    POLICY_VERSION_CHANGED(HttpStatus.CONFLICT, "이용약관 또는 개인정보 처리방침의 최신 버전을 확인해 주세요."),
    GOOGLE_LINK_REQUIRED(HttpStatus.CONFLICT, "기존 계정으로 로그인한 뒤 Google 계정을 연결해 주세요."),
    GOOGLE_SIGNUP_CONFLICT(HttpStatus.CONFLICT, "Google 가입을 다시 시작해 주세요."),
    ALREADY_WORKSPACE_MEMBER(HttpStatus.CONFLICT, "이미 활동 중인 제작팀 멤버입니다."),
    PENDING_INVITATION_EXISTS(HttpStatus.CONFLICT, "이미 수락을 기다리는 초대가 있습니다."),
    WORKSPACE_INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "이미 처리된 제작팀 초대입니다."),
    WORKSPACE_INVITATION_EXPIRED(HttpStatus.CONFLICT, "제작팀 초대가 만료됐습니다."),
    LAST_OWNER_REQUIRED(HttpStatus.CONFLICT, "제작팀에는 소유자가 한 명 이상 필요합니다."),
    PROJECT_OWNERSHIP_TRANSFER_REQUIRED(HttpStatus.CONFLICT, "프로젝트 소유권을 먼저 이전해 주세요."),
    DUPLICATE_YOUTUBE_CHANNEL_ID(HttpStatus.CONFLICT, "이미 등록한 YouTube 채널입니다."),
    CHANNEL_IN_USE(HttpStatus.CONFLICT, "업무 기록에서 사용하는 채널은 삭제할 수 없습니다."),
    TASK_TYPE_NAME_DUPLICATED(HttpStatus.CONFLICT, "이미 사용 중인 작업 종류 이름입니다."),
    INACTIVE_TASK_TYPE_NAME_DUPLICATED(HttpStatus.CONFLICT, "같은 이름의 비활성 작업 종류를 다시 활성화해 주세요."),
    TASK_TYPE_IN_USE(HttpStatus.CONFLICT, "작업 기록에서 사용하는 종류는 삭제할 수 없습니다."),
    DUPLICATE_PROJECT_GROUP_NAME(HttpStatus.CONFLICT, "이미 사용 중인 프로젝트 그룹 이름입니다."),
    PROJECT_ALREADY_GROUPED(HttpStatus.CONFLICT, "이미 그룹에 연결된 프로젝트입니다."),
    PROJECT_GROUP_CLOSED(HttpStatus.CONFLICT, "완료하거나 취소한 그룹에는 프로젝트를 연결할 수 없습니다."),
    PROJECT_GROUP_IN_USE(HttpStatus.CONFLICT, "연결된 프로젝트나 재무 기록이 있어 삭제할 수 없습니다. 그룹 상태를 변경해 주세요."),
    PROJECT_VERSION_CONFLICT(HttpStatus.CONFLICT, "프로젝트가 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    PROJECT_STATUS_NOT_ARCHIVABLE(HttpStatus.CONFLICT, "업로드 완료 또는 취소한 프로젝트만 보관할 수 있습니다."),
    PRIMARY_PROJECT_REASSIGNMENT_REQUIRED(HttpStatus.CONFLICT, "영상 결과물의 대표 프로젝트를 먼저 지정해 주세요."),
    ALREADY_PROJECT_MEMBER(HttpStatus.CONFLICT, "이미 프로젝트에 참여하고 있습니다."),
    PROJECT_OWNER_CANNOT_BE_REMOVED(HttpStatus.CONFLICT, "프로젝트 소유권을 먼저 이전해 주세요."),
    PROJECT_MEMBER_STATE_CHANGED(HttpStatus.CONFLICT, "프로젝트 참여 상태가 변경됐습니다. 최신 목록을 다시 조회해 주세요."),
    INVALID_TASK_STATUS_TRANSITION(HttpStatus.CONFLICT, "이 상태로 작업을 변경할 수 없습니다."),
    TASK_ASSIGNEE_REASSIGNMENT_REQUIRED(HttpStatus.CONFLICT, "작업을 수행할 수 있는 담당자를 다시 선택해 주세요."),
    TASK_VERSION_CONFLICT(HttpStatus.CONFLICT, "작업이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    TASK_ALREADY_SETTLED(HttpStatus.CONFLICT, "확정된 정산에 포함된 작업입니다."),
    INVALID_RESOURCE_STATE(HttpStatus.CONFLICT, "현재 상태에서 이 요청을 처리할 수 없습니다."),
    CHAT_MESSAGE_ID_CONFLICT(HttpStatus.CONFLICT, "이미 사용한 메시지 식별자입니다."),
    ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN(HttpStatus.CONFLICT, "보관된 프로젝트의 채팅방에는 메시지를 보낼 수 없습니다."),
    ARCHIVED_PROJECT_VIDEO_CONTENT_CHANGE_FORBIDDEN(HttpStatus.CONFLICT, "보관된 프로젝트의 영상 결과물을 변경할 수 없습니다."),
    CURRENT_PUBLICATION_EXISTS(HttpStatus.CONFLICT, "이미 게시 중인 영상이 있습니다. 대체할 게시물을 확인해 주세요."),
    DUPLICATE_YOUTUBE_VIDEO(HttpStatus.CONFLICT, "같은 제작팀에 이미 등록된 영상입니다."),
    INVALID_PUBLICATION_REPLACEMENT(HttpStatus.CONFLICT, "대체할 게시물을 다시 선택해 주세요."),
    LAST_VIDEO_CONTENT_PROJECT(HttpStatus.CONFLICT, "영상 결과물에는 연결된 프로젝트가 한 개 이상 필요합니다."),
    PRIMARY_PROJECT_UNLINK_FORBIDDEN(HttpStatus.CONFLICT, "연결을 해제하기 전에 대표 프로젝트를 변경해 주세요."),
    PROJECT_NOT_LINKED_TO_VIDEO_CONTENT(HttpStatus.CONFLICT, "영상 결과물에 연결된 프로젝트가 아닙니다."),
    PUBLICATION_ALREADY_CURRENT(HttpStatus.CONFLICT, "이미 게시 중인 영상입니다."),
    PUBLICATION_CHANNEL_CHANGE_HAS_PREDECESSORS(HttpStatus.CONFLICT, "이 게시물로 대체한 이력이 있어 채널을 변경할 수 없습니다."),
    PUBLICATION_NOT_CURRENT(HttpStatus.CONFLICT, "게시 중인 영상만 이 요청을 처리할 수 있습니다."),
    VIDEO_CONTENT_HAS_PUBLICATIONS(HttpStatus.CONFLICT, "게시 이력이 있는 영상 결과물은 삭제할 수 없습니다."),
    VIDEO_CONTENT_MULTIPLE_PROJECTS(HttpStatus.CONFLICT, "프로젝트가 여러 개 연결된 영상 결과물은 삭제할 수 없습니다."),
    VIDEO_CONTENT_VERSION_CONFLICT(HttpStatus.CONFLICT, "영상 결과물이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    YOUTUBE_PUBLICATION_VERSION_CONFLICT(HttpStatus.CONFLICT, "게시물이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    EXPENSE_VERSION_CONFLICT(HttpStatus.CONFLICT, "비용 항목이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    REVENUE_VERSION_CONFLICT(HttpStatus.CONFLICT, "수익 항목이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    SETTLEMENT_NOT_DRAFT(HttpStatus.CONFLICT, "초안 상태의 정산만 처리할 수 있습니다."),
    SETTLEMENT_NOT_CONFIRMED(HttpStatus.CONFLICT, "확정 상태의 정산만 지급 처리할 수 있습니다."),
    SETTLEMENT_NO_PAYABLE_TASKS(HttpStatus.CONFLICT, "정산할 수 있는 작업이 없습니다."),
    SETTLEMENT_VERSION_CONFLICT(HttpStatus.CONFLICT, "정산이 변경됐습니다. 최신 내용을 다시 조회해 주세요."),
    SETTLEMENT_TASK_CONFLICT(HttpStatus.CONFLICT, "이미 다른 정산에 포함된 작업이 있습니다."),
    SETTLEMENT_RECALCULATION_REQUIRED(HttpStatus.CONFLICT, "정산 대상 또는 금액이 변경됐습니다. 다시 계산해 주세요."),
    AUTH_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 시도해 주세요."),
    WORKSPACE_INVITATION_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 초대를 다시 시도해 주세요."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "현재 요청을 처리할 수 없습니다."),
    YOUTUBE_VIDEO_NOT_FOUND(HttpStatus.NOT_FOUND, "공개 YouTube 영상을 찾을 수 없습니다."),
    YOUTUBE_API_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "현재 YouTube API에 연결할 수 없습니다."),
    YOUTUBE_QUOTA_EXCEEDED(HttpStatus.SERVICE_UNAVAILABLE, "YouTube API 요청 할당량을 초과했습니다."),
    YOUTUBE_UPSTREAM_ERROR(HttpStatus.BAD_GATEWAY, "YouTube API 응답을 확인할 수 없습니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "요청을 처리할 수 없습니다.");

    private final HttpStatus status;
    private final String message;

    ApiErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    /** 이 오류를 사용하는 HTTP 응답의 상태 코드를 반환한다. */
    public HttpStatus status() {
        return status;
    }

    /** 외부 응답에 사용할 수 있는 사용자 안내를 반환한다. */
    public String message() {
        return message;
    }
}
