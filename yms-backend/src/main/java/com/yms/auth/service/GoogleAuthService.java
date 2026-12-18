package com.yms.auth.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms._core.security.YmsPrincipal;
import com.yms.auth.repository.GoogleIdentityRepository;
import com.yms.auth.service.AuthRateLimitService.AuthAttemptResult;
import com.yms.auth.service.SignupMailService.BrowserCookie;
import com.yms.auth.service.SignupTokenService.BrowserProof;
import com.yms.auth.service.SignupTokenService.Verification;
import com.yms.integration.google.GoogleIdentity;
import com.yms.integration.google.GoogleOAuthAttemptService;
import com.yms.integration.google.GoogleOAuthAttemptService.CallbackResult;
import com.yms.integration.google.GoogleOAuthAttemptService.Cancelled;
import com.yms.integration.google.GoogleOAuthAttemptService.LinkReady;
import com.yms.integration.google.GoogleOAuthAttemptService.LinkRequired;
import com.yms.integration.google.GoogleOAuthAttemptService.LoginDisposition;
import com.yms.integration.google.GoogleOAuthAttemptService.LoginReady;
import com.yms.integration.google.GoogleOAuthAttemptService.StartedAttempt;
import com.yms.user.entity.User;
import com.yms.user.service.UserCredentialsService;
import com.yms.user.service.UserLookupService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Google OAuth 시도, 계정 연결과 서버 세션의 업무 규칙을 적용합니다. */
@Service
public class GoogleAuthService {
    private static final String GOOGLE = "GOOGLE";
    private static final String EMAIL_UNIQUE = "uq_users_email";
    private static final String SUBJECT_UNIQUE = "uq_google_identities_issuer_subject";

    private final GoogleOAuthAttemptService attempts;
    private final GoogleIdentityRepository identities;
    private final UserLookupService users;
    private final UserCredentialsService credentials;
    private final SessionService sessions;
    private final SessionIssuanceService issuances;
    private final AuthRateLimitService limits;
    private final SignupTokenService tokens;
    private final SignupMailService mail;
    private final EntityManager entities;
    private final Clock clock;
    private final TransactionTemplate writes;

