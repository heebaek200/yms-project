package com.yms.auth.service;

import org.springframework.web.util.HtmlUtils;

/** 가입 확인 주소의 토큰 조각을 유지하면서 두 형식에 동일한 링크를 제공합니다. */
final class SignupMailContent {

    private SignupMailContent() {
    }

    /** 텍스트 전용 앱에서도 주소 전체를 독립된 줄에서 복사할 수 있습니다. */
    static String text(String link) {
        return """
                YMS 가입 이메일 확인

                아래 링크를 열고 가입을 완료해 주세요. 발급 후 30분 동안 한 번만 사용할 수 있습니다.
                링크를 다른 사람과 공유하지 마세요. 가입을 신청하지 않았다면 이 메일을 무시해 주세요.

                """ + link;
    }

    /** 외부 이미지나 스크립트 없이 메일 앱에서 바로 열 수 있는 버튼과 복사용 링크를 표시합니다. */
    static String html(String link) {
        return """
                <!doctype html>
                <html lang="ko">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>YMS 가입 이메일 확인</title>
                </head>
                <body style="margin:0;background:#faf8f3;color:#191816;font:15px/1.6 Arial,'Malgun Gothic',sans-serif">
                  <div style="padding:24px 12px">
                    <div style="max-width:520px;margin:0 auto;background:#fff;border:1px solid #dedad0;border-radius:12px">
                      <div style="padding:28px 24px">
                        <div style="font-size:22px;font-weight:900;letter-spacing:-1px">
                          <span style="background:#cf002a;color:#fff;font-size:14px;padding:3px 9px;border-radius:6px;vertical-align:3px">&#9654;</span> YMS
                        </div>
                        <h1 style="margin:24px 0 12px;font-size:22px;line-height:1.4;word-break:keep-all">이메일 주소를 확인해 주세요</h1>
                        <p style="margin:0;word-break:keep-all">아래 버튼을 눌러 YMS 가입을 계속하세요.<br>
                          링크는 발급 후 <strong>30분 동안 한 번만</strong> 사용할 수 있습니다.</p>
                        <p style="margin:24px 0">
                          <a href="{{link}}" style="display:inline-block;background:#cf002a;color:#fff;text-decoration:none;padding:12px 24px;border-radius:6px;font-weight:bold">가입 계속하기</a>
                        </p>
                        <div style="border-top:1px solid #dedad0;padding-top:18px;font-size:13px;color:#615e58">
                          버튼이 열리지 않으면 아래 주소를 복사해 브라우저에 붙여 넣으세요.
                          <p style="margin:8px 0 18px;word-break:break-all"><a href="{{link}}" style="color:#615e58;text-decoration:underline;word-break:break-all">{{link}}</a></p>
                          링크를 다른 사람과 공유하지 마세요.<br>가입을 신청하지 않았다면 이 메일을 무시해 주세요.
                        </div>
                      </div>
                    </div>
                  </div>
                </body>
                </html>
                """.replace("{{link}}", HtmlUtils.htmlEscape(link, "UTF-8"));
    }
}
