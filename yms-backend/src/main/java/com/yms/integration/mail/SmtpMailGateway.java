package com.yms.integration.mail;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import java.util.Locale;
import java.util.Properties;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/** Sends application email through the configured TLS-only SMTP connection. */
@Component
@Profile("!test")
public class SmtpMailGateway implements MailGateway {

    private final JavaMailSenderImpl sender;
    private final String from;

    /** Loads the SMTP identity and enforces the selected TLS transport. */
    public SmtpMailGateway(Environment settings) {
        String mode = settings.getProperty("YMS_MAIL_TLS_MODE", "STARTTLS").toUpperCase(Locale.ROOT);
        if (!"STARTTLS".equals(mode) && !"SMTPS".equals(mode)) {
            throw new IllegalStateException("YMS_MAIL_TLS_MODE must be STARTTLS or SMTPS");
        }
        boolean smtps = "SMTPS".equals(mode);
        String protocol = smtps ? "smtps" : "smtp";
        String prefix = "mail." + protocol + ".";
        Properties properties = new Properties();
        properties.setProperty(prefix + "auth", "true");
        properties.setProperty(prefix + "ssl.checkserveridentity", "true");
        properties.setProperty(prefix + "connectiontimeout", "5000");
        properties.setProperty(prefix + "timeout", "5000");
        properties.setProperty(prefix + "writetimeout", "5000");
        if (smtps) {
            properties.setProperty(prefix + "ssl.enable", "true");
        } else {
            properties.setProperty(prefix + "starttls.enable", "true");
            properties.setProperty(prefix + "starttls.required", "true");
        }
        sender = new JavaMailSenderImpl();
        sender.setProtocol(protocol);
        sender.setHost(settings.getProperty("SPRING_MAIL_HOST", ""));
        sender.setPort(settings.getProperty("SPRING_MAIL_PORT", Integer.class, smtps ? 465 : 587));
        sender.setUsername(settings.getProperty("SPRING_MAIL_USERNAME", ""));
        sender.setPassword(settings.getProperty("SPRING_MAIL_PASSWORD", ""));
        sender.setDefaultEncoding("UTF-8");
        sender.setJavaMailProperties(properties);
        from = settings.getProperty("YMS_MAIL_FROM", "");
    }

    /** Sends a plain text email without logging the link or the SMTP response. */
    @Override
    public void deliver(String recipient, String subject, String body) {
        if (sender.getHost().isBlank() || sender.getUsername().isBlank() || sender.getPassword().isBlank()
                || from.isBlank()) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        try {
            sender.send(message);
        } catch (MailException exception) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
