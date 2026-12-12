package com.yms.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Identifies a rate bucket without storing a raw email address or network address. */
@Embeddable
public class AuthRequestLimitId implements Serializable {

    @Column(name = "scope", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    private AuthLimitScope scope;

    @Column(name = "key_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] keyHash;

    protected AuthRequestLimitId() {
    }

    /** Creates the identifier for the supplied scope and HMAC hash. */
    public AuthRequestLimitId(AuthLimitScope scope, byte[] keyHash) {
        this.scope = scope;
        this.keyHash = keyHash.clone();
    }

    /** Returns the scope represented by the key. */
    public AuthLimitScope scope() {
        return scope;
    }

    /** Returns a copy of the key hash. */
    public byte[] keyHash() {
        return keyHash.clone();
    }

    /** Compares both components by value. */
    @Override
    public boolean equals(Object other) {
        return other instanceof AuthRequestLimitId id && scope == id.scope && Arrays.equals(keyHash, id.keyHash);
    }

    /** Returns a hash consistent with the composite identifier's value equality. */
    @Override
    public int hashCode() {
        return Objects.hash(scope, Arrays.hashCode(keyHash));
    }
}
