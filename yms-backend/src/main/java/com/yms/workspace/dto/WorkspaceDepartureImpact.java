package com.yms.workspace.dto;

import java.util.List;

/** 멤버 접근 종료 전 겪는 차단 조건과 파생 영향을 요약합니다. */
public record WorkspaceDepartureImpact(long workspaceMemberId, boolean isLastActiveOwner,
                                       List<OwnedProject> ownedProjects, long activeProjectParticipationCount,
                                       long incompleteAssignedTaskCount) {

    /** 소유권 이전이 필요한 프로젝트와 가능한 참여자 수입니다. */
    public record OwnedProject(long projectId, String title, String status, boolean archived,
                               long transferableMemberCount) {
    }
}
