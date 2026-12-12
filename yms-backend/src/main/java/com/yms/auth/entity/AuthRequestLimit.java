package com.yms.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Stores the event history of a single locked rate bucket. */
@Entity
@Table(name = "auth_request_limits")
public class AuthRequestLimit {

    @EmbeddedId
    private AuthRequestLimitId id;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "event_times", nullable = false)
    private List<Long> eventTimes;

    @Column(name = "expires_at", nullable = false, columnDefinition = "DATETIME(3)")
    private Instant expiresAt;

    protected AuthRequestLimit() {
    }

    /** Returns the stable identifier of this bucket. */
    public AuthRequestLimitId id() {
        return id;
    }

    /** Returns the times in the open-left, closed-right window at the supplied instant. */
    public List<Long> activeEvents(Instant now) {
        long cutoff = now.minus(id.scope().window()).toEpochMilli();
        long latest = now.toEpochMilli();
        return eventTimes.stream().filter(time -> time > cutoff && time <= latest).toList();
    }

    /** Records a new event and preserves multiple independent events in the same millisecond. */
    public void record(Instant now) {
        List<Long> updated = new ArrayList<>(activeEvents(now));
        updated.add(now.toEpochMilli());
        eventTimes = updated;
        expiresAt = now.plus(id.scope().window());
    }

    /** Returns whether this bucket may be deleted after checking the expiration under a row lock. */
    public boolean expiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
