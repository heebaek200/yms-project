package com.yms.workspace.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class InvitationMailContentTest {

    private static final String LINK = "https://yms.example/workspaces?invitationId=42";
    private static final Instant EXPIRY = Instant.parse("2026-12-24T15:30:05Z");

    @Test
    void bothFormatsShowTheSameTeamKoreanDeadlineAndInvitationLink() {
        InvitationMailContent content = new InvitationMailContent("YMS Studio", EXPIRY, LINK);
        for (String body : new String[] { content.text(), content.html() }) {
            assertThat(body).contains("YMS Studio", "2026년 12월 25일 00:30:05 (한국 시간)",
                    "초대를 받은 이메일 주소", LINK);
        }
        assertThat(content.html()).containsOnlyOnce("제작팀 초대 확인하기</a>")
                .contains(">" + LINK + "</a>")
                .containsSubsequence("href=\"" + LINK + "\"", "href=\"" + LINK + "\"");
        assertThat(content.text()).contains("\n" + LINK + "\n");
    }

    @Test
    void teamNameRemainsTextEvenWithMarkupAndFormatPlaceholders() {
        String name = "A & B <Studio> %3$s";
        InvitationMailContent content = new InvitationMailContent(name, EXPIRY, LINK);
        assertThat(content.html()).contains("A &amp; B &lt;Studio&gt; %3$s").doesNotContain("<Studio>");
        assertThat(content.text()).contains(name);
    }
}
