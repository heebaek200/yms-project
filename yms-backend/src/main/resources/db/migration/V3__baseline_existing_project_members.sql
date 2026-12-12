-- 업무 감사가 시작되기 전 참여 행에는 알 수 있는 당시 상태만 한 번 기록합니다.
INSERT INTO project_member_histories (
    project_member_id
  , event_type
  , to_permission_level
  , to_is_active
  , change_source
  , changed_at
)
SELECT pm.project_member_id
     , 'BASELINE'
     , pm.permission_level
     , pm.is_active
     , 'SYSTEM'
     , pm.joined_at
  FROM project_members pm
 WHERE NOT EXISTS (
       SELECT 1
         FROM project_member_histories h
        WHERE h.project_member_id = pm.project_member_id
          AND h.event_type IN ('BASELINE', 'JOINED')
 );
