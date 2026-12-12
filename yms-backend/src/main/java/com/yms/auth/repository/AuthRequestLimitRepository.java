package com.yms.auth.repository;

import com.yms.auth.entity.AuthRequestLimit;
import com.yms.auth.entity.AuthRequestLimitId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Persists authentication and mail limit windows. */
public interface AuthRequestLimitRepository extends JpaRepository<AuthRequestLimit, AuthRequestLimitId> {

    /** Inserts a first bucket or obtains the exclusive lock of an existing bucket. */
    @Modifying
    // MySQL's atomic upsert avoids a race between first insert and pessimistic lock acquisition.
    @Query(value = """
            INSERT INTO auth_request_limits (scope, key_hash, event_times, expires_at)
            VALUES (:scope, :keyHash, JSON_ARRAY(), UTC_TIMESTAMP(3))
            ON DUPLICATE KEY UPDATE expires_at = expires_at
            """, nativeQuery = true)
    void lockOrCreate(@Param("scope") String scope, @Param("keyHash") byte[] keyHash);

    /** Returns the database clock rounded to the millisecond precision used by limit windows. */
    // MySQL must supply UTC consistently to all app processes sharing the same limit table.
    @Query(value = "SELECT CAST(UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000 AS UNSIGNED)", nativeQuery = true)
    long currentEpochMillis();

    /** Returns only the keys of a bounded batch of potential cleanup candidates. */
    @Query("SELECT bucket.id FROM AuthRequestLimit bucket WHERE bucket.expiresAt <= :now ORDER BY bucket.expiresAt")
    List<AuthRequestLimitId> expiredIds(@Param("now") Instant now, Pageable pageable);

    /** Locks one cleanup candidate without creating it if it is already gone. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT bucket FROM AuthRequestLimit bucket WHERE bucket.id = :id")
    Optional<AuthRequestLimit> findLocked(@Param("id") AuthRequestLimitId id);
}
