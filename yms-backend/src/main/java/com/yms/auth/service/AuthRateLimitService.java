package com.yms.auth.service;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import com.yms.auth.entity.AuthLimitScope;
import com.yms.auth.entity.AuthRequestLimit;
import com.yms.auth.entity.AuthRequestLimitId;
import com.yms.auth.repository.AuthRequestLimitRepository;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Serializes admission, credential failures and SMTP budget reservations in MySQL. */
@Service
public class AuthRateLimitService {

    private static final String HMAC = "HmacSHA256";
    private final AuthRequestLimitRepository repository;
    private final TransactionTemplate limitsTransaction;
    private final SecretKeySpec secret;

    /** Creates the limiter using the stable environment-specific HMAC key. */
    public AuthRateLimitService(AuthRequestLimitRepository repository, PlatformTransactionManager manager,
                                Environment environment, @Value("${AUTH_RATE_LIMIT_HMAC_KEY:}") String key) {
        this.repository = repository;
        limitsTransaction = new TransactionTemplate(manager);
        limitsTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        limitsTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        if (key.isBlank() && environment.acceptsProfiles(Profiles.of("test"))) {
            key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(key);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("AUTH_RATE_LIMIT_HMAC_KEY must be padded Base64 containing 32 bytes");
        }
        if (keyBytes.length != 32 || !Base64.getEncoder().encodeToString(keyBytes).equals(key)) {
            throw new IllegalStateException("AUTH_RATE_LIMIT_HMAC_KEY must be padded Base64 containing 32 bytes");
        }
        secret = new SecretKeySpec(keyBytes, HMAC);
    }

    /** Records an issuance preparation in the same transaction that creates the issuance row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveSessionIssuance(InetAddress address) {
        reserve(List.of(key(AuthLimitScope.SESSION_ISSUANCE_IP, sourceBytes(address, true))));
    }

    /** Reserves all signup limits and a shared SMTP slot in the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveSignupMail(String normalizedEmail, InetAddress address) {
        reserve(List.of(key(AuthLimitScope.SIGNUP_EMAIL, text(normalizedEmail)),
                key(AuthLimitScope.SIGNUP_MAIL_IP, sourceBytes(address, true)),
                key(AuthLimitScope.SIGNUP_MAIL_DAILY), key(AuthLimitScope.SMTP_MAIL_DAILY)));
    }

    /** 가입 주소의 동시 계정 생성과 토큰 소비를 직렬화하고 메일 한도는 차감하지 않습니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockSignupAddress(String normalizedEmail) {
        AuthRequestLimitId id = key(AuthLimitScope.SIGNUP_EMAIL, text(normalizedEmail));
        repository.lockOrCreate(id.scope().name(), id.keyHash());
    }

    /** Reserves one SMTP slot with the invitation in its already active transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveWorkspaceInvitation() {
        reserve(List.of(key(AuthLimitScope.SMTP_MAIL_DAILY)));
    }

    /** Evaluates a read-only credential check and commits a failure before returning its API error. */
    public <T> T evaluateLogin(String normalizedEmail, InetAddress address, Supplier<AuthAttemptResult<T>> check) {
        byte[] ip = sourceBytes(address, false);
        return evaluate(List.of(key(AuthLimitScope.LOGIN_IP, ip),
                key(AuthLimitScope.LOGIN_EMAIL_IP, text(normalizedEmail), ip)), check, ApiErrorCode.INVALID_CREDENTIALS);
    }

    /** Evaluates a read-only confirmation check using the shared signup-failure window. */
    public <T> T evaluateSignupConfirmation(InetAddress address, Supplier<AuthAttemptResult<T>> check) {
        return evaluate(List.of(key(AuthLimitScope.SIGNUP_CONFIRM_IP, sourceBytes(address, false))),
                check, ApiErrorCode.INVALID_SIGNUP_TOKEN);
    }

