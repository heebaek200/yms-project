import type { ProjectStatus } from '../../types/projectGroup';
import type { ApiFailureResponse, ApiResponse } from '../types';
import { readProjects } from '../projects/projectStore';
import { readStoredProjectTasks } from '../projects/projectTaskStore';
import {
    findActiveWorkspaceMemberByUserId,
    readWorkspaceMembers
} from '../workspaces/members';

export type DashboardOperationsData = {
    statusDistribution: {
        status: ProjectStatus;
        count: number;
    }[];
    projectProgress: {
        projectId: number;
        title: string;
        status: ProjectStatus;
        completedTaskCount: number;
        totalTaskCount: number;
        progressPercent: number | null;
    }[];
    workerLoad: {
        workspaceMemberId: number;
        name: string;
        assignedTaskCount: number;
        inProgressTaskCount: number;
    }[];
};

export type DashboardOperationsMockScenario =
    | 'SUCCESS'
    | 'SERVER_ERROR';

const PROJECT_STATUS_ORDER: readonly ProjectStatus[] = [
    'PLANNING',
    'EDITING',
    'REVIEW',
    'UPLOADED',
    'CANCELLED'
];

let mockScenario: DashboardOperationsMockScenario = 'SUCCESS';

/** Dashboard 운영 현황 Mock의 정상·서버 오류 시나리오를 수동 검증용으로 변경합니다. */
export function setDashboardOperationsMockScenario(
    scenario: DashboardOperationsMockScenario
) {
    mockScenario = scenario;
}

/** 공통 실패 Envelope를 만들어 실제 Dashboard API의 오류 코드를 보존합니다. */
function fail(errorCode: string, message: string): ApiFailureResponse {
    return {
        success: false,
        errorCode,
        message,
        errors: null
    };
}

/** 경로와 인증 세션, 대상 제작팀의 실제 ACTIVE 관리자 멤버십을 순서대로 검증합니다. */
function permissionFailure(
    workspaceId: number,
    userId: number
): ApiFailureResponse | null {
    if (!Number.isSafeInteger(userId) || userId <= 0) {
        return fail(
            'UNAUTHORIZED_SESSION',
            '로그인 정보가 만료되었습니다. 다시 로그인해 주세요.'
        );
    }

    // 실제 서버도 인증 필터를 통과한 뒤 PathVariable 검증을 수행합니다.
    if (!Number.isSafeInteger(workspaceId) || workspaceId <= 0) {
        return fail(
            'INVALID_INPUT_VALUE',
            '입력값 검증에 실패했습니다.'
        );
    }

    const member = findActiveWorkspaceMemberByUserId(workspaceId, userId);
    if (!member) {
        return fail(
            'FORBIDDEN_WORKSPACE_ACCESS',
            '현재 제작팀에 접근할 권한이 없습니다.'
        );
    }

    if (member.workspaceRole !== 'OWNER' && member.workspaceRole !== 'ADMIN') {
        return fail(
            'FORBIDDEN_WORKSPACE_ADMIN',
            '제작팀 관리자만 운영 현황을 조회할 수 있습니다.'
        );
    }

    return null;
}

/** 현재 저장소의 Project·Task·Member 복사본 한 세트에서 운영 지표를 계산합니다. */
function buildDashboardOperations(workspaceId: number): DashboardOperationsData {
    const projects = readProjects()
        .filter(project => (
            project.workspaceId === workspaceId
            && project.archivedAt === null
        ))
        .sort((left, right) => {
            const updatedAtOrder = Date.parse(right.updatedAt) - Date.parse(left.updatedAt);
            return updatedAtOrder || right.projectId - left.projectId;
        });
    const projectIds = new Set(projects.map(project => project.projectId));
    const tasks = readStoredProjectTasks(workspaceId).filter(task => (
        task.deletedAt === null
        && projectIds.has(task.projectId)
    ));
    const members = new Map(
        readWorkspaceMembers(workspaceId).map(member => [
            member.workspaceMemberId,
            member
        ])
    );
    const taskCounts = new Map(projects.map(project => [
        project.projectId,
        { completed: 0, total: 0 }
    ]));
    const workerCounts = new Map<number, {
        assigned: number;
        inProgress: number;
    }>();

    for (const task of tasks) {
        const projectCount = taskCounts.get(task.projectId);
        if (projectCount) {
            projectCount.total += 1;
            if (task.status === 'COMPLETED') projectCount.completed += 1;
        }

        if (task.status === 'COMPLETED'
            || !members.has(task.assigneeWorkspaceMemberId)) {
            continue;
        }

        const workerCount = workerCounts.get(task.assigneeWorkspaceMemberId)
            ?? { assigned: 0, inProgress: 0 };
        workerCount.assigned += 1;
        if (task.status === 'PROGRESS') workerCount.inProgress += 1;
        workerCounts.set(task.assigneeWorkspaceMemberId, workerCount);
    }

    const statusCounts = new Map<ProjectStatus, number>(
        PROJECT_STATUS_ORDER.map(status => [status, 0])
    );
    projects.forEach(project => {
        statusCounts.set(
            project.status,
            (statusCounts.get(project.status) ?? 0) + 1
        );
    });

    return {
        statusDistribution: PROJECT_STATUS_ORDER.map(status => ({
            status,
            count: statusCounts.get(status) ?? 0
        })),
        projectProgress: projects.map(project => {
            const counts = taskCounts.get(project.projectId)
                ?? { completed: 0, total: 0 };
            return {
                projectId: project.projectId,
                title: project.title,
                status: project.status,
                completedTaskCount: counts.completed,
                totalTaskCount: counts.total,
                progressPercent: counts.total === 0
                    ? null
                    // 정수 비율을 먼저 1/100% 단위로 HALF_UP해 Java 집계와 일치시킵니다.
                    : Math.round((counts.completed * 10_000) / counts.total) / 100
            };
        }),
        workerLoad: [...workerCounts.entries()]
            .map(([workspaceMemberId, counts]) => ({
                workspaceMemberId,
                name: members.get(workspaceMemberId)!.name,
                assignedTaskCount: counts.assigned,
                inProgressTaskCount: counts.inProgress
            }))
            .sort((left, right) => (
                right.assignedTaskCount - left.assignedTaskCount
                || left.workspaceMemberId - right.workspaceMemberId
            ))
    };
}

/** 현재 제작팀 OWNER·ADMIN에게 Project 진척률과 작업자별 업무량을 반환합니다. */
export async function getDashboardOperations(
    workspaceId: number,
    userId: number
): Promise<ApiResponse<DashboardOperationsData>> {
    await new Promise(resolve => setTimeout(resolve, 220));

    const denied = permissionFailure(workspaceId, userId);
    if (denied) return denied;

    if (mockScenario === 'SERVER_ERROR') {
        return fail(
            'INTERNAL_SERVER_ERROR',
            '운영 현황을 불러오는 중 오류가 발생했습니다.'
        );
    }

    return {
        success: true,
        data: buildDashboardOperations(workspaceId)
    };
}