    /** 인증 저장소와 쓰기 경계를 연결합니다. Google API 호출은 쓰기 트랜잭션에서 수행하지 않습니다. */
    public GoogleAuthService(GoogleOAuthAttemptService attempts, GoogleIdentityRepository identities,
            UserLookupService users, UserCredentialsService credentials, SessionService sessions,
            SessionIssuanceService issuances, AuthRateLimitService limits, SignupTokenService tokens,
            SignupMailService mail, EntityManager entities, Clock clock, PlatformTransactionManager transactions) {
        this.attempts = attempts;
        this.identities = identities;
        this.users = users;
        this.credentials = credentials;
        this.sessions = sessions;
        this.issuances = issuances;
        this.limits = limits;
        this.tokens = tokens;
        this.mail = mail;
        this.entities = entities;
        this.clock = clock;
        writes = new TransactionTemplate(transactions);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 브라우저의 현재 인증 변경값을 확인하고 비로그인 OAuth 시도를 시작합니다. */
    public StartedAttempt startLogin(String cookie, String revision) {
        requireEncoded(revision, 16);
        sessions.requireAnonymous(cookie);
        return attempts.startLogin(revision);
    }

    /** 현재 이메일 로그인 세션에만 사용할 수 있는 OAuth 계정 연결 시도를 시작합니다. */
    public StartedAttempt startLink(String cookie, YmsPrincipal principal) {
        String context = sessions.emailLinkContext(cookie, principal);
        return attempts.startLink(principal.userId(), context);
    }

    /** 콜백 상태를 한 번 처리하고 토큰이나 신원을 포함하지 않는 화면 이동 결과를 반환합니다. */
    public Redirect callback(String sessionCookie, String attemptCookie, String state, String code, String error) {
        CallbackResult result;
        try {
            result = attempts.acceptCallback(attemptCookie, state, code, error, this::classifyLogin);
        } catch (ApiException | DataAccessException failure) {
            return Redirect.LOGIN_FAILED;
        }
        return switch (result) {
            case LoginReady ignored -> Redirect.COMPLETE;
            case LinkRequired ignored -> Redirect.LINK_REQUIRED;
            case Cancelled cancelled -> cancelled.link()
                    ? (cancelled.byUser() ? Redirect.LINK_CANCELLED : Redirect.LINK_FAILED)
                    : (cancelled.byUser() ? Redirect.LOGIN_CANCELLED : Redirect.LOGIN_FAILED);
            case LinkReady ready -> connect(sessionCookie, ready);
        };
    }

    /** 검증된 OAuth 결과를 한 번 사용해 기존 계정 로그인, 신규 계정 생성 또는 메일 접수를 처리합니다. */
    public Completion complete(String sessionCookie, String attemptCookie, String signupCookie,
            String attemptId, Long invitationId, String revision, String issuance, InetAddress source) {
        requireEncoded(attemptId, 16);
        requireEncoded(revision, 16);
        issuances.verifyOpen(issuance);
        sessions.requireAnonymous(sessionCookie);
        return attempts.completeLogin(attemptCookie, attemptId, revision, identity -> {
            try {
                return writeCompletion(identity, sessionCookie, signupCookie, revision, issuance, source, invitationId);
            } catch (DataIntegrityViolationException failure) {
                if (!hasConstraint(failure, EMAIL_UNIQUE, SUBJECT_UNIQUE)) {
                    throw failure;
                }
                // 별도 이메일에서 같은 Google 계정이 먼저 연결됐으면 새 트랜잭션에서 기존 연결로 로그인합니다.
                return writeCompletion(identity, sessionCookie, signupCookie, revision, issuance, source, invitationId);
            }
        });
    }

    /** 같은 브라우저의 이메일 링크로 신규 사용자, Google 연결과 서버 세션을 한 번에 저장합니다. */
    public SessionGrant confirmEmail(String sessionCookie, String signupCookie, String token, String revision,
            String issuance, InetAddress source) {
        requireEncoded(token, 32);
        requireEncoded(revision, 16);
        issuances.verifyOpen(issuance);
        sessions.requireAnonymous(sessionCookie);
        BrowserProof proof = new BrowserProof(signupCookie, revision);
        Verification checked = limits.evaluateSignupConfirmation(source, () -> verifyLink(token, proof));
        try {
            return Objects.requireNonNull(writes.execute(status -> {
                sessions.requireOpenIssuance(issuance);
                sessions.requireAnonymous(sessionCookie);
                limits.lockSignupAddress(checked.normalizedEmail());
                Verification locked = tokens.lock(token, proof);
                if (find(locked.google()).isPresent()) {
                    throw new ApiException(ApiErrorCode.GOOGLE_SIGNUP_CONFLICT);
                }
                requireUnusedEmail(locked.normalizedEmail());
                SessionService.ReplacementContext replacement = sessions.captureReplacement(sessionCookie);
                return register(locked.google(), issuance, replacement);
            }));
        } catch (ApiException failure) {
            if (failure.code() == ApiErrorCode.INVALID_SIGNUP_TOKEN) {
                // 쓰기 잠금 전에 같은 주소의 링크가 소비된 실패도 공용 확인 한도에 기록합니다.
                return limits.evaluateSignupConfirmation(source, AuthAttemptResult::rejected);
            }
            throw failure;
        } catch (DataIntegrityViolationException failure) {
            if (hasConstraint(failure, SUBJECT_UNIQUE)) {
                throw new ApiException(ApiErrorCode.GOOGLE_SIGNUP_CONFLICT);
            }
            if (hasConstraint(failure, EMAIL_UNIQUE)) {
                throw new ApiException(ApiErrorCode.GOOGLE_LINK_REQUIRED);
            }
            throw failure;
        }
    }

    private Completion writeCompletion(GoogleIdentity identity, String sessionCookie, String signupCookie,
            String revision, String issuance, InetAddress source, Long invitationId) {
        return Objects.requireNonNull(writes.execute(status -> {
            sessions.requireOpenIssuance(issuance);
            sessions.requireAnonymous(sessionCookie);
            SessionService.ReplacementContext replacement = sessions.captureReplacement(sessionCookie);
            Optional<com.yms.auth.entity.GoogleIdentity> connection = find(identity);
            if (connection.isPresent()) {
                return new SignedIn(sessions.issue(issuance, replacement, connection.get().getUserId(), GOOGLE));
            }
            if (identity.email().isEmpty()) {
                throw new ApiException(ApiErrorCode.INVALID_GOOGLE_RESULT);
            }
            if (!identity.ownsEmail()) {
                return new MailRequired(mail.acceptGoogle(identity, signupCookie, revision, issuance, source, invitationId));
            }
            limits.lockSignupAddress(identity.email());
            Optional<com.yms.auth.entity.GoogleIdentity> current = find(identity);
            if (current.isPresent()) {
                return new SignedIn(sessions.issue(issuance, replacement, current.get().getUserId(), GOOGLE));
            }
            requireUnusedEmail(identity.email());
            return new SignedIn(register(identity, issuance, replacement));
        }));
    }

    private SessionGrant register(GoogleIdentity identity, String issuance, SessionService.ReplacementContext context) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        long userId = credentials.register(identity.email(), null, identity.name(), now);
        identities.saveAndFlush(new com.yms.auth.entity.GoogleIdentity(userId, identity.issuer(), identity.subject(),
                now));
        tokens.consumeAddress(identity.email());
        return sessions.issue(issuance, context, userId, GOOGLE);
    }

