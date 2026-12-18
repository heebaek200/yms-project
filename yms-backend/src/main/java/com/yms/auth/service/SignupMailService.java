package com.yms.auth.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.integration.google.GoogleIdentity;
import com.yms.integration.mail.MailGateway;
import com.yms.user.service.UserLookupService;
import com.yms.workspace.repository.WorkspaceInvitationRepository;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** Reserves signup mail before checking account existence; dispatches at most one message after commit. */
@Service
public class SignupMailService {

    private static final Logger LOG = LoggerFactory.getLogger(SignupMailService.class);
    private final AuthRateLimitService limits;
    private final SignupTokenService tokens;
    private final GoogleSignupCookie googleCookies;
    private final SessionService sessions;
    private final UserLookupService users;
    private final MailGateway mail;
    private final WorkspaceInvitationRepository invitations;
    private final ApplicationEventPublisher events;
    private final TaskExecutor tasks;
    private final String origin;
    private final Clock clock;
    private final TransactionTemplate tokenWrites;

    /** Receives the transaction, mail and account boundaries without exposing SMTP details to the caller. */
    public SignupMailService(AuthRateLimitService limits, SignupTokenService tokens, GoogleSignupCookie googleCookies,
                             SessionService sessions, UserLookupService users, MailGateway mail,
                             ApplicationEventPublisher events, @Qualifier("verificationMailExecutor") TaskExecutor tasks,
                             @Value("${yms.web-origin:${YMS_WEB_ORIGIN:http://localhost:5173}}") String origin,
                             Clock clock, PlatformTransactionManager transactions, WorkspaceInvitationRepository invitations) {
        this.limits = limits;
        this.tokens = tokens;
        this.googleCookies = googleCookies;
        this.sessions = sessions;
        this.users = users;
        this.mail = mail;
        this.invitations = invitations;
        this.events = events;
        this.tasks = tasks;
        this.origin = origin;
        this.clock = clock;
        this.tokenWrites = new TransactionTemplate(transactions);
        tokenWrites.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tokenWrites.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Accepts a regular signup request without revealing whether its address is registered. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void acceptEmail(String email, InetAddress source, Long invitationId) {
        String normalizedEmail = normalize(email);
        limits.reserveSignupMail(normalizedEmail, source);
        events.publishEvent(new ReservedMail(normalizedEmail, null, null, null, clock.instant(), invitationId));
    }

    /** Accepts a verified OAuth result that still needs ownership verification by email. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BrowserCookie acceptGoogle(GoogleIdentity identity, String previousCookie, String revision,
                                      String issuanceToken, InetAddress source, Long invitationId) {
        if (identity.ownsEmail() || identity.email().isEmpty() || OpaqueTokens.decodeOrNull(revision, 16) == null) {
            throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
        }
        sessions.requireOpenIssuance(issuanceToken);
        String normalizedEmail = normalize(identity.email());
        limits.reserveSignupMail(normalizedEmail, source);
        String cookie = googleCookies.reuseOrCreate(previousCookie, identity);
        sessions.finishWithoutSession(issuanceToken);
        events.publishEvent(new ReservedMail(normalizedEmail, identity, cookie, revision, clock.instant(), invitationId));
        return new BrowserCookie(cookie, SignupTokenService.LIFETIME);
    }

    /** Starts the private delivery only for a committed reservation. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void afterCommit(ReservedMail request) {
        try {
            tasks.execute(() -> dispatch(request));
        } catch (RuntimeException exception) {
            LOG.warn("가입 확인 메일 작업을 시작할 수 없습니다.");
        }
    }

    private void dispatch(ReservedMail request) {
        try {
            boolean google = request.google() != null;
            String link = tokenWrites.execute(status -> {
                // 가입 완료와 같은 주소 잠금으로 계정 확인과 새 링크 저장을 직렬화합니다.
                limits.lockSignupAddress(request.email());
                if (users.existsByEmail(request.email())) {
                    return null;
                }
                // 접수 응답에는 초대 유무를 드러내지 않고 검증된 번호만 메일로 전달합니다.
                Long id = request.invitationId();
                String query = id != null && invitations.isPendingForEmail(id, request.email(), clock.instant())
                        ? "?invitationId=" + id : "";
                if (google) {
                    return origin + "/signup/google/confirm" + query + "#token=" + tokens.issueGoogle(request.google(),
                            request.cookie(), request.revision(), request.reservedAt());
                }
                return origin + "/signup/confirm" + query + "#token=" + tokens.issueEmail(request.email());
            });
            if (link == null) {
                return;
            }
            mail.deliver(request.email(), "YMS 가입 이메일 확인", SignupMailContent.text(link),
                    SignupMailContent.html(link));
        } catch (RuntimeException exception) {
            // The accepted reservation still counts, and the next request can reserve a new attempt.
            LOG.warn("가입 확인 메일을 발송하지 못했습니다.");
        }
    }

    private static String normalize(String email) {
        if (email == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > 255 || normalized.lastIndexOf('@') <= 0 || normalized.endsWith("@")) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return normalized;
    }

    /** Carries the confirmation cookie value and the lifetime to use in the response. */
    public record BrowserCookie(String value, Duration maxAge) {
        /** Omits the browser cookie secret from diagnostic output. */
        @Override
        public String toString() {
            return "BrowserCookie[maxAge=" + maxAge + "]";
        }
    }

    record ReservedMail(String email, GoogleIdentity google, String cookie, String revision, Instant reservedAt,
                        Long invitationId) {
        @Override
        public String toString() {
            return "ReservedMail";
        }
    }
}
