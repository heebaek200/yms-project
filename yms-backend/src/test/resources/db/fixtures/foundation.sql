-- 정산·채팅·역할 조회를 검증할 때만 빈 테스트 DB에 적용합니다.
INSERT INTO users (user_id, email, password_hash, name, profile_setup_completed_at, created_at)
VALUES (101, 'owner@example.test', '$2a$12$UVFbjKg5I7zdoVVtbfwgOOoTmAgdVU4hSZGZtKLtZtNP0N9QPMgIO', 'Owner', '2026-01-01 00:00:00', '2026-01-01 00:00:00')
     , (102, 'worker@example.test', '$2a$12$UVFbjKg5I7zdoVVtbfwgOOoTmAgdVU4hSZGZtKLtZtNP0N9QPMgIO', 'Worker', '2026-01-01 00:00:00', '2026-01-01 00:00:00')
     , (103, 'outsider@example.test', '$2a$12$UVFbjKg5I7zdoVVtbfwgOOoTmAgdVU4hSZGZtKLtZtNP0N9QPMgIO', 'Outsider', NULL, '2026-01-01 00:00:00');

INSERT INTO user_roles (user_id, role_name, is_active, created_at)
VALUES (101, 'CREATOR', TRUE, '2026-01-01 00:00:00')
     , (102, 'EDITOR', TRUE, '2026-01-01 00:00:00');

INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
VALUES (201, 'Foundation Workspace', FALSE, '2026-01-01 00:00:00');

INSERT INTO workspace_members (workspace_member_id, workspace_id, user_id, workspace_role, status, joined_at, created_at)
VALUES (301, 201, 101, 'OWNER', 'ACTIVE', '2026-01-01 00:00:00', '2026-01-01 00:00:00')
     , (302, 201, 102, 'MEMBER', 'ACTIVE', '2026-01-01 00:00:00', '2026-01-01 00:00:00');

INSERT INTO channels (channel_id, workspace_id, name, integration_status, is_active, created_at)
VALUES (401, 201, 'Test Channel', 'MANUAL', TRUE, '2026-01-01 00:00:00');

INSERT INTO video_projects (
    project_id
  , workspace_id
  , channel_id
  , owner_member_id
  , title
  , default_video_type
  , status
  , created_by_member_id
  , created_at
  , updated_at
)
VALUES (501, 201, 401, 301, 'First Project', 'LONG', 'EDITING', 301, '2026-01-01 00:00:00', '2026-01-01 00:00:00');

INSERT INTO project_members (project_member_id, project_id, workspace_member_id, permission_level, is_active, joined_at)
VALUES (601, 501, 301, 'EDIT', TRUE, '2026-01-01 00:00:00')
     , (602, 501, 302, 'EDIT', TRUE, '2026-01-01 00:00:00');

INSERT INTO task_types (task_type_id, workspace_id, name, is_active, created_at)
VALUES (701, 201, 'Video Editing', TRUE, '2026-01-01 00:00:00');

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
VALUES (801, 501, 701, 'Edit first draft', 602, 100.25, 'COMPLETED', '2026-01-10 03:00:00', 301, '2026-01-01 00:00:00')
     , (802, 501, 701, 'Edit final draft', 602, 200.75, 'COMPLETED', '2026-01-12 03:00:00', 301, '2026-01-02 00:00:00');

INSERT INTO chat_room_reads (chat_room_read_id, project_member_id)
VALUES (901, 601)
     , (902, 602);
