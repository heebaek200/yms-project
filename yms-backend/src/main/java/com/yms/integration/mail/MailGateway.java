package com.yms.integration.mail;

/** 발송 예약이 커밋된 뒤 수신자에게 메일 한 통을 전달합니다. */
public interface MailGateway {

    /** 일반 텍스트만 필요한 메일은 HTML을 만들지 않습니다. */
    default void deliver(String recipient, String subject, String body) {
        deliver(recipient, subject, body, null);
    }

    /** HTML이 있으면 같은 메일에 대체 본문으로 담고 예외에 주소나 링크를 노출하지 않습니다. */
    void deliver(String recipient, String subject, String body, String html);
}
