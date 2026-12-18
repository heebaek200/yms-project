package com.yms.integration.mail;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class SmtpMailGatewayTest {

    @Test
    void sendsOneMessageWithPlainTextThenHtmlAndPreservesTheFullFragment() throws Exception {
        String link = "https://yms.example/signup/confirm#token=" + "a".repeat(43);
        String html = "<a href=\"" + link + "\">가입 계속하기</a>";
        MimeMessage message = roundTrip("YMS 가입 이메일 확인", "가입 확인\n" + link, html);

        assertThat(message.getSubject()).isEqualTo("YMS 가입 이메일 확인");
        assertThat(message.isMimeType("multipart/alternative")).isTrue();
        MimeMultipart parts = (MimeMultipart) message.getContent();
        assertThat(parts.getCount()).isEqualTo(2);
        assertThat(parts.getBodyPart(0).isMimeType("text/plain")).isTrue();
        assertThat((String) parts.getBodyPart(0).getContent()).contains("가입 확인", link);
        assertThat(parts.getBodyPart(1).isMimeType("text/html")).isTrue();
        assertThat(parts.getBodyPart(1).getContent()).isEqualTo(html);
    }

    @Test
    void keepsTextOnlyMessagesAsPlainText() throws Exception {
        String text = "제작팀: <Studio>";
        MimeMessage message = roundTrip("YMS 제작팀 초대", text, null);
        assertThat(message.isMimeType("text/plain")).isTrue();
        assertThat(message.getContent()).isEqualTo(text);
    }

    private MimeMessage roundTrip(String subject, String text, String html) throws Exception {
        Session session = Session.getInstance(new Properties());
        MimeMessage message = new MimeMessage(session);
        SmtpMailGateway.prepare(message, "sender@example.test", "user@example.test", subject, text, html);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        message.writeTo(bytes);
        return new MimeMessage(session, new ByteArrayInputStream(bytes.toByteArray()));
    }
}
