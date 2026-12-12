package com.yms._core.realtime;

/** 업무 트랜잭션이 커밋되면 무효화할 채팅 토픽 구독 범위를 지정한다. */
public record ChatAccessLost(Long userId, Long workspaceId, Long projectId) {

    /** 커밋된 변경이 적용되는 제작팀 또는 프로젝트 범위만 허용한다. */
    public ChatAccessLost {
        if ((workspaceId == null) == (projectId == null) || (userId != null && userId <= 0)
                || (workspaceId != null && workspaceId <= 0)
                || (projectId != null && projectId <= 0)) {
            throw new IllegalArgumentException("A valid chat subscription revocation scope is required");
        }
    }

    /** 한 사용자의 프로젝트 참여가 종료되는 트랜잭션에 사용한다. */
    public static ChatAccessLost projectParticipation(long userId, long projectId) {
        return new ChatAccessLost(userId, null, projectId);
    }

    /** 한 사용자의 제작팀 접근이 종료되는 트랜잭션에 사용한다. */
    public static ChatAccessLost workspaceAccess(long userId, long workspaceId) {
        return new ChatAccessLost(userId, workspaceId, null);
    }

    /** 제작팀 삭제로 모든 멤버의 기존 프로젝트 접근이 종료되는 트랜잭션에 사용한다. */
    public static ChatAccessLost workspaceDeleted(long workspaceId) {
        return new ChatAccessLost(null, workspaceId, null);
    }

    /** 프로젝트가 논리 삭제되는 트랜잭션에 사용한다. */
    public static ChatAccessLost projectDeleted(long projectId) {
        return new ChatAccessLost(null, null, projectId);
    }

    boolean matches(long subscriber, StompClientSessions.Subscription subscription) {
        return subscription.projectId() != null && (userId == null || userId == subscriber)
                && (workspaceId == null || workspaceId.equals(subscription.workspaceId()))
                && (projectId == null || projectId.equals(subscription.projectId()));
    }
}
