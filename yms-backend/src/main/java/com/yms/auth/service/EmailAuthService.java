package com.yms.auth.service;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.service.AuthRateLimitService.AuthAttemptResult;
import com.yms.auth.service.SessionService.ReplacementContext;
import com.yms.auth.service.SignupTokenService.Verification;
import com.yms.user.service.UserCredentialsService;
import com.yms.user.service.UserCredentialsService.PasswordAccount;
import com.yms.user.service.UserLookupService;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** 이메일 가입과 비밀번호 로그인을 공통 메일·제한·세션 정책으로 처리합니다. */
@Service
public class EmailAuthService {
    private static final String METHOD = "EMAIL_PASSWORD";
    private static final int SECRET_BYTES = 32;
    private static final int PASSWORD_MAX_UTF8 = 72;
    private static final int SIGNUP_PASSWORD_MIN = 6;

    private final SignupMailService mail;
    private final SignupTokenService tokens;
    private final AuthRateLimitService limits;
    private final SessionService sessions;
    private final SessionIssuanceService issuances;
    private final UserCredentialsService credentials;
    private final UserLookupService users;
    private final PasswordEncoder passwords;
    private final TransactionTemplate registration;
    private final Clock clock;
    private final String dummyHash;

    /** 공통 인증 서비스와 가입 쓰기 트랜잭션에 필요한 의존성을 받습니다. */
    public EmailAuthService(SignupMailService mail, SignupTokenService tokens, AuthRateLimitService limits,
            SessionService sessions, SessionIssuanceService issuances, UserCredentialsService credentials,
            UserLookupService users,
            PasswordEncoder passwords, PlatformTransactionManager transactions, Clock clock) {
        this.mail = mail;
        this.tokens = tokens;
        this.limits = limits;
        this.sessions = sessions;
        this.issuances = issuances;
        this.credentials = credentials;
        this.users = users;
        this.passwords = passwords;
        this.clock = clock;
        this.registration = new TransactionTemplate(transactions);
        this.registration.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.dummyHash = passwords.encode(OpaqueTokens.encode(OpaqueTokens.randomBytes(SECRET_BYTES)));
    }

    /** 가입 여부를 노출하지 않고 소유 확인 메일 요청을 접수합니다. */
    public void requestSignup(String email, Long invitationId, InetAddress source) {
        try {
            mail.acceptEmail(normalizeEmail(email), source, invitationId);
        } catch (DataAccessException | TransactionException failure) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /**
     * 링크를 확인해 계정 생성, 같은 주소의 링크 소비와 세션 발급을 함께 커밋합니다.
     *
     * @param token 메일 확인 토큰
     * @param name 표시할 사용자 이름
     * @param password 사용자가 지정한 비밀번호
     * @param issuanceToken 브라우저에서 준비한 발급 시도 토큰
     * @param previousCookie 브라우저의 이전 세션 쿠키
     * @param source 요청 출처 IP
     * @return 새 계정의 세션 및 액세스 토큰
     */
    public SessionGrant confirmSignup(String token, String name, String password, String issuanceToken,
            String previousCookie, InetAddress source) {
        validatePassword(password, SIGNUP_PASSWORD_MIN);
        requireCanonicalToken(token);
        issuances.verifyOpen(issuanceToken);
        ReplacementContext replacement = sessions.captureReplacement(previousCookie);
        Verification checked = limits.evaluateSignupConfirmation(source, () -> verifyPendingSignup(token));

        // 해싱은 발급 시도와 가입 링크를 잠그기 전에 끝냅니다.
        String passwordHash = passwords.encode(password);
        try {
            return Objects.requireNonNull(registration.execute(status -> createAccount(
                    checked.normalizedEmail(), token, name, passwordHash, issuanceToken, replacement)));
        } catch (ApiException failure) {
            if (failure.code() != ApiErrorCode.INVALID_SIGNUP_TOKEN) {
                throw failure;
            }
            // 읽기 검사와 쓰기 잠금 사이에 다른 요청이 링크를 소비했을 수 있습니다.
            return limits.evaluateSignupConfirmation(source, AuthAttemptResult::rejected);
        } catch (DataIntegrityViolationException failure) {
            if (!users.existsByEmail(checked.normalizedEmail())) {
                throw failure;
            }
            return limits.evaluateSignupConfirmation(source, AuthAttemptResult::rejected);
        }
    }

    /**
     * 동일한 응답과 BCrypt 경로로 자격을 검증하고 확인된 사용자에게 세션을 발급합니다.
     *
     * @param email 사용자 계정 이메일
     * @param password 사용자 비밀번호 원문
     * @param issuanceToken 브라우저에서 준비한 발급 시도 토큰
     * @param previousCookie 브라우저의 이전 세션 쿠키
     * @param source 요청 출처 IP
     * @return 로그인한 사용자의 새 세션 및 액세스 토큰
     */
    public SessionGrant login(String email, String password, String issuanceToken, String previousCookie,
            InetAddress source) {
        String normalizedEmail = normalizeEmail(email);
        validatePassword(password, 0);
        issuances.verifyOpen(issuanceToken);
        ReplacementContext replacement = sessions.captureReplacement(previousCookie);
        long userId = limits.evaluateLogin(normalizedEmail, source, () -> verifyPassword(normalizedEmail, password));
        return sessions.issue(issuanceToken, replacement, userId, METHOD);
    }

    private AuthAttemptResult<Verification> verifyPendingSignup(String token) {
        try {
            Verification verification = tokens.require(token, null);
            return users.existsByEmail(verification.normalizedEmail())
                    ? AuthAttemptResult.rejected() : AuthAttemptResult.accepted(verification);
        } catch (ApiException failure) {
            if (failure.code() != ApiErrorCode.INVALID_SIGNUP_TOKEN) {
                throw failure;
            }
            return AuthAttemptResult.rejected();
        }
    }

    private SessionGrant createAccount(String email, String token, String name, String passwordHash,
            String issuanceToken, ReplacementContext replacement) {
        sessions.requireOpenIssuance(issuanceToken);
        // 같은 주소의 서로 다른 링크를 잠그기 전에 가입 경쟁을 하나로 직렬화합니다.
        limits.lockSignupAddress(email);
        Verification current = tokens.lock(token, null);
        if (!email.equals(current.normalizedEmail()) || users.existsByEmail(email)) {
            throw new ApiException(ApiErrorCode.INVALID_SIGNUP_TOKEN);
        }
        long userId = credentials.register(email, passwordHash, name, clock.instant().truncatedTo(ChronoUnit.SECONDS));
        tokens.consumeAddress(email);
        return sessions.issue(issuanceToken, replacement, userId, METHOD);
    }

    private AuthAttemptResult<Long> verifyPassword(String email, String password) {
        PasswordAccount account = credentials.findPasswordAccount(email).orElse(null);
        String storedHash = account == null ? null : account.passwordHash();
        boolean match = passwords.matches(password, storedHash == null ? dummyHash : storedHash);
        return match && storedHash != null ? AuthAttemptResult.accepted(account.userId()) : AuthAttemptResult.rejected();
    }

    private static void requireCanonicalToken(String value) {
        if (OpaqueTokens.decodeOrNull(value, SECRET_BYTES) == null) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static String normalizeEmail(String value) {
        String normalized = value.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > 255) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
        return normalized;
    }

    private static void validatePassword(String value, int minimumCharacters) {
        if (value.codePointCount(0, value.length()) < minimumCharacters
                || value.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_UTF8) {
            throw new ApiException(ApiErrorCode.INVALID_INPUT_VALUE);
        }
    }
}
