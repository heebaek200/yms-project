-- MySQL 8.4 스키마. 실제로 발생한 시각은 UTC DATETIME으로 저장합니다.

CREATE TABLE users (
    user_id                     BIGINT                                                       NOT NULL AUTO_INCREMENT  COMMENT '사용자 ID'
  , email                       VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin  NOT NULL                 COMMENT '정규화한 로그인 이메일'
  , password_hash               VARCHAR(255)                                                 NULL                     COMMENT '단방향 비밀번호 해시. Google로 가입한 경우 NULL'
  , name                        VARCHAR(50)                                                  NOT NULL                 COMMENT '이름 / 닉네임'
  , profile_setup_completed_at  DATETIME                                                     NULL                     COMMENT '최초 프로필 설정 완료 시각, 가입 시 NULL'
  , created_by                  BIGINT                                                       NULL                     COMMENT '등록 사용자 ID'
  , created_at                  DATETIME                                                     NOT NULL                 COMMENT '등록 시각'
  , updated_by                  BIGINT                                                       NULL                     COMMENT '마지막 수정 사용자 ID'
  , updated_at                  DATETIME                                                     NULL                     COMMENT '마지막 수정 시각'
  , PRIMARY KEY (user_id)
  , UNIQUE KEY uq_users_email (email)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_roles (
    user_role_id  BIGINT       NOT NULL AUTO_INCREMENT  COMMENT '역할 매핑 ID'
  , user_id       BIGINT       NOT NULL                 COMMENT '사용자'
  , role_name     VARCHAR(30)  NOT NULL                 COMMENT 'CREATOR / PLANNER / WRITER / VIDEOGRAPHER / EDITOR / THUMBNAILER'
  , is_active     BOOLEAN      NOT NULL                 COMMENT '현재 사용 여부'
  , created_by    BIGINT       NULL                     COMMENT '등록 사용자'
  , created_at    DATETIME     NOT NULL                 COMMENT '등록 시각'
  , updated_by    BIGINT       NULL                     COMMENT '수정 사용자'
  , updated_at    DATETIME     NULL                     COMMENT '수정 시각'
  , PRIMARY KEY (user_role_id)
  , UNIQUE KEY uq_user_roles_user_id_role_name (user_id, role_name)
  , CONSTRAINT fk_user_roles_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE signup_tokens (
    signup_token_id       BIGINT                                                       NOT NULL AUTO_INCREMENT  COMMENT '가입 확인 요청 ID'
  , email                 VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin  NOT NULL                 COMMENT '정규화된 가입 이메일'
  , token_hash            BINARY(32)                                                   NOT NULL                 COMMENT '가입 토큰의 SHA-256 해시'
  , created_at            DATETIME                                                     NOT NULL                 COMMENT '발급 시각'
  , expires_at            DATETIME                                                     NOT NULL                 COMMENT '만료 시각'
  , google_issuer         VARCHAR(64)                                                  NULL                     COMMENT 'Google 흐름의 정규화된 발급자'
  , google_subject        VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin           NULL                     COMMENT 'Google 흐름의 sub'
  , google_browser_hash   BINARY(32)                                                   NULL                     COMMENT 'Google 확인 쿠키의 SHA-256 해시'
  , google_auth_revision  BINARY(16)                                                   NULL                     COMMENT '외부 이메일 확인을 시작한 브라우저의 인증 변경값'
  , google_name           VARCHAR(50)                                                  NULL                     COMMENT 'Google 가입에 사용할 표시명'
  , PRIMARY KEY (signup_token_id)
  , UNIQUE KEY uq_signup_tokens_token_hash (token_hash)
  , KEY ix_signup_tokens_email_created_at (email, created_at)
  , KEY ix_signup_tokens_expires_at (expires_at)
  , KEY ix_signup_tokens_google_browser_hash (google_browser_hash)
  , CONSTRAINT ck_signup_tokens_google_fields CHECK (
        (google_issuer IS NULL AND google_subject IS NULL
         AND google_browser_hash IS NULL AND google_auth_revision IS NULL AND google_name IS NULL)
        OR (google_issuer IS NOT NULL AND google_subject IS NOT NULL
            AND google_browser_hash IS NOT NULL AND google_auth_revision IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE auth_sessions (
    auth_session_id     BIGINT       NOT NULL AUTO_INCREMENT  COMMENT '브라우저 로그인 세션 ID'
  , user_id             BIGINT       NOT NULL                 COMMENT '인증 사용자'
  , session_token_hash  BINARY(32)   NOT NULL                 COMMENT '세션 쿠키 값의 SHA-256 해시'
  , session_context     BINARY(16)   NOT NULL                 COMMENT '액세스 토큰 응답에 제공하는 비밀이 아닌 세션 구분값'
  , auth_method         VARCHAR(20)  NOT NULL                 COMMENT 'EMAIL_PASSWORD / GOOGLE'
  , created_at          DATETIME     NOT NULL                 COMMENT '최초 인증 시각'
  , last_activity_at    DATETIME     NOT NULL                 COMMENT '마지막 활동 시각, 최초에는 최초 인증 시각'
  , revoked_at          DATETIME     NULL                     COMMENT '로그아웃 또는 새 브라우저 세션 발급으로 폐기한 시각'
  , PRIMARY KEY (auth_session_id)
  , UNIQUE KEY uq_auth_sessions_session_token_hash (session_token_hash)
  , UNIQUE KEY uq_auth_sessions_session_context (session_context)
  , KEY ix_auth_sessions_user_id (user_id)
  , KEY ix_auth_sessions_created_at (created_at)
  , CONSTRAINT fk_auth_sessions_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
  , CONSTRAINT ck_auth_sessions_auth_method CHECK (
        auth_method IN ('EMAIL_PASSWORD', 'GOOGLE')
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE auth_session_issuances (
    auth_session_issuance_id  BIGINT      NOT NULL AUTO_INCREMENT  COMMENT '발급 시도 ID'
  , token_hash                BINARY(32)  NOT NULL                 COMMENT '발급 시도 토큰의 SHA-256 해시'
  , created_at                DATETIME    NOT NULL                 COMMENT '준비 시각'
  , expires_at                DATETIME    NOT NULL                 COMMENT '발급 승인 만료 시각'
  , finalized_at              DATETIME    NULL                     COMMENT '세션 발급, 세션 없는 종료 또는 정리 시각'
  , auth_session_id           BIGINT      NULL                     COMMENT '발급 결과에 연결된 세션'
  , session_link_valid        TINYINT     GENERATED ALWAYS AS (
        auth_session_id IS NULL OR finalized_at IS NOT NULL
    ) VIRTUAL INVISIBLE COMMENT '세션 연결과 발급 종료 시각의 정합성'
  , PRIMARY KEY (auth_session_issuance_id)
  , UNIQUE KEY uq_session_issuances_token_hash (token_hash)
  , UNIQUE KEY uq_session_issuances_auth_session_id (auth_session_id)
  , KEY ix_session_issuances_expires_at (expires_at)
  , KEY ix_session_issuances_created_at (created_at)
  , CONSTRAINT fk_session_issuances_auth_session_id
        FOREIGN KEY (auth_session_id) REFERENCES auth_sessions (auth_session_id) ON DELETE SET NULL
  , CONSTRAINT ck_session_issuances_finalized CHECK (session_link_valid = 1)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE auth_access_tokens (
    auth_access_token_id  BIGINT      NOT NULL AUTO_INCREMENT  COMMENT '액세스 토큰 ID'
  , auth_session_id       BIGINT      NOT NULL                 COMMENT '발급에 사용한 서버 세션'
  , token_hash            BINARY(32)  NOT NULL                 COMMENT '액세스 토큰의 SHA-256 해시'
  , expires_at            DATETIME    NOT NULL                 COMMENT '액세스 토큰 만료 시각'
  , PRIMARY KEY (auth_access_token_id)
  , UNIQUE KEY uq_access_tokens_token_hash (token_hash)
  , KEY ix_access_tokens_auth_session_id (auth_session_id)
  , KEY ix_access_tokens_expires_at (expires_at)
  , CONSTRAINT fk_access_tokens_auth_session_id
        FOREIGN KEY (auth_session_id) REFERENCES auth_sessions (auth_session_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE google_identities (
    google_identity_id  BIGINT                                              NOT NULL AUTO_INCREMENT  COMMENT 'Google 연결 ID'
  , user_id             BIGINT                                              NOT NULL                 COMMENT '연결된 YMS 사용자'
  , issuer              VARCHAR(64)                                         NOT NULL                 COMMENT '정규화된 Google 토큰 발급자'
  , subject             VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin  NOT NULL                 COMMENT 'Google 토큰의 sub'
  , created_at          DATETIME                                            NOT NULL                 COMMENT '연결 시각'
  , PRIMARY KEY (google_identity_id)
  , UNIQUE KEY uq_google_identities_issuer_subject (issuer, subject)
  , UNIQUE KEY uq_google_identities_user_id_issuer (user_id, issuer)
  , CONSTRAINT fk_google_identities_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE auth_request_limits (
    scope        VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin  NOT NULL  COMMENT 'SIGNUP_EMAIL / SIGNUP_MAIL_IP / SIGNUP_MAIL_DAILY / SMTP_MAIL_DAILY / LOGIN_IP / LOGIN_EMAIL_IP / SIGNUP_CONFIRM_IP / SESSION_ISSUANCE_IP'
  , key_hash     BINARY(32)                                         NOT NULL  COMMENT '제한 범위와 정규화한 키를 결합한 HMAC-SHA-256'
  , event_times  JSON                                               NOT NULL  COMMENT '시간순으로 정렬한 UTC epoch 밀리초 정수 배열. 최대 200개'
  , expires_at   DATETIME(3)                                        NOT NULL  COMMENT '마지막 집계 시각에 해당 범위의 제한 기간을 더한 UTC 시각'
  , PRIMARY KEY (scope, key_hash)
  , KEY ix_request_limits_expires_at (expires_at)
  , CONSTRAINT ck_request_limits_scope CHECK (
        scope IN ('SIGNUP_EMAIL', 'SIGNUP_MAIL_IP', 'SIGNUP_MAIL_DAILY', 'SMTP_MAIL_DAILY',
                  'LOGIN_IP', 'LOGIN_EMAIL_IP', 'SIGNUP_CONFIRM_IP', 'SESSION_ISSUANCE_IP')
    )
  , CONSTRAINT ck_request_limits_event_times CHECK (
        JSON_TYPE(event_times) = 'ARRAY'
        AND JSON_LENGTH(event_times) <= 200
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE user_policy_consents (
    user_id         BIGINT                                             NOT NULL  COMMENT '인증 사용자 ID'
  , policy_version  VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin  NOT NULL  COMMENT '이용약관과 개인정보 처리방침의 공통 배포 버전'
  , accepted_at     DATETIME(3)                                        NOT NULL  COMMENT '해당 버전 최초 동의 시각(UTC)'
  , PRIMARY KEY (user_id, policy_version)
  , CONSTRAINT fk_policy_consents_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workspaces (
    workspace_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT 'Workspace ID'
  , name          VARCHAR(100)  NOT NULL                 COMMENT 'Workspace명'
  , description   VARCHAR(500)  NULL                     COMMENT '설명'
  , is_deleted    BOOLEAN       NOT NULL                 COMMENT '논리 삭제 여부'
  , created_by    BIGINT        NULL                     COMMENT '등록 사용자'
  , created_at    DATETIME      NOT NULL                 COMMENT '등록 시각'
  , updated_by    BIGINT        NULL                     COMMENT '수정 사용자'
  , updated_at    DATETIME      NULL                     COMMENT '수정 시각'
  , deleted_by    BIGINT        NULL                     COMMENT '삭제 사용자'
  , deleted_at    DATETIME      NULL                     COMMENT '삭제 시각'
  , PRIMARY KEY (workspace_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workspace_members (
    workspace_member_id  BIGINT       NOT NULL AUTO_INCREMENT  COMMENT 'Workspace 멤버 ID'
  , workspace_id         BIGINT       NOT NULL                 COMMENT 'Workspace'
  , user_id              BIGINT       NOT NULL                 COMMENT '사용자'
  , workspace_role       VARCHAR(20)  NOT NULL                 COMMENT 'OWNER / ADMIN / MEMBER'
  , status               VARCHAR(20)  NOT NULL                 COMMENT 'ACTIVE / LEFT / REMOVED'
  , joined_at            DATETIME     NOT NULL                 COMMENT '참여 시각'
  , left_at              DATETIME     NULL                     COMMENT '탈퇴 / 제외 시각'
  , created_by           BIGINT       NULL                     COMMENT '등록 사용자'
  , created_at           DATETIME     NOT NULL                 COMMENT '등록 시각'
  , updated_by           BIGINT       NULL                     COMMENT '수정 사용자'
  , updated_at           DATETIME     NULL                     COMMENT '수정 시각'
  , PRIMARY KEY (workspace_member_id)
  , UNIQUE KEY uq_workspace_members_workspace_id_user_id (workspace_id, user_id)
  , UNIQUE KEY uq_workspace_members_workspace_id_workspace_member_id (workspace_id, workspace_member_id)
  , KEY ix_workspace_members_workspace_id_status (workspace_id, status)
  , CONSTRAINT fk_workspace_members_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_workspace_members_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workspace_invitations (
    workspace_invitation_id  BIGINT                                                       NOT NULL AUTO_INCREMENT  COMMENT '초대 ID'
  , workspace_id             BIGINT                                                       NOT NULL                 COMMENT '초대 대상 Workspace'
  , email                    VARCHAR(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin  NOT NULL                 COMMENT '정규화한 초대 이메일'
  , invited_user_id          BIGINT                                                       NULL                     COMMENT '이미 가입된 사용자 또는 가입 후 연결된 사용자'
  , invited_by_member_id     BIGINT                                                       NOT NULL                 COMMENT '초대한 OWNER / ADMIN'
  , status                   VARCHAR(20)                                                  NOT NULL                 COMMENT 'PENDING / ACCEPTED / REJECTED / CANCELLED'
  , sent_at                  DATETIME                                                     NOT NULL                 COMMENT '초대 생성 시각'
  , expires_at               DATETIME                                                     NULL                     COMMENT '초대 만료 시각'
  , responded_at             DATETIME                                                     NULL                     COMMENT '수락 / 거절 시각'
  , PRIMARY KEY (workspace_invitation_id)
  , KEY ix_workspace_invites_invited_by_member_id_sent_at (invited_by_member_id, sent_at)
  , KEY ix_workspace_invites_email_sent_at (email, sent_at)
  , CONSTRAINT fk_workspace_invites_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_workspace_invites_invited_user_id
        FOREIGN KEY (invited_user_id) REFERENCES users (user_id)
  , CONSTRAINT fk_workspace_invites_invited_by_member_id
        FOREIGN KEY (workspace_id, invited_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE workspace_invitation_rate_locks (
    scope     VARCHAR(9)  NOT NULL  COMMENT '발신 계정 또는 수신 이메일 구분'
  , key_hash  BINARY(32)  NOT NULL  COMMENT 'SENDER는 발신 user_id를 10진수로 표현한 문자열, RECIPIENT는 정규화 이메일을 입력으로 하는 SHA-256. 입력을 UTF-8로 인코딩해 해시한 32바이트'
  , PRIMARY KEY (scope, key_hash)
  , CONSTRAINT ck_invitation_locks_scope CHECK (
        scope IN ('SENDER', 'RECIPIENT')
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE channels (
    channel_id           BIGINT                                             NOT NULL AUTO_INCREMENT  COMMENT 'Channel ID'
  , workspace_id         BIGINT                                             NOT NULL                 COMMENT '소속 Workspace'
  , name                 VARCHAR(150)                                       NOT NULL                 COMMENT '채널명'
  , youtube_channel_id   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin  NULL                     COMMENT '대소문자를 보존하는 YouTube Channel ID'
  , youtube_channel_url  VARCHAR(255)                                       NULL                     COMMENT '채널 URL'
  , description          VARCHAR(500)                                       NULL                     COMMENT '설명'
  , integration_status   VARCHAR(20)                                        NOT NULL                 COMMENT 'MANUAL / CONNECTED / DISCONNECTED / ERROR'
  , is_active            BOOLEAN                                            NOT NULL                 COMMENT '신규 Project에서 사용 가능 여부'
  , created_by           BIGINT                                             NULL                     COMMENT '등록 사용자'
  , created_at           DATETIME                                           NOT NULL                 COMMENT '등록 시각'
  , updated_by           BIGINT                                             NULL                     COMMENT '수정 사용자'
  , updated_at           DATETIME                                           NULL                     COMMENT '수정 시각'
  , PRIMARY KEY (channel_id)
  , UNIQUE KEY uq_channels_workspace_id_youtube_channel_id (workspace_id, youtube_channel_id)
  , UNIQUE KEY uq_channels_workspace_id_channel_id (workspace_id, channel_id)
  , CONSTRAINT fk_channels_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_groups (
    project_group_id      BIGINT        NOT NULL AUTO_INCREMENT  COMMENT 'ProjectGroup ID'
  , workspace_id          BIGINT        NOT NULL                 COMMENT '소속 Workspace'
  , name                  VARCHAR(150)  NOT NULL                 COMMENT '프로젝트 그룹명'
  , description           TEXT          NULL                     COMMENT '설명'
  , start_date            DATE          NULL                     COMMENT '시작일'
  , end_date              DATE          NULL                     COMMENT '종료일'
  , status                VARCHAR(20)   NOT NULL                 COMMENT 'PLANNING / ACTIVE / COMPLETED / CANCELLED'
  , created_by_member_id  BIGINT        NOT NULL                 COMMENT '프로젝트 그룹 생성자'
  , created_at            DATETIME      NOT NULL                 COMMENT '프로젝트 그룹 생성 시각'
  , PRIMARY KEY (project_group_id)
  , UNIQUE KEY uq_project_groups_workspace_id_project_group_id (workspace_id, project_group_id)
  , CONSTRAINT fk_project_groups_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_project_groups_created_by_member_id
        FOREIGN KEY (workspace_id, created_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE video_projects (
    project_id             BIGINT        NOT NULL AUTO_INCREMENT  COMMENT 'Project ID'
  , workspace_id           BIGINT        NOT NULL                 COMMENT '소속 Workspace'
  , channel_id             BIGINT        NOT NULL                 COMMENT '담당 Channel'
  , project_group_id       BIGINT        NULL                     COMMENT '선택적 ProjectGroup'
  , owner_member_id        BIGINT        NOT NULL                 COMMENT 'Project 소유자'
  , title                  VARCHAR(150)  NOT NULL                 COMMENT '프로젝트 제목'
  , content                TEXT          NULL                     COMMENT '기획 내용'
  , default_video_type     VARCHAR(20)   NOT NULL                 COMMENT '새 VideoContent의 초기 LONG / SHORTS 값'
  , status                 VARCHAR(20)   NOT NULL                 COMMENT 'PLANNING / EDITING / REVIEW / UPLOADED / CANCELLED'
  , version                BIGINT        NOT NULL DEFAULT 0       COMMENT '낙관적 잠금 버전'
  , due_date               DATE          NULL                     COMMENT '제작 마감일'
  , planned_upload_date    DATE          NULL                     COMMENT '업로드 예정일'
  , created_by_member_id   BIGINT        NOT NULL                 COMMENT 'Project 최초 생성자'
  , created_at             DATETIME      NOT NULL                 COMMENT 'Project 생성 시각'
  , updated_at             DATETIME      NOT NULL                 COMMENT 'Project 최종 수정 시각과 목록 기본 정렬 기준'
  , archived_by_member_id  BIGINT        NULL                     COMMENT '보관 처리 사용자'
  , archived_at            DATETIME      NULL                     COMMENT '보관 시각'
  , deleted_by_member_id   BIGINT        NULL                     COMMENT '삭제 처리 사용자'
  , deleted_at             DATETIME      NULL                     COMMENT '논리 삭제 시각'
  , PRIMARY KEY (project_id)
  , UNIQUE KEY uq_projects_workspace_id_project_id (workspace_id, project_id)
  , KEY ix_projects_workspace_id_status_archived_at (workspace_id, status, archived_at)
  , KEY ix_projects_channel_id_status (channel_id, status)
  , KEY ix_projects_project_group_id_status (project_group_id, status)
  , CONSTRAINT fk_projects_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_projects_channel_id
        FOREIGN KEY (workspace_id, channel_id) REFERENCES channels (workspace_id, channel_id)
  , CONSTRAINT fk_projects_project_group_id
        FOREIGN KEY (workspace_id, project_group_id) REFERENCES project_groups (workspace_id, project_group_id)
  , CONSTRAINT fk_projects_owner_member_id
        FOREIGN KEY (workspace_id, owner_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_projects_created_by_member_id
        FOREIGN KEY (workspace_id, created_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_projects_archived_by_member_id
        FOREIGN KEY (workspace_id, archived_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_projects_deleted_by_member_id
        FOREIGN KEY (workspace_id, deleted_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE video_contents (
    video_content_id    BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '영상 결과물 ID'
  , workspace_id        BIGINT        NOT NULL                 COMMENT '소속 Workspace'
  , primary_project_id  BIGINT        NOT NULL                 COMMENT '콘텐츠의 대표 Project'
  , title               VARCHAR(150)  NOT NULL                 COMMENT '영상 결과물 제목'
  , video_type          VARCHAR(20)   NOT NULL                 COMMENT 'LONG / SHORTS'
  , version             BIGINT        NOT NULL DEFAULT 0       COMMENT '낙관적 잠금 버전'
  , created_at          DATETIME      NOT NULL                 COMMENT '생성 시각'
  , deleted_at          DATETIME      NULL                     COMMENT '논리 삭제 시각'
  , PRIMARY KEY (video_content_id)
  , KEY ix_video_contents_workspace_id_primary_project_id (workspace_id, primary_project_id)
  , CONSTRAINT fk_video_contents_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_video_contents_primary_project_id
        FOREIGN KEY (workspace_id, primary_project_id) REFERENCES video_projects (workspace_id, project_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_video_contents (
    project_id        BIGINT    NOT NULL  COMMENT '연결 Project'
  , video_content_id  BIGINT    NOT NULL  COMMENT '연결 영상 결과물'
  , linked_at         DATETIME  NOT NULL  COMMENT '연결 시각'
  , PRIMARY KEY (project_id, video_content_id)
  , KEY ix_project_video_links_video_content_id_project_id (video_content_id, project_id)
  , CONSTRAINT fk_project_video_links_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_project_video_links_video_content_id
        FOREIGN KEY (video_content_id) REFERENCES video_contents (video_content_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE video_content_primary_project_histories (
    primary_project_history_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '대표 Project 변경 이력 ID'
  , video_content_id            BIGINT        NOT NULL                 COMMENT '대상 영상 결과물'
  , from_project_id             BIGINT        NULL                     COMMENT '이전 대표 Project, 최초 지정이면 NULL'
  , to_project_id               BIGINT        NOT NULL                 COMMENT '새 대표 Project'
  , from_project_group_id       BIGINT        NULL                     COMMENT '변경 당시 이전 ProjectGroup ID 스냅샷'
  , to_project_group_id         BIGINT        NULL                     COMMENT '변경 당시 새 ProjectGroup ID 스냅샷'
  , change_reason_type          VARCHAR(40)   NULL                     COMMENT '사용자 대표 변경 사유: MERGED / CONNECTION_CORRECTION / PERFORMANCE_ATTRIBUTION / OTHER, 최초·시스템 이력은 NULL'
  , change_reason               VARCHAR(255)  NULL                     COMMENT '변경 사유'
  , changed_by_member_id        BIGINT        NOT NULL                 COMMENT '변경 사용자'
  , changed_at                  DATETIME      NOT NULL                 COMMENT '변경 시각'
  , PRIMARY KEY (primary_project_history_id)
  , KEY ix_primary_project_history_video_content_id_changed_at (video_content_id, changed_at)
  , CONSTRAINT fk_primary_project_history_video_content_id
        FOREIGN KEY (video_content_id) REFERENCES video_contents (video_content_id)
  , CONSTRAINT fk_primary_project_history_from_project_id
        FOREIGN KEY (from_project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_primary_project_history_to_project_id
        FOREIGN KEY (to_project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_primary_project_history_changed_by_member_id
        FOREIGN KEY (changed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_members (
    project_member_id    BIGINT       NOT NULL AUTO_INCREMENT  COMMENT 'Project 참여자 ID'
  , project_id           BIGINT       NOT NULL                 COMMENT 'Project'
  , workspace_member_id  BIGINT       NOT NULL                 COMMENT 'Workspace 멤버'
  , permission_level     VARCHAR(10)  NOT NULL                 COMMENT 'EDIT / VIEW'
  , is_active            BOOLEAN      NOT NULL                 COMMENT '현재 Project 참여 여부'
  , joined_at            DATETIME     NOT NULL                 COMMENT 'Project 참여 시각'
  , left_at              DATETIME     NULL                     COMMENT 'Project 제외 시각'
  , PRIMARY KEY (project_member_id)
  , UNIQUE KEY uq_project_members_project_id_workspace_member_id (project_id, workspace_member_id)
  , UNIQUE KEY uq_project_members_project_id_project_member_id (project_id, project_member_id)
  , CONSTRAINT fk_project_members_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_project_members_workspace_member_id
        FOREIGN KEY (workspace_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_member_histories (
    project_member_history_id  BIGINT       NOT NULL AUTO_INCREMENT  COMMENT 'Project Member 이력 ID'
  , project_member_id          BIGINT       NOT NULL                 COMMENT '대상 Project Member'
  , event_type                 VARCHAR(30)  NOT NULL                 COMMENT 'BASELINE / JOINED / REJOINED / PERMISSION_CHANGED / LEFT'
  , from_permission_level      VARCHAR(10)  NULL                     COMMENT '변경 전 EDIT / VIEW'
  , to_permission_level        VARCHAR(10)  NULL                     COMMENT '변경 후 EDIT / VIEW'
  , from_is_active             BOOLEAN      NULL                     COMMENT '변경 전 참여 활성 상태'
  , to_is_active               BOOLEAN      NOT NULL                 COMMENT '변경 후 참여 활성 상태'
  , change_source              VARCHAR(30)  NOT NULL                 COMMENT 'SYSTEM / PROJECT_MEMBER_MANAGEMENT / WORKSPACE_MEMBERSHIP'
  , changed_by_member_id       BIGINT       NULL                     COMMENT '처리자. SYSTEM 초기화는 NULL'
  , changed_at                 DATETIME     NOT NULL                 COMMENT '사건 발생 시각'
  , PRIMARY KEY (project_member_history_id)
  , CONSTRAINT fk_project_member_history_project_member_id
        FOREIGN KEY (project_member_id) REFERENCES project_members (project_member_id)
  , CONSTRAINT fk_project_member_history_changed_by_member_id
        FOREIGN KEY (changed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_owner_histories (
    project_owner_history_id  BIGINT    NOT NULL AUTO_INCREMENT  COMMENT 'Project 소유권 이력 ID'
  , project_id                BIGINT    NOT NULL                 COMMENT '대상 Project'
  , from_project_member_id    BIGINT    NOT NULL                 COMMENT '이전 Owner'
  , to_project_member_id      BIGINT    NOT NULL                 COMMENT '새 Owner'
  , changed_by_member_id      BIGINT    NOT NULL                 COMMENT '처리자'
  , changed_at                DATETIME  NOT NULL                 COMMENT '이전 시각'
  , PRIMARY KEY (project_owner_history_id)
  , CONSTRAINT fk_project_owner_history_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_project_owner_history_from_project_member_id
        FOREIGN KEY (project_id, from_project_member_id) REFERENCES project_members (project_id, project_member_id)
  , CONSTRAINT fk_project_owner_history_to_project_member_id
        FOREIGN KEY (project_id, to_project_member_id) REFERENCES project_members (project_id, project_member_id)
  , CONSTRAINT fk_project_owner_history_changed_by_member_id
        FOREIGN KEY (changed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_status_histories (
    project_status_history_id  BIGINT       NOT NULL AUTO_INCREMENT  COMMENT '상태 변경 이력 ID'
  , project_id                 BIGINT       NOT NULL                 COMMENT '대상 Project'
  , from_status                VARCHAR(20)  NULL                     COMMENT '생성 전에는 NULL, 그 외 변경 전 상태'
  , to_status                  VARCHAR(20)  NOT NULL                 COMMENT '변경 후 상태'
  , changed_by_member_id       BIGINT       NOT NULL                 COMMENT '변경 사용자'
  , changed_at                 DATETIME     NOT NULL                 COMMENT '변경 시각'
  , PRIMARY KEY (project_status_history_id)
  , CONSTRAINT fk_project_status_history_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_project_status_history_changed_by_member_id
        FOREIGN KEY (changed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE task_types (
    task_type_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '작업 종류 ID'
  , workspace_id  BIGINT        NOT NULL                 COMMENT '소속 Workspace'
  , name          VARCHAR(100)  NOT NULL                 COMMENT '가편집, 종합 편집, 자막, 썸네일 등'
  , is_active     BOOLEAN       NOT NULL                 COMMENT '신규 작업에서 선택 가능 여부'
  , created_by    BIGINT        NULL                     COMMENT '등록 사용자'
  , created_at    DATETIME      NOT NULL                 COMMENT '등록 시각'
  , updated_by    BIGINT        NULL                     COMMENT '수정 사용자'
  , updated_at    DATETIME      NULL                     COMMENT '수정 시각'
  , PRIMARY KEY (task_type_id)
  , UNIQUE KEY uq_task_types_workspace_id_name (workspace_id, name)
  , CONSTRAINT fk_task_types_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_tasks (
    project_task_id             BIGINT         NOT NULL AUTO_INCREMENT  COMMENT 'Task ID'
  , project_id                  BIGINT         NOT NULL                 COMMENT 'Project'
  , task_type_id                BIGINT         NOT NULL                 COMMENT '작업 종류'
  , content                     VARCHAR(150)   NULL                     COMMENT '사용자 표시용 작업 내용'
  , assignee_project_member_id  BIGINT         NOT NULL                 COMMENT '담당 Project Member'
  , start_date                  DATE           NULL                     COMMENT '작업 시작일'
  , end_date                    DATE           NULL                     COMMENT '작업 종료일'
  , worker_amount               DECIMAL(15,2)  NOT NULL                 COMMENT '작업자 지급 예정 금액'
  , status                      VARCHAR(20)    NOT NULL                 COMMENT 'WAITING / PROGRESS / REVIEW / COMPLETED'
  , completed_at                DATETIME       NULL                     COMMENT '완료 시각'
  , version                     BIGINT         NOT NULL DEFAULT 0       COMMENT '낙관적 잠금 버전'
  , created_by_member_id        BIGINT         NOT NULL                 COMMENT '생성 사용자'
  , created_at                  DATETIME       NOT NULL                 COMMENT '생성 시각'
  , updated_by_member_id        BIGINT         NULL                     COMMENT '최종 수정 사용자'
  , updated_at                  DATETIME       NULL                     COMMENT '최종 수정 시각'
  , deleted_by_member_id        BIGINT         NULL                     COMMENT '논리 삭제 사용자'
  , deleted_at                  DATETIME       NULL                     COMMENT '논리 삭제 시각'
  , PRIMARY KEY (project_task_id)
  , KEY ix_project_tasks_project_id_status (project_id, status)
  , KEY ix_project_tasks_project_id_deleted_at_status (project_id, deleted_at, status)
  , KEY ix_project_tasks_assignee_project_member_id_end_date_status (assignee_project_member_id, end_date, status)
  , CONSTRAINT fk_project_tasks_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_project_tasks_task_type_id
        FOREIGN KEY (task_type_id) REFERENCES task_types (task_type_id)
  , CONSTRAINT fk_project_tasks_assignee_project_member_id
        FOREIGN KEY (project_id, assignee_project_member_id) REFERENCES project_members (project_id, project_member_id)
  , CONSTRAINT fk_project_tasks_created_by_member_id
        FOREIGN KEY (created_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_project_tasks_updated_by_member_id
        FOREIGN KEY (updated_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_project_tasks_deleted_by_member_id
        FOREIGN KEY (deleted_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT ck_project_tasks_date_order CHECK (
        end_date >= start_date
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE project_task_histories (
    project_task_history_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '작업 이력 ID'
  , project_task_id          BIGINT        NOT NULL                 COMMENT '대상 작업'
  , event_type               VARCHAR(30)   NOT NULL                 COMMENT 'CREATED / UPDATED / STATUS_CHANGED / REJECTED / DELETED / RESTORED'
  , from_status              VARCHAR(20)   NULL                     COMMENT '변경 전 상태'
  , to_status                VARCHAR(20)   NULL                     COMMENT '변경 후 상태'
  , rejection_reason         VARCHAR(500)  NULL                     COMMENT '반려 사유'
  , changed_fields           JSON          NULL                     COMMENT '일반 수정의 변경 필드와 이전·변경 값'
  , processed_by_member_id   BIGINT        NOT NULL                 COMMENT '처리 사용자'
  , processed_at             DATETIME      NOT NULL                 COMMENT '처리 시각'
  , PRIMARY KEY (project_task_history_id)
  , KEY ix_project_task_history_project_task_id_processed_at (project_task_id, processed_at)
  , CONSTRAINT fk_project_task_history_project_task_id
        FOREIGN KEY (project_task_id) REFERENCES project_tasks (project_task_id)
  , CONSTRAINT fk_project_task_history_processed_by_member_id
        FOREIGN KEY (processed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE chat_messages (
    chat_message_id           BIGINT       NOT NULL AUTO_INCREMENT  COMMENT '메시지 ID'
  , project_id                BIGINT       NOT NULL                 COMMENT '채팅방 역할을 하는 Project'
  , sender_project_member_id  BIGINT       NOT NULL                 COMMENT '발신 Project Member'
  , client_message_id         VARCHAR(36)  NOT NULL                 COMMENT '최초 전송 및 재시도에 사용하는 클라이언트 UUID'
  , message                   TEXT         NOT NULL                 COMMENT '메시지 본문'
  , sent_at                   DATETIME     NOT NULL                 COMMENT '전송 시각'
  , PRIMARY KEY (chat_message_id)
  , UNIQUE KEY uq_chat_messages_sender_project_member_id_client_message_id (sender_project_member_id, client_message_id)
  , KEY ix_chat_messages_project_id_chat_message_id (project_id, chat_message_id)
  , CONSTRAINT fk_chat_messages_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_chat_messages_sender_project_member_id
        FOREIGN KEY (project_id, sender_project_member_id) REFERENCES project_members (project_id, project_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE chat_room_reads (
    chat_room_read_id     BIGINT    NOT NULL AUTO_INCREMENT  COMMENT '읽음 상태 ID'
  , project_member_id     BIGINT    NOT NULL                 COMMENT 'Project 참여자'
  , last_read_message_id  BIGINT    NULL                     COMMENT '마지막으로 확인한 메시지'
  , last_read_at          DATETIME  NULL                     COMMENT '마지막 확인 시각'
  , PRIMARY KEY (chat_room_read_id)
  , UNIQUE KEY uq_chat_reads_project_member_id (project_member_id)
  , CONSTRAINT fk_chat_reads_project_member_id
        FOREIGN KEY (project_member_id) REFERENCES project_members (project_member_id)
  , CONSTRAINT fk_chat_reads_last_read_message_id
        FOREIGN KEY (last_read_message_id) REFERENCES chat_messages (chat_message_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE notifications (
    notification_id          BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '알림 ID'
  , user_id                  BIGINT        NOT NULL                 COMMENT '수신 사용자'
  , workspace_id             BIGINT        NULL                     COMMENT '관련 Workspace'
  , notification_type        VARCHAR(40)   NOT NULL                 COMMENT 'TASK_UPDATE / NEW_CHAT / WORKSPACE_INVITATION / SETTLEMENT_UPDATE 등'
  , actor_user_id            BIGINT        NULL                     COMMENT '알림을 발생시킨 사용자'
  , project_id               BIGINT        NULL                     COMMENT '관련 Project'
  , project_task_id          BIGINT        NULL                     COMMENT '관련 Task, 작업 알림 직접 이동 대상'
  , settlement_id            BIGINT        NULL                     COMMENT '관련 Settlement'
  , workspace_invitation_id  BIGINT        NULL                     COMMENT '관련 초대'
  , message_summary          VARCHAR(500)  NOT NULL                 COMMENT '화면 표시 요약'
  , created_at               DATETIME      NOT NULL                 COMMENT '알림 발생 시각'
  , read_at                  DATETIME      NULL                     COMMENT '읽음 시각'
  , PRIMARY KEY (notification_id)
  , KEY ix_notifications_user_id_read_at_created_at (user_id, read_at, created_at)
  , KEY ix_notifications_user_id_created_at_notification_id (user_id, created_at, notification_id)
  , KEY ix_notifications_project_task_id_created_at (project_task_id, created_at)
  , CONSTRAINT fk_notifications_user_id
        FOREIGN KEY (user_id) REFERENCES users (user_id)
  , CONSTRAINT fk_notifications_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_notifications_actor_user_id
        FOREIGN KEY (actor_user_id) REFERENCES users (user_id)
  , CONSTRAINT fk_notifications_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_notifications_project_task_id
        FOREIGN KEY (project_task_id) REFERENCES project_tasks (project_task_id)
  , CONSTRAINT fk_notifications_workspace_invitation_id
        FOREIGN KEY (workspace_invitation_id) REFERENCES workspace_invitations (workspace_invitation_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE expenses (
    expense_id             BIGINT         NOT NULL AUTO_INCREMENT  COMMENT 'Expense ID'
  , workspace_id           BIGINT         NOT NULL                 COMMENT '소속 Workspace'
  , scope_type             VARCHAR(20)    NOT NULL                 COMMENT 'WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT'
  , channel_id             BIGINT         NULL                     COMMENT 'Channel 직접 귀속 시 사용'
  , project_group_id       BIGINT         NULL                     COMMENT 'ProjectGroup 직접 귀속 시 사용'
  , project_id             BIGINT         NULL                     COMMENT 'Project 직접 귀속 시 사용'
  , expense_type           VARCHAR(50)    NOT NULL                 COMMENT '장소, 장비, 출연료, 라이선스, 외주, 광고비, 기타 등'
  , amount                 DECIMAL(15,2)  NOT NULL                 COMMENT '실제 비용'
  , occurred_on            DATE           NOT NULL                 COMMENT '비용 발생일'
  , memo                   VARCHAR(500)   NULL                     COMMENT '메모'
  , recorded_by_member_id  BIGINT         NOT NULL                 COMMENT '최초 입력자'
  , recorded_at            DATETIME       NOT NULL                 COMMENT '최초 입력 시각'
  , updated_by_member_id   BIGINT         NULL                     COMMENT '마지막 수정자'
  , updated_at             DATETIME       NULL                     COMMENT '마지막 수정 시각'
  , status                 VARCHAR(20)    NOT NULL                 COMMENT 'ACTIVE / VOIDED'
  , version                BIGINT         NOT NULL DEFAULT 0       COMMENT '낙관적 잠금 버전'
  , voided_by_member_id    BIGINT         NULL                     COMMENT '무효 처리 사용자'
  , voided_at              DATETIME       NULL                     COMMENT '무효 처리 시각'
  , PRIMARY KEY (expense_id)
  , KEY ix_expenses_workspace_id_occurred_on_scope_type (workspace_id, occurred_on, scope_type)
  , CONSTRAINT fk_expenses_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_expenses_channel_id
        FOREIGN KEY (channel_id) REFERENCES channels (channel_id)
  , CONSTRAINT fk_expenses_project_group_id
        FOREIGN KEY (project_group_id) REFERENCES project_groups (project_group_id)
  , CONSTRAINT fk_expenses_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_expenses_recorded_by_member_id
        FOREIGN KEY (recorded_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_expenses_updated_by_member_id
        FOREIGN KEY (updated_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_expenses_voided_by_member_id
        FOREIGN KEY (voided_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT ck_expenses_scope CHECK (
        (scope_type = 'WORKSPACE' AND channel_id IS NULL AND project_group_id IS NULL AND project_id IS NULL)
        OR (scope_type = 'CHANNEL' AND channel_id IS NOT NULL AND project_group_id IS NULL AND project_id IS NULL)
        OR (scope_type = 'PROJECT_GROUP' AND channel_id IS NULL
            AND project_group_id IS NOT NULL AND project_id IS NULL)
        OR (scope_type = 'PROJECT' AND channel_id IS NULL AND project_group_id IS NULL AND project_id IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE revenues (
    revenue_id             BIGINT         NOT NULL AUTO_INCREMENT  COMMENT 'Revenue ID'
  , workspace_id           BIGINT         NOT NULL                 COMMENT '소속 Workspace'
  , scope_type             VARCHAR(20)    NOT NULL                 COMMENT 'WORKSPACE / CHANNEL / PROJECT_GROUP / PROJECT'
  , channel_id             BIGINT         NULL                     COMMENT 'Channel 직접 귀속 시 사용'
  , project_group_id       BIGINT         NULL                     COMMENT 'ProjectGroup 직접 귀속 시 사용'
  , project_id             BIGINT         NULL                     COMMENT 'Project 직접 귀속 시 사용'
  , revenue_type           VARCHAR(50)    NOT NULL                 COMMENT 'YOUTUBE_PLATFORM / SPONSORSHIP / AFFILIATE / MERCHANDISE / MEMBERSHIP / OTHER'
  , amount                 DECIMAL(15,2)  NOT NULL                 COMMENT '실제 수익'
  , occurred_on            DATE           NOT NULL                 COMMENT '수익 발생일 또는 정산 기준일'
  , memo                   VARCHAR(500)   NULL                     COMMENT '메모'
  , recorded_by_member_id  BIGINT         NOT NULL                 COMMENT '최초 입력자'
  , recorded_at            DATETIME       NOT NULL                 COMMENT '최초 입력 시각'
  , updated_by_member_id   BIGINT         NULL                     COMMENT '마지막 수정자'
  , updated_at             DATETIME       NULL                     COMMENT '마지막 수정 시각'
  , status                 VARCHAR(20)    NOT NULL                 COMMENT 'ACTIVE / VOIDED'
  , version                BIGINT         NOT NULL DEFAULT 0       COMMENT '낙관적 잠금 버전'
  , voided_by_member_id    BIGINT         NULL                     COMMENT '무효 처리 사용자'
  , voided_at              DATETIME       NULL                     COMMENT '무효 처리 시각'
  , PRIMARY KEY (revenue_id)
  , KEY ix_revenues_workspace_id_occurred_on_scope_type (workspace_id, occurred_on, scope_type)
  , CONSTRAINT fk_revenues_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_revenues_channel_id
        FOREIGN KEY (channel_id) REFERENCES channels (channel_id)
  , CONSTRAINT fk_revenues_project_group_id
        FOREIGN KEY (project_group_id) REFERENCES project_groups (project_group_id)
  , CONSTRAINT fk_revenues_project_id
        FOREIGN KEY (project_id) REFERENCES video_projects (project_id)
  , CONSTRAINT fk_revenues_recorded_by_member_id
        FOREIGN KEY (recorded_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_revenues_updated_by_member_id
        FOREIGN KEY (updated_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT fk_revenues_voided_by_member_id
        FOREIGN KEY (voided_by_member_id) REFERENCES workspace_members (workspace_member_id)
  , CONSTRAINT ck_revenues_scope CHECK (
        (scope_type = 'WORKSPACE' AND channel_id IS NULL AND project_group_id IS NULL AND project_id IS NULL)
        OR (scope_type = 'CHANNEL' AND channel_id IS NOT NULL AND project_group_id IS NULL AND project_id IS NULL)
        OR (scope_type = 'PROJECT_GROUP' AND channel_id IS NULL
            AND project_group_id IS NOT NULL AND project_id IS NULL)
        OR (scope_type = 'PROJECT' AND channel_id IS NULL AND project_group_id IS NULL AND project_id IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE settlements (
    settlement_id           BIGINT         NOT NULL AUTO_INCREMENT  COMMENT 'Settlement ID'
  , workspace_id            BIGINT         NOT NULL                 COMMENT '소속 Workspace'
  , worker_member_id        BIGINT         NOT NULL                 COMMENT '정산 대상 작업자'
  , period_start            DATE           NOT NULL                 COMMENT '정산 시작일'
  , period_end              DATE           NOT NULL                 COMMENT '정산 종료일'
  , status                  VARCHAR(20)    NOT NULL                 COMMENT 'DRAFT / CONFIRMED / PAID'
  , total_amount            DECIMAL(15,2)  NOT NULL                 COMMENT '정산 총액'
  , version                 INT            NOT NULL DEFAULT 1       COMMENT '정산 헤더 버전'
  , created_by_member_id    BIGINT         NOT NULL                 COMMENT 'DRAFT 생성 사용자'
  , created_at              DATETIME       NOT NULL                 COMMENT '정산 생성 시각'
  , confirmed_by_member_id  BIGINT         NULL                     COMMENT '확정 사용자'
  , confirmed_at            DATETIME       NULL                     COMMENT '확정 시각'
  , paid_by_member_id       BIGINT         NULL                     COMMENT '지급 완료 처리 사용자'
  , paid_at                 DATETIME       NULL                     COMMENT '지급 완료 시각'
  , PRIMARY KEY (settlement_id)
  , KEY ix_settlements_workspace_id_worker_period (workspace_id, worker_member_id, period_start, period_end)
  , CONSTRAINT fk_settlements_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_settlements_worker_member_id
        FOREIGN KEY (workspace_id, worker_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_settlements_created_by_member_id
        FOREIGN KEY (workspace_id, created_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_settlements_confirmed_by_member_id
        FOREIGN KEY (workspace_id, confirmed_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT fk_settlements_paid_by_member_id
        FOREIGN KEY (workspace_id, paid_by_member_id) REFERENCES workspace_members (workspace_id, workspace_member_id)
  , CONSTRAINT ck_settlements_period_order CHECK (
        period_end >= period_start
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE settlement_items (
    settlement_item_id       BIGINT         NOT NULL AUTO_INCREMENT  COMMENT 'Settlement Item ID'
  , settlement_id            BIGINT         NOT NULL                 COMMENT 'Settlement Header'
  , project_task_id          BIGINT         NOT NULL                 COMMENT '정산 대상 Task'
  , amount_snapshot          DECIMAL(15,2)  NOT NULL                 COMMENT '확정 시점 지급 금액 스냅샷'
  , project_title_snapshot   VARCHAR(150)   NULL                     COMMENT '확정 시점 프로젝트 제목'
  , task_type_name_snapshot  VARCHAR(100)   NULL                     COMMENT '확정 시점 작업 종류명'
  , completed_at_snapshot    DATETIME       NOT NULL                 COMMENT '초안 계산 또는 확정 시점 작업 완료 일시'
  , PRIMARY KEY (settlement_item_id)
  , UNIQUE KEY uq_settlement_items_project_task_id (project_task_id)
  , CONSTRAINT fk_settlement_items_settlement_id
        FOREIGN KEY (settlement_id) REFERENCES settlements (settlement_id)
  , CONSTRAINT fk_settlement_items_project_task_id
        FOREIGN KEY (project_task_id) REFERENCES project_tasks (project_task_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE youtube_publications (
    publication_id                BIGINT                                             NOT NULL AUTO_INCREMENT  COMMENT 'YouTube 게시물 ID'
  , workspace_id                  BIGINT                                             NOT NULL                 COMMENT '소속 Workspace'
  , video_content_id              BIGINT                                             NOT NULL                 COMMENT '게시된 영상 결과물'
  , channel_id                    BIGINT                                             NOT NULL                 COMMENT '실제 게시 Channel'
  , youtube_video_id              VARCHAR(11) CHARACTER SET ascii COLLATE ascii_bin  NOT NULL                 COMMENT '대소문자를 보존하는 YouTube Video ID'
  , lifecycle_status              VARCHAR(20)                                        NOT NULL                 COMMENT 'CURRENT / SUPERSEDED / REMOVED'
  , current_channel_id            BIGINT                                             GENERATED ALWAYS AS (
        CASE WHEN lifecycle_status = 'CURRENT' THEN channel_id ELSE NULL END
    ) STORED COMMENT 'CURRENT 게시물의 채널 ID'
  , removal_reason                VARCHAR(20)                                        NULL                     COMMENT 'REMOVED 사유: UNAVAILABLE / INCORRECT'
  , superseded_by_publication_id  BIGINT                                             NULL                     COMMENT '이 게시물을 대체한 새 게시물'
  , published_at                  DATETIME                                           NULL                     COMMENT '실제 게시 일시'
  , version                       BIGINT                                             NOT NULL                 COMMENT '낙관적 잠금 버전'
  , created_at                    DATETIME                                           NOT NULL                 COMMENT '등록 시각'
  , PRIMARY KEY (publication_id)
  , UNIQUE KEY uq_youtube_publications_workspace_id_youtube_video_id (workspace_id, youtube_video_id)
  , UNIQUE KEY uq_youtube_publications_video_content_id_current_channel_id (video_content_id, current_channel_id)
  , KEY ix_youtube_publications_content_channel_lifecycle (video_content_id, channel_id, lifecycle_status)
  , KEY ix_youtube_publications_channel_id_published_at (channel_id, published_at)
  , KEY ix_youtube_publications_predecessors_channel_id_lifecycle_status (superseded_by_publication_id, channel_id, lifecycle_status)
  , CONSTRAINT fk_youtube_publications_workspace_id
        FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id)
  , CONSTRAINT fk_youtube_publications_video_content_id
        FOREIGN KEY (video_content_id) REFERENCES video_contents (video_content_id)
  , CONSTRAINT fk_youtube_publications_channel_id
        FOREIGN KEY (workspace_id, channel_id) REFERENCES channels (workspace_id, channel_id)
  , CONSTRAINT fk_youtube_publications_superseded_by_publication_id
        FOREIGN KEY (superseded_by_publication_id) REFERENCES youtube_publications (publication_id)
  , CONSTRAINT ck_youtube_publications_lifecycle CHECK (
        (lifecycle_status = 'CURRENT' AND superseded_by_publication_id IS NULL AND removal_reason IS NULL)
        OR (lifecycle_status = 'SUPERSEDED' AND superseded_by_publication_id IS NOT NULL
            AND removal_reason IS NULL)
        OR (lifecycle_status = 'REMOVED' AND superseded_by_publication_id IS NULL
            AND removal_reason IS NOT NULL AND removal_reason IN ('UNAVAILABLE', 'INCORRECT'))
    )
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE youtube_publication_status_histories (
    publication_status_history_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '게시물 상태 변경 이력 ID'
  , publication_id                 BIGINT        NOT NULL                 COMMENT '대상 게시물'
  , from_status                    VARCHAR(20)   NULL                     COMMENT '이전 상태, 최초 생성이면 NULL'
  , to_status                      VARCHAR(20)   NOT NULL                 COMMENT '변경 상태'
  , from_removal_reason            VARCHAR(20)   NULL                     COMMENT '변경 전 REMOVED 사유'
  , to_removal_reason              VARCHAR(20)   NULL                     COMMENT '변경 후 REMOVED 사유'
  , related_publication_id         BIGINT        NULL                     COMMENT '대체 또는 복원에 관련된 게시물'
  , change_reason                  VARCHAR(255)  NULL                     COMMENT '사용자 입력 또는 시스템 기록 사유'
  , changed_by_member_id           BIGINT        NOT NULL                 COMMENT '변경 사용자'
  , changed_at                     DATETIME      NOT NULL                 COMMENT '변경 시각'
  , PRIMARY KEY (publication_status_history_id)
  , KEY ix_publication_status_history_publication_id_changed_at (publication_id, changed_at)
  , CONSTRAINT fk_publication_status_history_publication_id
        FOREIGN KEY (publication_id) REFERENCES youtube_publications (publication_id)
  , CONSTRAINT fk_publication_status_history_related_publication_id
        FOREIGN KEY (related_publication_id) REFERENCES youtube_publications (publication_id)
  , CONSTRAINT fk_publication_status_history_changed_by_member_id
        FOREIGN KEY (changed_by_member_id) REFERENCES workspace_members (workspace_member_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE video_performances (
    video_performance_id  BIGINT        NOT NULL AUTO_INCREMENT  COMMENT '성과 ID'
  , publication_id        BIGINT        NOT NULL                 COMMENT '연결 YouTube 게시물'
  , view_count            BIGINT        NULL                     COMMENT '마지막 성공 조회수, 누락 시 NULL'
  , like_count            BIGINT        NULL                     COMMENT '마지막 성공 좋아요 수, 누락 시 NULL'
  , comment_count         BIGINT        NULL                     COMMENT '마지막 성공 댓글 수, 누락 시 NULL'
  , sync_status           VARCHAR(20)   NOT NULL                 COMMENT 'SUCCESS / ERROR'
  , last_attempted_at     DATETIME      NULL                     COMMENT '마지막 동기화 작업의 첫 외부 호출 시작 시각'
  , last_success_at       DATETIME      NULL                     COMMENT '마지막 성공 시각'
  , last_error_message    VARCHAR(500)  NULL                     COMMENT '마지막 오류 요약'
  , PRIMARY KEY (video_performance_id)
  , UNIQUE KEY uq_video_performances_publication_id (publication_id)
  , KEY ix_video_performances_last_success_at (last_success_at)
  , CONSTRAINT fk_video_performances_publication_id
        FOREIGN KEY (publication_id) REFERENCES youtube_publications (publication_id)
) ENGINE=InnoDB DEFAULT CHARACTER SET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE notifications
    ADD CONSTRAINT fk_notifications_settlement_id
        FOREIGN KEY (settlement_id) REFERENCES settlements (settlement_id);
