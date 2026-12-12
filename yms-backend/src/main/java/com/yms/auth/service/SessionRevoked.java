package com.yms.auth.service;

/** 세션 저장이 커밋된 뒤 해당 연결을 종료하기 위한 내부 이벤트다. */
public record SessionRevoked(long sessionId) {
}
