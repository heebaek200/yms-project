package com.yms.auth.repository;

import com.yms.auth.entity.SignupToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Provides lookup and one-use operations for email verification tokens. */
public interface SignupTokenRepository extends JpaRepository<SignupToken, Long> {

    /** Finds the token by its SHA-256 digest for a read-only verification. */
    Optional<SignupToken> findByTokenHash(byte[] hash);

    /** Locks the token during validation in the same transaction that creates the account. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT token FROM SignupToken token WHERE token.tokenHash = :hash")
    Optional<SignupToken> findLockedByHash(@Param("hash") byte[] hash);

    /** Invalidates all links for an email after its account has been created. */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM SignupToken token WHERE token.email = :email")
    void removeForEmail(@Param("email") String email);

    /** Deletes tokens whose expiry has passed. */
    @Modifying
    @Query("DELETE FROM SignupToken token WHERE token.expiresAt <= :now")
    void removeExpired(@Param("now") Instant now);
}
