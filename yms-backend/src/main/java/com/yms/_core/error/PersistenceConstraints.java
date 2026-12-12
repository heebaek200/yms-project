package com.yms._core.error;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/** 이름으로 식별할 수 있는 DB 제약 위반만 업무 오류로 변환할 수 있게 한다. */
public final class PersistenceConstraints {
    private PersistenceConstraints() {
    }

    /** 예외의 원인에 전달한 제약 중 하나가 포함되는지 검사한다. */
    public static boolean matches(DataIntegrityViolationException exception, String... constraints) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                String actual = violation.getConstraintName();
                for (String expected : constraints) {
                    if (actual.equals(expected) || actual.endsWith("." + expected)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
