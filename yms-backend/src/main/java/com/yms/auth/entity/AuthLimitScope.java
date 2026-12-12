package com.yms.auth.entity;

import java.time.Duration;

/** Defines the frequency and window of each authentication or SMTP limit. */
public enum AuthLimitScope {
    SIGNUP_EMAIL(1, Duration.ofMinutes(1)),
    SIGNUP_MAIL_IP(10, Duration.ofHours(1)),
    SIGNUP_MAIL_DAILY(60, Duration.ofDays(1)),
    SMTP_MAIL_DAILY(200, Duration.ofDays(1)),
    LOGIN_IP(30, Duration.ofMinutes(15)),
    LOGIN_EMAIL_IP(5, Duration.ofMinutes(15)),
    SIGNUP_CONFIRM_IP(30, Duration.ofMinutes(15)),
    SESSION_ISSUANCE_IP(30, Duration.ofMinutes(1));

    private final int capacity;
    private final Duration window;

    AuthLimitScope(int capacity, Duration window) {
        this.capacity = capacity;
        this.window = window;
    }

    /** Returns the maximum number of events in this scope's window. */
    public int capacity() {
        return capacity;
    }

    /** Returns the duration measured from the database clock. */
    public Duration window() {
        return window;
    }
}
