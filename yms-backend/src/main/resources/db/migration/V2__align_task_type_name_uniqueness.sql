-- 이름 표기는 보존하고 앞뒤 공백과 영문 A-Z만 중복 비교용으로 정규화합니다.
-- LOWER와 Unicode 대소문자 무시 콜레이션은 영문 밖의 문자도 같게 볼 수 있습니다.
ALTER TABLE task_types
    ADD COLUMN name_key VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
        GENERATED ALWAYS AS (
            REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
            REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
            REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(
            REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(TRIM(name)
              , 'A', 'a'), 'B', 'b'), 'C', 'c'), 'D', 'd'), 'E', 'e')
              , 'F', 'f'), 'G', 'g'), 'H', 'h'), 'I', 'i'), 'J', 'j'), 'K', 'k'), 'L', 'l')
              , 'M', 'm'), 'N', 'n'), 'O', 'o'), 'P', 'p'), 'Q', 'q'), 'R', 'r'), 'S', 's')
              , 'T', 't'), 'U', 'u'), 'V', 'v'), 'W', 'w'), 'X', 'x'), 'Y', 'y'), 'Z', 'z')
        ) VIRTUAL NOT NULL INVISIBLE COMMENT '작업 종류명 중복 비교 키'
  , ADD UNIQUE KEY uq_task_types_workspace_id_name_key (workspace_id, name_key)
  , DROP INDEX uq_task_types_workspace_id_name;
