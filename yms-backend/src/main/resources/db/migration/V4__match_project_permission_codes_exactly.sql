-- 권한 조회가 Java의 대소문자 구별 검사와 동일한 결과를 내도록 비교 규칙을 맞춥니다.
ALTER TABLE project_members
    MODIFY COLUMN permission_level VARCHAR(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
        NOT NULL COMMENT 'EDIT / VIEW';
