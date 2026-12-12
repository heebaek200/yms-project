package com.yms.integration.mail;

/** Delivers plain-text application messages once the caller's reservation is committed. */
public interface MailGateway {

    /** Attempts delivery once without returning a token or address in an exception message. */
    void deliver(String recipient, String subject, String body);
}
