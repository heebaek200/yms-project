package com.yms.workspace.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.web.util.HtmlUtils;

/** 커밋된 초대 한 건에서 일반 텍스트와 HTML 메일 본문을 만듭니다. */
record InvitationMailContent(String workspaceName, Instant expiresAt, String link) {

    private static final DateTimeFormatter DEADLINE = DateTimeFormatter
            .ofPattern("yyyy년 M월 d일 HH:mm:ss", Locale.KOREAN).withZone(ZoneId.of("Asia/Seoul"));

    /** 일반 텍스트에서도 초대 주소를 한 줄로 복사할 수 있게 합니다. */
    String text() {
        return """
                YMS 제작팀에 초대받았습니다.

                제작팀: %s
                만료: %s (한국 시간)

                아래 링크를 열고 초대를 받은 이메일 주소로 가입해 주세요.
                링크를 열어도 자동으로 참여하지 않습니다.
                %s
                """.formatted(workspaceName, DEADLINE.format(expiresAt), link);
    }

    /** 제작팀 이름과 만료 시각을 강조하고 사용자 입력은 이스케이프해 표시합니다. */
    String html() {
        return """
                <!doctype html>
                <html lang="ko">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>YMS 제작팀 초대</title>
                </head>
                <body style="margin:0;background:#faf8f3;color:#191816;font:15px/1.6 Arial,'Malgun Gothic',sans-serif">
                  <div style="padding:24px 12px">
                    <div style="max-width:520px;margin:0 auto;background:#fff;border:1px solid #dedad0;border-radius:12px">
                      <div style="padding:24px;border-bottom:1px solid #ebe7de;font-size:22px;font-weight:900;letter-spacing:-1px">
                        <span style="background:#cf002a;color:#fff;font-size:14px;padding:3px 9px;border-radius:6px;vertical-align:3px">&#9654;</span> YMS
                      </div>
                      <div style="padding:24px;word-break:keep-all">
                        <h1 style="margin:0 0 18px;font-size:22px;line-height:1.4">제작팀에 초대받았습니다</h1>
                        <div style="background:#faf8f3;border-left:4px solid #cf002a;border-radius:4px;padding:16px">
                          <div style="color:#ba0025;font-size:13px;font-weight:bold">초대한 제작팀</div>
                          <div style="margin:4px 0 8px;font-size:20px;line-height:1.4;font-weight:bold;word-break:break-all;overflow-wrap:anywhere">%1$s</div>
                          <div style="font-size:13px;color:#615e58">만료일 &nbsp;%2$s (한국 시간)</div>
                        </div>
                        <p style="margin:20px 0">아래 버튼을 누르고 <strong>초대를 받은 이메일 주소</strong>로 가입해 주세요.
                          초대를 확인해도 제작팀에 자동으로 참여하지 않습니다.</p>
                        <a href="%3$s" style="display:block;text-align:center;background:#cf002a;color:#fff;text-decoration:none;padding:12px;border-radius:6px;font-weight:bold">제작팀 초대 확인하기</a>
                        <div style="margin-top:22px;font-size:13px;color:#615e58">
                          버튼이 열리지 않으면 아래 주소를 복사해 브라우저에 붙여 넣으세요.
                          <p style="margin:6px 0 0;word-break:break-all"><a href="%3$s" style="color:#615e58;text-decoration:underline;word-break:break-all">%3$s</a></p>
                        </div>
                      </div>
                    </div>
                  </div>
                </body>
                </html>
                """.formatted(HtmlUtils.htmlEscape(workspaceName, "UTF-8"), DEADLINE.format(expiresAt),
                        HtmlUtils.htmlEscape(link, "UTF-8"));
    }
}
