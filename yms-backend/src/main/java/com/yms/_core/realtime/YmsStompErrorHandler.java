package com.yms._core.realtime;

import com.yms._core.error.ApiErrorCode;
import com.yms._core.error.ApiException;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;
import tools.jackson.databind.json.JsonMapper;

/** 거부된 프레임의 STOMP ERROR를 기술 정보가 없는 JSON으로 작성한다. */
@Component
public class YmsStompErrorHandler extends StompSubProtocolErrorHandler {
    private final JsonMapper mapper;

    /** REST와 같은 JSON 매퍼를 사용한다. */
    public YmsStompErrorHandler(JsonMapper mapper) {
        this.mapper = mapper;
    }

    /** 인증·동의·형식 오류를 ERROR 프레임으로 반환해 연결을 종료한다. */
    @Override
    public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> client, Throwable exception) {
        ApiErrorCode code = ApiErrorCode.INVALID_INPUT_VALUE;
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ApiException failure) {
                code = failure.code();
                break;
            }
        }
        return errorFrame(null, code);
    }

    Message<byte[]> errorFrame(String sessionId, ApiErrorCode code) {
        StompHeaderAccessor access = StompHeaderAccessor.create(StompCommand.ERROR);
        access.setSessionId(sessionId);
        access.setMessage(code.message());
        access.setContentType(MimeTypeUtils.APPLICATION_JSON);
        ErrorBody body = new ErrorBody(code.name(), code.message());
        return MessageBuilder.createMessage(mapper.writeValueAsBytes(body), access.getMessageHeaders());
    }

    private record ErrorBody(String errorCode, String message) {
    }
}
