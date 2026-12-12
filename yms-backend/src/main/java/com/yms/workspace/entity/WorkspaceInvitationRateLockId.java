package com.yms.workspace.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;

/** 발신 계정과 수신 이메일별 초대 한도 잠금 키의 복합 식별자입니다. */
@Embeddable
public class WorkspaceInvitationRateLockId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Column(name = "scope", nullable = false, length = 9)
    private String scope;

    @Column(name = "key_hash", nullable = false, columnDefinition = "BINARY(32)")
    private byte[] keyHash;

    /** JPA가 저장된 식별자를 복원할 때 사용합니다. */
    protected WorkspaceInvitationRateLockId() {
    }

    /**
     * 복합 식별자를 구성합니다.
     *
     * @param scope 발신 계정 또는 수신 이메일 구분
     * @param keyHash SENDER는 발신 user_id를 10진수로 표현한 문자열
     */
    public WorkspaceInvitationRateLockId(String scope, byte[] keyHash) {
        this.scope = scope;
        this.keyHash = keyHash.clone();
    }

    /**
     * 발신 계정 또는 수신 이메일 구분 값을 반환합니다.
     *
     * @return 발신 계정 또는 수신 이메일 구분
     */
    public String getScope() {
        return scope;
    }

    /**
     * SENDER는 발신 user_id를 10진수로 표현한 문자열 값을 반환합니다.
     *
     * @return SENDER는 발신 user_id를 10진수로 표현한 문자열
     */
    public byte[] getKeyHash() {
        return keyHash.clone();
    }

    /**
     * 키 값을 기준으로 같은 행의 식별자인지 비교합니다.
     *
     * @param other 비교할 객체
     * @return 키 값이 같으면 true
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof WorkspaceInvitationRateLockId id
                && Objects.equals(scope, id.scope)
                && Arrays.equals(keyHash, id.keyHash);
    }

    /**
     * 키 값을 기반으로 해시 코드를 계산합니다.
     *
     * @return 복합 키의 해시 코드
     */
    @Override
    public int hashCode() {
        return Objects.hash(scope, Arrays.hashCode(keyHash));
    }
}