    /** Removes at most 500 expired buckets, rechecking each candidate in its own transaction. */
    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void expireBuckets() {
        List<AuthRequestLimitId> candidates = repository.expiredIds(databaseNow(), PageRequest.of(0, 500));
        for (AuthRequestLimitId id : candidates) {
            limitsTransaction.executeWithoutResult(status -> repository.findLocked(id)
                    .filter(bucket -> bucket.expiredAt(databaseNow()))
                    .ifPresent(repository::delete));
        }
    }

    private <T> T evaluate(List<AuthRequestLimitId> keys, Supplier<AuthAttemptResult<T>> check, ApiErrorCode failure) {
        AuthAttemptResult<T> result = Objects.requireNonNull(limitsTransaction.execute(status -> {
            List<AuthRequestLimit> buckets = lock(keys);
            checkAllowed(buckets, databaseNow());
            AuthAttemptResult<T> outcome = Objects.requireNonNull(check.get());
            if (outcome.failed()) {
                Instant failedAt = databaseNow();
                buckets.forEach(bucket -> bucket.record(failedAt));
            }
            return outcome;
        }));
        if (result.failed()) {
            throw new ApiException(failure);
        }
        return result.value();
    }

    private void reserve(List<AuthRequestLimitId> keys) {
        List<AuthRequestLimit> buckets = lock(keys);
        Instant now = databaseNow();
        checkAllowed(buckets, now);
        buckets.forEach(bucket -> bucket.record(now));
    }

    private List<AuthRequestLimit> lock(List<AuthRequestLimitId> keys) {
        for (AuthRequestLimitId id : keys) {
            repository.lockOrCreate(id.scope().name(), id.keyHash());
        }
        return keys.stream().map(id -> repository.findById(id).orElseThrow()).toList();
    }

    private void checkAllowed(List<AuthRequestLimit> buckets, Instant now) {
        Instant retryAt = now;
        for (AuthRequestLimit bucket : buckets) {
            AuthLimitScope scope = bucket.id().scope();
            List<Long> events = bucket.activeEvents(now);
            if (events.size() >= scope.capacity()) {
                Instant availableAt = Instant.ofEpochMilli(events.get(events.size() - scope.capacity()))
                        .plus(scope.window());
                if (availableAt.isAfter(retryAt)) {
                    retryAt = availableAt;
                }
            }
        }
        if (retryAt.isAfter(now)) {
            throw new ApiException(ApiErrorCode.AUTH_RATE_LIMITED, Duration.between(now, retryAt));
        }
    }

    private Instant databaseNow() {
        return Instant.ofEpochMilli(repository.currentEpochMillis());
    }

    private AuthRequestLimitId key(AuthLimitScope scope, byte[]... components) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(secret);
            add(mac, text(scope.name()));
            for (byte[] component : components) {
                add(mac, component);
            }
            return new AuthRequestLimitId(scope, mac.doFinal());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Cannot initialize HMAC-SHA-256", exception);
        }
    }

    private static void add(Mac mac, byte[] value) {
        mac.update(ByteBuffer.allocate(Short.BYTES).putShort((short) value.length).array());
        mac.update(value);
    }

    private static byte[] text(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sourceBytes(InetAddress address, boolean prefix) {
        byte[] bytes = address.getAddress();
        if (bytes.length == 16 && Arrays.equals(bytes, 0, 12,
                new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1}, 0, 12)) {
            return Arrays.copyOfRange(bytes, 12, 16);
        }
        if (bytes.length == 16 && prefix) {
            Arrays.fill(bytes, 8, 16, (byte) 0);
        }
        return bytes;
    }

    /** Captures a read-only authentication verdict without rolling back its failure record. */
    public record AuthAttemptResult<T>(boolean failed, T value) {

        /** Returns a successful verdict containing the result of the check. */
        public static <T> AuthAttemptResult<T> accepted(T value) {
            return new AuthAttemptResult<>(false, Objects.requireNonNull(value));
        }

        /** Returns a failure verdict that the limiter must record. */
        public static <T> AuthAttemptResult<T> rejected() {
            return new AuthAttemptResult<>(true, null);
        }
    }
}
