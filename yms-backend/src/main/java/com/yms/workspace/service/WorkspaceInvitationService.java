package com.yms.workspace.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.response.PageResponse;
import com.yms._core.security.ResourceAccessGuard;
import com.yms.auth.service.AuthRateLimitService;
import com.yms.auth.service.OpaqueTokens;
import com.yms.integration.mail.MailGateway;
import com.yms.notification.service.NotificationService;
import com.yms.user.service.UserLookupService;
import com.yms.user.service.UserLookupService.AccountSummary;
import com.yms.workspace.dto.InvitationResponses.Answer;
import com.yms.workspace.dto.InvitationResponses.Created;
import com.yms.workspace.dto.InvitationResponses.Incoming;
import com.yms.workspace.dto.InvitationResponses.JoinedWorkspace;
import com.yms.workspace.dto.InvitationResponses.Sent;
import com.yms.workspace.dto.InvitationResponses.SentPage;
import com.yms.workspace.entity.Workspace;
import com.yms.workspace.entity.WorkspaceInvitation;
import com.yms.workspace.entity.WorkspaceMember;
import com.yms.workspace.repository.WorkspaceInvitationRateLockRepository;
import com.yms.workspace.repository.WorkspaceInvitationRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 제작팀 초대의 접근 권한, 생성 한도, 상태 전이와 전달 경계를 관리합니다. */
@Service
public class WorkspaceInvitationService {
    private static final Logger LOG = LoggerFactory.getLogger(WorkspaceInvitationService.class);
    private static final Set<String> RECEIVED_FILTERS = Set.of("PENDING", "ACCEPTED", "REJECTED", "CANCELLED", "ALL");
    private static final Set<String> SENT_FILTERS = Set.of("PENDING", "ACCEPTED", "REJECTED", "CANCELLED", "EXPIRED", "ALL");
    private static final Duration SENDER_WINDOW = Duration.ofHours(1);
    private static final Duration RECIPIENT_WINDOW = Duration.ofHours(24);
    private static final String CREATED = "멤버 초대를 생성했습니다.";
    private static final String MAIL_FAILED = "초대를 생성했습니다. 메일 발송을 확인할 수 없습니다. "
            + "다시 보내려면 기존 초대를 취소하고 새 초대를 생성해 주세요.";
    private static final DateTimeFormatter MAIL_DATE = DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneId.of("Asia/Seoul"));

    private final WorkspaceInvitationRepository invitations;
    private final WorkspaceInvitationRateLockRepository rateLocks;
    private final EntityManager entities;
    private final ResourceAccessGuard access;
    private final UserLookupService accounts;
    private final AuthRateLimitService smtpBudget;
    private final NotificationService notifications;
    private final MailGateway mail;
    private final Clock clock;
    private final String webOrigin;
    private final TransactionTemplate createTransaction;

    /** 초대의 영속성, 접근 검사, 알림 및 공용 메일 예약을 연결합니다. */
    public WorkspaceInvitationService(WorkspaceInvitationRepository invitations,
            WorkspaceInvitationRateLockRepository rateLocks, EntityManager entities, ResourceAccessGuard access,
            UserLookupService accounts, AuthRateLimitService smtpBudget, NotificationService notifications,
            MailGateway mail, Clock clock, @Value("${yms.web-origin}") String webOrigin,
            PlatformTransactionManager transactions) {
        this.invitations = invitations;
        this.rateLocks = rateLocks;
        this.entities = entities;
        this.access = access;
        this.accounts = accounts;
        this.smtpBudget = smtpBudget;
        this.notifications = notifications;
        this.mail = mail;
        this.clock = clock;
        this.webOrigin = webOrigin;
        this.createTransaction = new TransactionTemplate(transactions);
        this.createTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.createTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 인증 사용자가 받은 초대를 계정 ID와 소유 확인 이메일로 조회합니다. */
    @Transactional(readOnly = true)
    public List<Incoming> incoming(long userId, String status) {
        String filter = filter(status, RECEIVED_FILTERS);
        AccountSummary account = accounts.requireAccount(userId);
        TypedQuery<WorkspaceInvitation> query = entities.createQuery("""
                SELECT i FROM WorkspaceInvitation i
                JOIN FETCH i.workspace JOIN FETCH i.invitedByMember inviter JOIN FETCH inviter.user
                WHERE (i.invitedUserId = :userId OR i.email = :email)
                """ + filterExpression(filter) + " ORDER BY i.sentAt DESC, i.workspaceInvitationId DESC",
                WorkspaceInvitation.class).setParameter("userId", userId).setParameter("email", account.email());
        bindStatus(query, filter, now());
        return query.getResultList().stream().map(WorkspaceInvitationService::incoming).toList();
    }

    /** 제작팀 관리자가 볼 수 있는 발송 내역을 조회하고 마지막 페이지를 넘으면 보정합니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SentPage sent(long userId, long workspaceId, String status, String keyword, String rawPage, String rawSize) {
        access.requireWorkspaceAdmin(userId, workspaceId);
        String filter = filter(status, SENT_FILTERS);
        long page = paginationValue(rawPage, 1, Long.MAX_VALUE);
        int size = (int) paginationValue(rawSize, 20, 100);
        String pattern = keyword == null || keyword.isBlank() ? null : contains(keyword.strip());
        Instant asOf = now();
        String condition = " WHERE i.workspaceId = :workspaceId" + filterExpression(filter)
                + (pattern == null ? "" : " AND LOWER(i.email) LIKE :pattern ESCAPE '!'");
        TypedQuery<Long> count = entities.createQuery("SELECT COUNT(i) FROM WorkspaceInvitation i" + condition, Long.class);
        bindSent(count, workspaceId, filter, pattern, asOf);
        PageResponse.Window window = PageResponse.window(page, size, count.getSingleResult(), PageResponse.Numbering.ONE_BASED);
        TypedQuery<WorkspaceInvitation> query = entities.createQuery("""
                SELECT i FROM WorkspaceInvitation i JOIN FETCH i.invitedByMember inviter JOIN FETCH inviter.user
                """ + condition + " ORDER BY i.sentAt DESC, i.workspaceInvitationId DESC", WorkspaceInvitation.class);
        bindSent(query, workspaceId, filter, pattern, asOf);
        List<Sent> items = query.setFirstResult(Math.toIntExact(window.offset())).setMaxResults(size).getResultList()
                .stream().map(WorkspaceInvitationService::sent).toList();
        return new SentPage(items, window.totalCount(), window.page(), window.pageSize());
    }

    /** 초대와 예약을 커밋한 뒤 미가입 주소에만 메일을 한 번 발송합니다. */
    public Created create(long actorId, long workspaceId, String rawEmail) {
        String email = rawEmail.strip().toLowerCase(Locale.ROOT);
        if (email.length() > 255) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        Stored stored;
        try {
            stored = Objects.requireNonNull(createTransaction.execute(status -> createPending(actorId, workspaceId, email)));
        } catch (DataAccessException | TransactionException failure) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
        if (stored.mailRequired()) {
            try {
                mail.deliver(email, "YMS 제작팀 초대", "제작팀: " + stored.workspaceName() + "\n만료: "
                        + MAIL_DATE.format(stored.data().expiresAt()) + "\n" + webOrigin
                        + "/workspaces?invitationId=" + stored.data().invitationId() + "\n"
                        + "이 초대를 수락하려면 초대를 받은 이메일 주소로 가입해 주세요.");
            } catch (RuntimeException failure) {
                LOG.warn("제작팀 초대 메일을 SMTP에 전달하지 못했습니다.");
                return new Created(stored.data(), MAIL_FAILED);
            }
        }
        return new Created(stored.data(), CREATED);
    }

    /** 최신 수신 정보와 멤버십을 다시 확인해 초대와 멤버십을 함께 수락합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Answer accept(long userId, long invitationId) {
        return respond(userId, invitationId, true);
    }

    /** 인증 계정이 받은 유효한 대기 초대를 거절합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Answer reject(long userId, long invitationId) {
        return respond(userId, invitationId, false);
    }

    /** 해당 제작팀의 관리자가 보낸 유효 초대를 취소합니다. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Sent cancel(long userId, long invitationId) {
        InviteKey key = invitationKey(invitationId);
        lockRecipient(key.email());
        requireWorkspace(key.workspaceId());
        List<WorkspaceMember> members = lockMembers(key.workspaceId(), List.of(userId));
        requireAdmin(member(members, userId));
        WorkspaceInvitation invitation = lockInvitation(invitationId);
        requirePending(invitation, now());
        invitation.cancel();
        return sent(invitation);
    }

    private Stored createPending(long actorId, long workspaceId, String email) {
        rateLocks.lockOrCreate("SENDER", key(Long.toString(actorId)));
        lockRecipient(email);
        Workspace workspace = requireWorkspace(workspaceId);
        Long recipientId = accounts.findAccountByEmail(email).map(AccountSummary::userId).orElse(null);
        List<Long> ids = recipientId == null || recipientId == actorId ? List.of(actorId) : List.of(actorId, recipientId);
        List<WorkspaceMember> members = lockMembers(workspaceId, ids);
        WorkspaceMember actor = requireAdmin(member(members, actorId));
        if (recipientId != null && active(member(members, recipientId))) {
            throw new ApiException(ApiErrorCode.ALREADY_WORKSPACE_MEMBER);
        }
        Instant sentAt = now();
        if (!entities.createQuery("""
                SELECT i.workspaceInvitationId FROM WorkspaceInvitation i
                WHERE i.workspaceId = :workspaceId AND i.email = :email AND i.status = 'PENDING'
                AND (i.expiresAt IS NULL OR i.expiresAt > :now)
                """, Long.class).setParameter("workspaceId", workspaceId).setParameter("email", email)
                .setParameter("now", sentAt).setMaxResults(1).getResultList().isEmpty()) {
            throw new ApiException(ApiErrorCode.PENDING_INVITATION_EXISTS);
        }
        reserveLimits(actorId, email, sentAt);
        WorkspaceInvitation invitation = invitations.save(new WorkspaceInvitation(workspaceId, email, recipientId,
                actor.getWorkspaceMemberId(), sentAt));
        String senderName = accounts.requireAccount(actorId).name();
        if (recipientId != null) {
            notifications.workspaceInvitation(recipientId, workspaceId, invitation.getWorkspaceInvitationId(), actorId,
                    senderName, workspace.getName() + " 제작팀에 초대되었습니다.");
        }
        return new Stored(sent(invitation, senderName), workspace.getName(), recipientId == null);
    }

    private Answer respond(long userId, long invitationId, boolean accept) {
        InviteKey key = invitationKey(invitationId);
        lockRecipient(key.email());
        Workspace workspace = requireWorkspace(key.workspaceId());
        WorkspaceMember membership = member(lockMembers(key.workspaceId(), List.of(userId)), userId);
        WorkspaceInvitation invitation = lockInvitation(invitationId);
        if (!Objects.equals(invitation.getInvitedUserId(), userId)
                && !invitation.getEmail().equals(accounts.requireAccount(userId).email())) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_INVITATION);
        }
        Instant now = now();
        requirePending(invitation, now);
        if (!accept) {
            invitation.reject(now);
            return new Answer(invitationId, "REJECTED", null);
        }
        if (active(membership)) {
            throw new ApiException(ApiErrorCode.ALREADY_WORKSPACE_MEMBER);
        }
        if (membership == null) {
            entities.persist(new WorkspaceMember(key.workspaceId(), userId, "MEMBER", userId, now));
        } else {
            membership.restore(userId, now);
        }
        invitation.accept(userId, now);
        return new Answer(invitationId, "ACCEPTED",
                new JoinedWorkspace(key.workspaceId(), workspace.getName(), "MEMBER", 0));
    }

    private void reserveLimits(long actorId, String email, Instant now) {
        long senderWait = retrySeconds(entities.createQuery("""
                SELECT i.sentAt FROM WorkspaceInvitation i JOIN i.invitedByMember sender
                WHERE sender.userId = :actorId AND i.sentAt > :start AND i.sentAt <= :now
                ORDER BY i.sentAt DESC, i.workspaceInvitationId DESC
                """, Instant.class).setParameter("actorId", actorId), SENDER_WINDOW, now, 20);
        long recipientWait = retrySeconds(entities.createQuery("""
                SELECT i.sentAt FROM WorkspaceInvitation i
                WHERE i.email = :email AND i.sentAt > :start AND i.sentAt <= :now
                ORDER BY i.sentAt DESC, i.workspaceInvitationId DESC
                """, Instant.class).setParameter("email", email), RECIPIENT_WINDOW, now, 3);
        long smtpWait = 0;
        try {
            // 공용 예산을 확인한 뒤 로컬 한도에 걸리면 같은 트랜잭션에서 예약도 롤백한다.
            smtpBudget.reserveWorkspaceInvitation();
        } catch (ApiException failure) {
            if (failure.code() != ApiErrorCode.AUTH_RATE_LIMITED) {
                throw failure;
            }
            smtpWait = Objects.requireNonNull(failure.retryAfterSeconds());
        }
        long retry = Math.max(smtpWait, Math.max(senderWait, recipientWait));
        if (retry > 0) {
            throw new ApiException(ApiErrorCode.WORKSPACE_INVITATION_RATE_LIMITED, Duration.ofSeconds(retry));
        }
    }

    private static long retrySeconds(TypedQuery<Instant> query, Duration duration, Instant now, int capacity) {
        return query.setParameter("start", now.minus(duration)).setParameter("now", now)
                .setFirstResult(capacity - 1).setMaxResults(1).getResultList().stream().findFirst()
                .map(oldest -> Duration.between(now, oldest.plus(duration)).toSeconds()).orElse(0L);
    }

    private List<WorkspaceMember> lockMembers(long workspaceId, List<Long> userIds) {
        return entities.createQuery("""
                SELECT wm FROM WorkspaceMember wm WHERE wm.workspaceId = :workspaceId
                AND wm.userId IN :userIds ORDER BY wm.workspaceMemberId
                """, WorkspaceMember.class).setParameter("workspaceId", workspaceId).setParameter("userIds", userIds)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList();
    }

    private static WorkspaceMember member(List<WorkspaceMember> members, long userId) {
        return members.stream().filter(member -> member.getUserId() == userId).findFirst().orElse(null);
    }

    private Workspace requireWorkspace(long workspaceId) {
        Workspace workspace = entities.find(Workspace.class, workspaceId);
        if (workspace == null || workspace.isDeleted()) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        }
        return workspace;
    }

    private static boolean active(WorkspaceMember member) {
        return member != null && "ACTIVE".equals(member.getStatus());
    }

    private static WorkspaceMember requireAdmin(WorkspaceMember member) {
        if (!active(member)) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ACCESS);
        }
        if (!"OWNER".equals(member.getWorkspaceRole()) && !"ADMIN".equals(member.getWorkspaceRole())) {
            throw new ApiException(ApiErrorCode.FORBIDDEN_WORKSPACE_ADMIN);
        }
        return member;
    }

    private InviteKey invitationKey(long invitationId) {
        return entities.createQuery("""
                SELECT i.workspaceId, i.email FROM WorkspaceInvitation i WHERE i.workspaceInvitationId = :id
                """, Object[].class).setParameter("id", invitationId).getResultList().stream().findFirst()
                .map(values -> new InviteKey((Long) values[0], (String) values[1]))
                .orElseThrow(() -> new ApiException(ApiErrorCode.WORKSPACE_INVITATION_NOT_FOUND));
    }

    private WorkspaceInvitation lockInvitation(long invitationId) {
        return Optional.ofNullable(entities.find(WorkspaceInvitation.class, invitationId, LockModeType.PESSIMISTIC_WRITE))
                .orElseThrow(() -> new ApiException(ApiErrorCode.WORKSPACE_INVITATION_NOT_FOUND));
    }

    private static void requirePending(WorkspaceInvitation invitation, Instant now) {
        if (!"PENDING".equals(invitation.getStatus())) {
            throw new ApiException(ApiErrorCode.WORKSPACE_INVITATION_NOT_PENDING);
        }
        if (invitation.getExpiresAt() != null && !invitation.getExpiresAt().isAfter(now)) {
            throw new ApiException(ApiErrorCode.WORKSPACE_INVITATION_EXPIRED);
        }
    }

    private static Sent sent(WorkspaceInvitation invitation) {
        return sent(invitation, invitation.getInvitedByMember().getUser().getName());
    }

    private static Sent sent(WorkspaceInvitation invitation, String sender) {
        return new Sent(invitation.getWorkspaceInvitationId(), invitation.getWorkspaceId(), invitation.getEmail(),
                sender, invitation.getStatus(), invitation.getSentAt(), invitation.getExpiresAt(), invitation.getRespondedAt());
    }

    private static Incoming incoming(WorkspaceInvitation invitation) {
        return new Incoming(invitation.getWorkspaceInvitationId(), invitation.getWorkspaceId(),
                invitation.getWorkspace().getName(), invitation.getInvitedByMember().getUser().getName(),
                invitation.getStatus(), invitation.getSentAt(), invitation.getExpiresAt());
    }

    private static String filter(String status, Set<String> allowed) {
        String result = status == null ? "PENDING" : status;
        if (!allowed.contains(result)) {
            throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
        }
        return result;
    }

    private static long paginationValue(String raw, long defaultValue, long max) {
        if (raw == null) {
            return defaultValue;
        }
        try {
            long value = Long.parseLong(raw);
            if (value > 0 && value <= max) {
                return value;
            }
        } catch (NumberFormatException invalid) {
            throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
        }
        throw new ApiException(ApiErrorCode.INVALID_FILTER_OPTION);
    }

    private static String filterExpression(String status) {
        return switch (status) {
            case "ALL" -> "";
            case "PENDING" -> " AND i.status = 'PENDING' AND (i.expiresAt IS NULL OR i.expiresAt > :now)";
            case "EXPIRED" -> " AND i.status = 'PENDING' AND i.expiresAt <= :now";
            default -> " AND i.status = :status";
        };
    }

    private static void bindStatus(TypedQuery<?> query, String status, Instant asOf) {
        if ("PENDING".equals(status) || "EXPIRED".equals(status)) {
            query.setParameter("now", asOf);
        } else if (!"ALL".equals(status)) {
            query.setParameter("status", status);
        }
    }

    private static void bindSent(TypedQuery<?> query, long workspaceId, String status, String pattern, Instant asOf) {
        bindStatus(query.setParameter("workspaceId", workspaceId), status, asOf);
        if (pattern != null) {
            query.setParameter("pattern", pattern);
        }
    }

    private static String contains(String text) {
        return "%" + text.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    private void lockRecipient(String email) {
        rateLocks.lockOrCreate("RECIPIENT", key(email));
    }

    private static byte[] key(String value) {
        return OpaqueTokens.hash(value.getBytes(StandardCharsets.UTF_8));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private record InviteKey(long workspaceId, String email) {
    }

    private record Stored(Sent data, String workspaceName, boolean mailRequired) {
    }
}
