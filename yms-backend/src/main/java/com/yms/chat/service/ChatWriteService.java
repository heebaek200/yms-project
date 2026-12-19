package com.yms.chat.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.error.PersistenceConstraints;
import com.yms._core.realtime.StompClientSessions;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.service.SessionService;
import com.yms.chat.dto.ChatMessageView;
import com.yms.chat.dto.ChatRoomView.ReadState;
import com.yms.chat.entity.ChatMessage;
import com.yms.chat.entity.ChatRoomRead;
import com.yms.chat.repository.ChatMessageRepository;
import com.yms.chat.repository.ChatQueries;
import com.yms.chat.repository.ChatQueries.RoomSnapshot;
import com.yms.chat.repository.ChatRoomReadRepository;
import com.yms.notification.service.NotificationService;
import com.yms.project.entity.ProjectMember;
import com.yms.project.entity.VideoProject;
import com.yms.workspace.service.WorkspaceMemberAccess;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 채팅 저장과 읽음 갱신을 권한 변경과 같은 순서의 잠금 아래 수행합니다. */
@Service
public class ChatWriteService {
    private static final String MESSAGE_KEY = "uq_chat_messages_sender_project_member_id_client_message_id";
    private static final int NOTIFICATION_SUMMARY_LENGTH = 500;
    private final EntityManager entities;
    private final WorkspaceMemberAccess workspaceAccess;
    private final ChatMessageRepository messages;
    private final ChatRoomReadRepository reads;
    private final ChatQueries chat;
    private final NotificationService notifications;
    private final ChatLiveEvents events;
    private final StompClientSessions clients;
    private final SessionService sessions;
    private final Clock clock;
    private final TransactionTemplate sending;