    private Redirect connect(String cookie, LinkReady ready) {
        try {
            return writes.execute(status -> {
                User user = entities.find(User.class, ready.userId(), LockModeType.PESSIMISTIC_WRITE);
                sessions.requireEmailLinkSession(cookie, ready.userId(), ready.sessionContext());
                GoogleIdentity identity = ready.identity();
                if (user == null || !user.getEmail().equals(identity.email())) {
                    return Redirect.LINK_FAILED;
                }
                Optional<com.yms.auth.entity.GoogleIdentity> connected = find(identity);
                if (connected.isPresent()) {
                    return connected.get().getUserId() == ready.userId() ? Redirect.LINKED : Redirect.LINK_FAILED;
                }
                if (identities.findByUserIdAndIssuer(ready.userId(), identity.issuer()).isPresent()) {
                    return Redirect.LINK_FAILED;
                }
                identities.saveAndFlush(new com.yms.auth.entity.GoogleIdentity(ready.userId(), identity.issuer(),
                        identity.subject(), clock.instant().truncatedTo(ChronoUnit.SECONDS)));
                return Redirect.LINKED;
            });
        } catch (ApiException | DataAccessException failure) {
            return Redirect.LINK_FAILED;
        }
    }

    private LoginDisposition classifyLogin(GoogleIdentity identity) {
        if (find(identity).isPresent()) {
            return LoginDisposition.COMPLETE;
        }
        if (identity.email().isEmpty()) {
            return LoginDisposition.INVALID;
        }
        return identity.ownsEmail() && users.existsByEmail(identity.email())
                ? LoginDisposition.LINK_REQUIRED : LoginDisposition.COMPLETE;
    }

    private AuthAttemptResult<Verification> verifyLink(String token, BrowserProof proof) {
        try {
            return AuthAttemptResult.accepted(tokens.require(token, proof));
        } catch (ApiException failure) {
            if (failure.code() == ApiErrorCode.INVALID_SIGNUP_TOKEN) {
                return AuthAttemptResult.rejected();
            }
            throw failure;
        }
    }

    private Optional<com.yms.auth.entity.GoogleIdentity> find(GoogleIdentity identity) {
        return identities.findByIssuerAndSubject(identity.issuer(), identity.subject());
    }

    private void requireUnusedEmail(String email) {
        if (users.existsByEmail(email)) {
            throw new ApiException(ApiErrorCode.GOOGLE_LINK_REQUIRED);
        }
    }

    private static boolean hasConstraint(DataIntegrityViolationException failure, String... supported) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                String constraint = violation.getConstraintName();
                for (String expected : supported) {
                    if (constraint.equals(expected) || constraint.endsWith("." + expected)) {
                        return true;
                    }
                }
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static void requireEncoded(String token, int bytes) {
        if (OpaqueTokens.decodeOrNull(token, bytes) == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 브라우저에 공개하는 정해진 상대 경로입니다. */
    public enum Redirect {
        COMPLETE("/?google=complete"),
        LINK_REQUIRED("/?google=link_required"),
        LOGIN_CANCELLED("/?google=cancelled"),
        LOGIN_FAILED("/?google=failed"),
        LINKED("/profile-setup?google=linked"),
        LINK_CANCELLED("/profile-setup?google=link_cancelled"),
        LINK_FAILED("/profile-setup?google=link_failed");

        private final String path;

        Redirect(String path) {
            this.path = path;
        }

        /** 인증 코드나 사용자 정보를 포함하지 않는 화면 이동 경로를 반환합니다. */
        public String path() {
            return path;
        }
    }

    /** OAuth 완료 시 서버 세션 발급 여부를 나타냅니다. */
    public sealed interface Completion permits SignedIn, MailRequired {
    }

    /** 새로 발급한 서버 세션을 전달합니다. */
    public record SignedIn(SessionGrant session) implements Completion {
    }

    /** 이메일 확인에 사용할 브라우저 비밀값을 전달합니다. */
    public record MailRequired(BrowserCookie cookie) implements Completion {
    }
}
