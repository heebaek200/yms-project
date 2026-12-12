-- 로컬 가상 데이터의 예약 이메일이나 ID가 이미 사용 중이면 시드 전체를 건너뜁니다.
SET @yms_local_seed_allowed =
    NOT EXISTS (SELECT 1 FROM users WHERE email IN ('owner@local.yms.test', 'worker@local.yms.test'))
    AND NOT EXISTS (SELECT 1 FROM users WHERE user_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM user_roles WHERE user_role_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM workspaces WHERE workspace_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM workspace_members WHERE workspace_member_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM channels WHERE channel_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM project_groups WHERE project_group_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM video_projects WHERE project_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM project_members WHERE project_member_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM task_types WHERE task_type_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM project_tasks WHERE project_task_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM chat_messages WHERE chat_message_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM chat_room_reads WHERE chat_room_read_id IN (910001, 910002))
    AND NOT EXISTS (SELECT 1 FROM settlements WHERE settlement_id = 910001)
    AND NOT EXISTS (SELECT 1 FROM settlement_items WHERE settlement_item_id = 910001);

INSERT INTO users (user_id, email, password_hash, name, profile_setup_completed_at, created_at)
SELECT 910001, 'owner@local.yms.test', '$2a$12$UVFbjKg5I7zdoVVtbfwgOOoTmAgdVU4hSZGZtKLtZtNP0N9QPMgIO', '로컬 팀장', '2026-01-01 00:00:00', '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 'worker@local.yms.test', '$2a$12$UVFbjKg5I7zdoVVtbfwgOOoTmAgdVU4hSZGZtKLtZtNP0N9QPMgIO', '로컬 편집자', '2026-01-01 00:00:00', '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO user_roles (user_role_id, user_id, role_name, is_active, created_at)
SELECT 910001, 910001, 'CREATOR', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910002, 'EDITOR', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO workspaces (workspace_id, name, description, is_deleted, created_by, created_at)
SELECT 910001, '로컬 제작팀', '작업 배정과 정산 조회 연습용 제작팀', FALSE, 910001, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, created_at)
SELECT 910001, 910001, 910001, 'OWNER', 'ACTIVE', '2026-01-01 00:00:00', '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910001, 910002, 'MEMBER', 'ACTIVE', '2026-01-01 00:00:00', '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
SELECT 910001, 910001, '로컬 채널', 'MANUAL', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO project_groups (project_group_id, workspace_id, name, status, created_by_member_id, created_at)
SELECT 910001, 910001, '인터뷰 시리즈', 'ACTIVE', 910001, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO video_projects (
    project_id
  , workspace_id
  , channel_id
  , project_group_id
  , owner_member_id
  , title
  , default_video_type
  , status
  , created_by_member_id
  , created_at
  , updated_at
)
SELECT 910001, 910001, 910001, 910001, 910001, '첫 인터뷰 영상', 'LONG', 'EDITING', 910001, '2026-01-01 00:00:00', '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level, is_active, joined_at)
SELECT 910001, 910001, 910001, 'EDIT', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910001, 910002, 'EDIT', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO project_member_histories (project_member_id, event_type, to_permission_level, to_is_active, change_source, changed_at)
SELECT project_member_id, 'BASELINE', permission_level, is_active, 'SYSTEM', joined_at
  FROM project_members
 WHERE @yms_local_seed_allowed
   AND project_member_id IN (910001, 910002);

INSERT INTO task_types (task_type_id, workspace_id, name, is_active, created_at)
SELECT 910001, 910001, '편집', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910001, '자막', TRUE, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO project_tasks (
    project_task_id
  , project_id
  , task_type_id
  , content
  , assignee_project_member_id
  , worker_amount
  , status
  , completed_at
  , created_by_member_id
  , created_at
)
SELECT 910001, 910001, 910001, '인터뷰 가편집', 910002, 75000.00, 'COMPLETED', '2026-01-10 03:00:00', 910001, '2026-01-01 00:00:00'
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910001, 910002, '인터뷰 자막 작성', 910002, 25000.00, 'PROGRESS', NULL, 910001, '2026-01-02 00:00:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO chat_messages (chat_message_id, project_id, sender_project_member_id, client_message_id, message, sent_at)
SELECT 910001, 910001, 910001, 'a0f44da2-6ae8-4701-9521-faeac7ab6a76', '가편집이 끝났습니다. 자막 초안을 올려 주세요.', '2026-01-10 03:15:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO chat_room_reads (chat_room_read_id, project_member_id)
SELECT 910001, 910001
 WHERE @yms_local_seed_allowed
 UNION ALL
SELECT 910002, 910002
 WHERE @yms_local_seed_allowed;

INSERT INTO settlements (
    settlement_id
  , workspace_id
  , worker_member_id
  , period_start
  , period_end
  , status
  , total_amount
  , created_by_member_id
  , created_at
  , confirmed_by_member_id
  , confirmed_at
)
SELECT 910001, 910001, 910002, '2026-01-01', '2026-01-31', 'CONFIRMED', 75000.00, 910001, '2026-02-01 01:00:00', 910001, '2026-02-01 01:05:00'
 WHERE @yms_local_seed_allowed;

INSERT INTO settlement_items (
    settlement_item_id
  , settlement_id
  , project_task_id
  , amount_snapshot
  , project_title_snapshot
  , task_type_name_snapshot
  , completed_at_snapshot
)
SELECT 910001, 910001, 910001, 75000.00, '첫 인터뷰 영상', '편집', '2026-01-10 03:00:00'
 WHERE @yms_local_seed_allowed;

SET @yms_local_seed_allowed = NULL;
