package com.yms.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Holds a hashed email verification token and its optional Google browser binding. */
@Entity
@Table(name = "signup_tokens")
public class SignupToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "signup_token_id")
    private Long id;

    @Column(name = "email", nullable = false, length = 255)
    private String email;

    @Column(name = "token_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] tokenHash;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME")
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, columnDefinition = "DATETIME")
    private Instant expiresAt;

    @Column(name = "google_issuer", length = 64)
    private String googleIssuer;

    @Column(name = "google_subject", length = 255)
    private String googleSubject;

    @Column(name = "google_browser_hash", columnDefinition = "BINARY(32)")
    private byte[] googleBrowserHash;

    @Column(name = "google_auth_revision", columnDefinition = "BINARY(16)")
    private byte[] googleAuthRevision;

    @Column(name = "google_name", length = 50)
    private String googleName;

    protected SignupToken() {
    }

    /** Builds a regular email signup token. */
    public static SignupToken email(String email, byte[] hash, Instant createdAt, Instant expiresAt) {
        SignupToken token = new SignupToken();
        token.email = email;
        token.tokenHash = hash.clone();
        token.createdAt = createdAt;
        token.expiresAt = expiresAt;
        return token;
    }

    /** Builds a signup token tied to the original Google account, cookie and browser revision. */
    public static SignupToken google(String email, byte[] hash, Instant createdAt, Instant expiresAt,
                                     String issuer, String subject, byte[] browserHash, byte[] revision, String name) {
        SignupToken token = email(email, hash, createdAt, expiresAt);
        token.googleIssuer = issuer;
        token.googleSubject = subject;
        token.googleBrowserHash = browserHash.clone();
        token.googleAuthRevision = revision.clone();
        token.googleName = name;
        return token;
    }

    /** Returns the address verified by the token. */
    public String email() {
        return email;
    }

    /** Returns whether this token is reserved for Google external-email signup. */
    public boolean google() {
        return googleSubject != null;
    }

    /** Returns the expiration instant of the token. */
    public Instant expiresAt() {
        return expiresAt;
    }

    /** Returns the normalized issuer of a Google signup token. */
    public String googleIssuer() {
        return googleIssuer;
    }

    /** Returns the case-sensitive subject of a Google signup token. */
    public String googleSubject() {
        return googleSubject;
    }

    /** Returns a copy of the hash of the original browser cookie. */
    public byte[] googleBrowserHash() {
        return googleBrowserHash == null ? null : googleBrowserHash.clone();
    }

    /** Returns a copy of the original browser authentication revision. */
    public byte[] googleAuthRevision() {
        return googleAuthRevision == null ? null : googleAuthRevision.clone();
    }

    /** Returns the proposed display name for new Google accounts. */
    public String googleName() {
        return googleName;
    }
}