    ChatWriteService(EntityManager entities, WorkspaceMemberAccess workspaceAccess, ChatMessageRepository messages,
            ChatRoomReadRepository reads, ChatQueries chat, NotificationService notifications, ChatLiveEvents events,
            StompClientSessions clients, SessionService sessions, Clock clock, PlatformTransactionManager transactions) {
        this.entities = entities;
        this.workspaceAccess = workspaceAccess;
        this.messages = messages;
        this.reads = reads;
        this.chat = chat;
        this.notifications = notifications;
        this.events = events;
        this.clients = clients;
        this.sessions = sessions;
        this.clock = clock;
        sending = new TransactionTemplate(transactions);
        sending.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        sending.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * 정규화된 발신 요청을 저장하며 중복이면 이미 커밋된 메시지를 반환합니다.
     * 제약 충돌 시 실패한 트랜잭션을 롤백한 뒤 최신 참여 권한으로 동일 키를 다시 확인합니다.
     */
    public ChatMessageView send(YmsPrincipal principal, long projectId, String clientMessageId, String body) {
        try {
            return sending.execute(status -> sendInTransaction(principal, projectId, clientMessageId, body));
        } catch (DataIntegrityViolationException conflict) {
            if (!PersistenceConstraints.matches(conflict, MESSAGE_KEY)) {
                throw conflict;
            }
            return sending.execute(status -> sendInTransaction(principal, projectId, clientMessageId, body));
        }
    }

    /** 방의 메시지를 읽음 처리하고, 오래된 요청에도 현재 읽음 위치와 집계를 반환합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReadState markRead(long userId, long projectId, long messageId) {
        Participant participant = lockParticipant(userId, projectId);
        if (!messages.existsByChatMessageIdAndProjectId(messageId, projectId)) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        ChatRoomRead reading = reads.findByProjectMemberId(participant.memberId()).orElse(null);
        boolean changed = true;
        if (reading == null) {
            reads.save(new ChatRoomRead(participant.memberId(), messageId, now()));
        } else {
            changed = reading.advance(messageId, now());
        }
        RoomSnapshot snapshot = chat.room(participant.project().getWorkspaceId(), projectId, userId).getFirst();
        notifications.chatRead(userId, projectId, snapshot.room().unreadCount(), changed);
        if (changed) {
            events.roomUpdated(participant.project().getWorkspaceId(), snapshot);
        }
        return new ReadState(snapshot.room().lastReadMessageId(), snapshot.room().lastMessageId(),
                snapshot.room().unreadCount());
    }

    private ChatMessageView sendInTransaction(YmsPrincipal principal, long projectId, String clientId, String body) {
        long userId = principal.userId();
        Participant participant = lockParticipant(userId, projectId);
        ChatMessage stored = messages.findBySenderProjectMemberIdAndClientMessageId(participant.memberId(), clientId)
                .orElse(null);
        if (stored != null && !stored.getMessage().equals(body)) {
            throw new ApiException(ApiErrorCode.CHAT_MESSAGE_ID_CONFLICT);
        }
        VideoProject project = participant.project();
        if (stored == null && project.getArchivedAt() != null) {
            throw new ApiException(ApiErrorCode.ARCHIVED_PROJECT_CHAT_SEND_FORBIDDEN);
        }
        String senderName = chat.senderName(userId).orElseThrow(ChatWriteService::forbiddenChat);
        Long previous = chat.previousMessageId(projectId, stored == null ? null : stored.getChatMessageId());
        if (stored != null) {
            requireCurrentSend(principal);
            return messageView(stored, previous, userId, senderName);
        }
        ChatMessage added = messages.saveAndFlush(new ChatMessage(projectId, participant.memberId(), clientId,
                body, now()));
        ChatMessageView view = messageView(added, previous, userId, senderName);
        List<RoomSnapshot> rooms = chat.room(project.getWorkspaceId(), projectId, null);
        String summary = body.substring(0, body.offsetByCodePoints(0,
                Math.min(NOTIFICATION_SUMMARY_LENGTH, body.codePointCount(0, body.length()))));
        for (RoomSnapshot room : rooms) {
            if (room.userId() != userId) {
                notifications.chatMessage(room.userId(), userId, project.getWorkspaceId(), projectId,
                        project.getTitle(), senderName, summary);
            }
        }
        // 사용자 외래 키를 참조하는 저장을 먼저 실행해 세션 갱신과 교차 잠금을 피합니다.
        entities.flush();
        requireCurrentSend(principal);
        events.newMessage(view, project.getWorkspaceId(), rooms);
        return view;
    }

    private void requireCurrentSend(YmsPrincipal principal) {
        // 세션 행을 잠가 활동 시간을 갱신한 뒤, 대기 중에 종료된 인증이면 업무 저장도 롤백합니다.
        clients.recordAcceptedSend(principal);
        if (!sessions.isCurrent(principal)) {
            throw new ApiException(ApiErrorCode.UNAUTHORIZED_SESSION);
        }
    }

    private Participant lockParticipant(long userId, long projectId) {
        long workspaceId = entities.createQuery("""
                SELECT p.workspaceId FROM VideoProject p WHERE p.projectId = :projectId AND p.deletedAt IS NULL
                """, Long.class).setParameter("projectId", projectId).getResultList().stream().findFirst()
                .orElseThrow(ChatWriteService::forbiddenChat);
        long workspaceMemberId;
        try {
            workspaceMemberId = workspaceAccess.requireMemberForWrite(userId, workspaceId);
        } catch (ApiException denied) {
            if (denied.code() == ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS) {
                throw forbiddenChat();
            }
            throw denied;
        }
        VideoProject project = entities.find(VideoProject.class, projectId, LockModeType.PESSIMISTIC_WRITE);
        if (project == null || project.getDeletedAt() != null) {
            throw forbiddenChat();
        }
        ProjectMember member = entities.createQuery("""
                SELECT pm FROM ProjectMember pm
                WHERE pm.projectId = :projectId AND pm.workspaceMemberId = :workspaceMemberId
                """, ProjectMember.class).setParameter("projectId", projectId)
                .setParameter("workspaceMemberId", workspaceMemberId).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList().stream().findFirst().orElseThrow(ChatWriteService::forbiddenChat);
        String permission = member.getPermissionLevel();
        if (!member.isActive() || (!"EDIT".equals(permission) && !"VIEW".equals(permission))) {
            throw forbiddenChat();
        }
        return new Participant(project, member.getProjectMemberId());
    }

    private static ApiException forbiddenChat() {
        return new ApiException(ApiErrorCode.FORBIDDEN_CHAT_ACCESS);
    }

    private static ChatMessageView messageView(ChatMessage message, Long previous, long senderUserId,
            String senderName) {
        return new ChatMessageView(message.getChatMessageId(), previous, message.getProjectId(),
                message.getClientMessageId(), message.getSenderProjectMemberId(), senderUserId, senderName,
                message.getMessage(), message.getSentAt());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record Participant(VideoProject project, long memberId) {
    }
}
