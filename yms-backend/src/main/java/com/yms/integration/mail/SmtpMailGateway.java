package com.yms.integration.mail;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.util.Locale;
import java.util.Properties;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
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

    /** SMTP 응답과 가입 링크를 로그에 남기지 않고 한 번만 발송합니다. */
    @Override
    public void deliver(String recipient, String subject, String body, String html) {
        if (sender.getHost().isBlank() || sender.getUsername().isBlank() || sender.getPassword().isBlank()
                || from.isBlank()) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
        try {
            sender.send(message -> prepare(message, from, recipient, subject, body, html));
        } catch (MailException exception) {
            throw new ApiException(ApiErrorCode.SERVICE_UNAVAILABLE);
        }
    }

    /** 수신 앱이 지원하는 마지막 형식을 선택할 수 있도록 텍스트 뒤에 HTML을 배치합니다. */
    static void prepare(MimeMessage message, String from, String recipient, String subject, String body, String html)
            throws MessagingException {
        MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
        helper.setFrom(from);
        helper.setTo(recipient);
        helper.setSubject(subject);
        if (html == null) {
            helper.setText(body);
            return;
        }
        MimeMultipart alternatives = new MimeMultipart("alternative");
        MimeBodyPart plain = new MimeBodyPart();
        plain.setText(body, "UTF-8");
        alternatives.addBodyPart(plain);
        MimeBodyPart rich = new MimeBodyPart();
        rich.setText(html, "UTF-8", "html");
        alternatives.addBodyPart(rich);
        message.setContent(alternatives);
    }
}
