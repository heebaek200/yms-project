package com.yms._core.config;

import com.yms.chat.entity.ChatRoomRead;
import com.yms.task.entity.ProjectTask;
import com.yms.task.entity.TaskType;
import com.yms.user.entity.UserPolicyConsent;
import com.yms.user.entity.UserPolicyConsentId;
import com.yms.support.MysqlTestConfiguration;
import jakarta.persistence.EntityManager;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles("test")
@SpringBootTest
@Import(MysqlTestConfiguration.class)
@Transactional
class PersistenceFoundationTest {
    @Autowired
    private EntityManager entities;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @Sql("/db/fixtures/foundation.sql")
    void followsLazyAndScopedAssociationsWithoutReplacingScalarIds() {
        ProjectTask task = entities.find(ProjectTask.class, 801L);

        assertThat(task.getProjectId()).isEqualTo(501L);
        assertThat(Hibernate.isInitialized(task.getProject())).isFalse();
        assertThat(Hibernate.isInitialized(task.getAssigneeProjectMember())).isFalse();
        assertThat(task.getProject().getTitle()).isEqualTo("First Project");
        assertThat(task.getAssigneeProjectMemberId()).isEqualTo(602L);
        assertThat(task.getAssigneeProjectMember().getWorkspaceMember().getUser().getEmail())
                .isEqualTo("worker@example.test");
        assertThat(entities.find(ChatRoomRead.class, 902L).getProjectMember().getProjectMemberId()).isEqualTo(602L);

        String owner = entities.createQuery("""
                select account.email from VideoProject project
                join project.ownerMember owner join owner.user account
                where project.projectId = :projectId
                """, String.class).setParameter("projectId", 501L).getSingleResult();
        assertThat(owner).isEqualTo("owner@example.test");
    }

    @Test
    @Sql("/db/fixtures/foundation.sql")
    void mapsAnAssociationFromAnEmbeddedKeyWithoutDuplicatingTheForeignKeyValue() {
        jdbc.update("""
                INSERT INTO user_policy_consents (user_id, policy_version, accepted_at)
                VALUES (101, 'test-v1', '2026-01-01 00:00:00.123')
                """);

        UserPolicyConsent consent = entities.find(UserPolicyConsent.class, new UserPolicyConsentId(101L, "test-v1"));
        assertThat(consent.getId().getUserId()).isEqualTo(101L);
        assertThat(consent.getUser().getEmail()).isEqualTo("owner@example.test");
    }

    @Test
    @Sql("/db/fixtures/foundation.sql")
    void compositeForeignKeyStillRejectsAnAssigneeFromAnotherProject() {
        jdbc.update("""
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
                ) VALUES (502, 201, 401, 301, 'Other project', 'LONG', 'EDITING', 301, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        jdbc.update("""
                INSERT INTO project_members (
                    project_member_id, project_id, workspace_member_id, permission_level, is_active, joined_at
                ) VALUES (603, 502, 302, 'EDIT', TRUE, CURRENT_TIMESTAMP)
                """);

        assertThatThrownBy(() -> jdbc.update("""
                UPDATE project_tasks SET assignee_project_member_id = 603 WHERE project_task_id = 801
                """)).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("fk_project_tasks_assignee");
    }

    @Test
    @Sql("/db/fixtures/foundation.sql")
    void comparesTaskTypeNamesByTrimmedEnglishCaseWithinEachWorkspace() {
        jdbc.update("""
                INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
                VALUES (202, 'Other workspace', FALSE, CURRENT_TIMESTAMP)
                """);
        insertTaskType(702L, 201L, "Cafe", false);
        insertTaskType(703L, 201L, "Caf\u00e9", true);
        insertTaskType(704L, 201L, "Caf\u00c9", true);
        insertTaskType(705L, 202L, "CAFE", true);

        assertThat(jdbc.queryForList("""
                SELECT name
                  FROM task_types
                 WHERE task_type_id BETWEEN 702 AND 705
                 ORDER BY task_type_id
                """, String.class)).containsExactly("Cafe", "Caf\u00e9", "Caf\u00c9", "CAFE");
        TaskType existing = entities.createQuery("""
                select taskType from TaskType taskType
                where taskType.workspaceId = :workspaceId and taskType.nameKey = :nameKey
                """, TaskType.class).setParameter("workspaceId", 201L).setParameter("nameKey", "cafe")
                .getSingleResult();
        assertThat(existing.getName()).isEqualTo("Cafe");
        assertThat(existing.getNameKey()).isEqualTo("cafe");
        assertThat(existing.isActive()).isFalse();
        assertThatThrownBy(() -> insertTaskType(706L, 201L, "  CAFE  ", true))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uq_task_types_workspace_id_name_key");
    }

    @Test
    void runningLocalSeedAgainPreservesExistingData() {
        populateLocalSeed();
        jdbc.update("UPDATE video_projects SET title = 'Edited title' WHERE project_id = 910001");

        populateLocalSeed();

        assertThat(count("SELECT COUNT(*) FROM users WHERE user_id IN (910001, 910002)")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM project_tasks WHERE project_id = 910001")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM settlement_items WHERE settlement_id = 910001")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT title FROM video_projects WHERE project_id = 910001", String.class))
                .isEqualTo("Edited title");
    }

    @Test
    void skipsEntireSeedWhenAnExistingAccountUsesAReservedEmailAtAnotherId() {
        jdbc.update("""
                INSERT INTO users (user_id, email, name, created_at)
                VALUES (41, 'owner@local.yms.test', 'Existing account', '2026-01-01 00:00:00')
                """);

        populateLocalSeed();

        assertThat(count("SELECT COUNT(*) FROM users WHERE email = 'owner@local.yms.test' AND user_id = 41"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM users WHERE user_id IN (910001, 910002)")).isZero();
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE user_id = 41")).isZero();
        assertThat(count("SELECT COUNT(*) FROM workspaces WHERE workspace_id = 910001")).isZero();
    }

    @Test
    void skipsEntireSeedWhenAnExistingWorkspaceUsesAReservedId() {
        jdbc.update("""
                INSERT INTO workspaces (workspace_id, name, is_deleted, created_at)
                VALUES (910001, 'Existing workspace', FALSE, '2026-01-01 00:00:00')
                """);

        populateLocalSeed();

        assertThat(jdbc.queryForObject("SELECT name FROM workspaces WHERE workspace_id = 910001", String.class))
                .isEqualTo("Existing workspace");
        assertThat(count("SELECT COUNT(*) FROM workspace_members WHERE workspace_id = 910001")).isZero();
        assertThat(count("SELECT COUNT(*) FROM users WHERE user_id IN (910001, 910002)")).isZero();
    }

    private void populateLocalSeed() {
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator(new ClassPathResource("db/seed/local.sql"));
        seed.setSqlScriptEncoding("UTF-8");
        seed.execute(jdbc.getDataSource());
    }

    private void insertTaskType(long taskTypeId, long workspaceId, String name, boolean active) {
        jdbc.update("""
                INSERT INTO task_types (task_type_id, workspace_id, name, is_active, created_at)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)
                """, taskTypeId, workspaceId, name, active);
    }

    private Integer count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }
}
