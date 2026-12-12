package com.yms.notification.service;

import com.yms._core.realtime.StompReplies;
import com.yms.notification.dto.NotificationEvent;
import com.yms.notification.service.NotificationService;
import com.yms.support.MysqlTestConfiguration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ActiveProfiles("test")
@SpringBootTest
@Import(MysqlTestConfiguration.class)
@Sql("/db/fixtures/foundation.sql")
class InvitationNotificationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NotificationService notifications;

    @Autowired
    private PlatformTransactionManager transactions;

    @MockitoBean
    private StompReplies replies;

    @Test
    void sendsOnlyTheCommittedInvitationToTheRecipient() {
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            invitationAndNotification(7901);
            verifyNoInteractions(replies);
            status.setRollbackOnly();
        });
        assertThat(notificationCount(7901)).isZero();
        verifyNoInteractions(replies);

        transaction.executeWithoutResult(status -> {
            invitationAndNotification(7902);
            verifyNoInteractions(replies);
        });
        assertThat(notificationCount(7902)).isEqualTo(1);
        ArgumentCaptor<NotificationEvent> event = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(replies).sendToUser(eq(103L), eq("/user/queue/notifications"), event.capture());
        NotificationEvent published = event.getValue();
        assertThat(published.notificationType()).isEqualTo("WORKSPACE_INVITATION");
        assertThat(published.workspaceInvitationId()).isEqualTo(7902L);
        assertThat(published.workspaceId()).isEqualTo(201L);
        assertThat(published.projectId()).isNull();
        assertThat(published.senderName()).isEqualTo("Owner");
    }

    private void invitationAndNotification(long id) {
        jdbc.update("""
                INSERT INTO workspace_invitations (
                    workspace_invitation_id, workspace_id, email, invited_user_id, invited_by_member_id, status
                  , sent_at, expires_at
                ) VALUES (?, 201, 'outsider@example.test', 103, 301, 'PENDING', CURRENT_TIMESTAMP
                        , CURRENT_TIMESTAMP + INTERVAL 7 DAY)
                """, id);
        notifications.workspaceInvitation(103L, 201L, id, 101L, "Owner", "제작팀 초대가 도착했습니다.");
    }

    private Integer notificationCount(long invitationId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notifications WHERE workspace_invitation_id = ?",
                Integer.class, invitationId);
    }
}
