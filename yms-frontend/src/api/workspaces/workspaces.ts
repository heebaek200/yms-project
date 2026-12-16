import type { AuthUser } from '../../types/auth';
import type { WorkspaceSummary } from '../../types/workspace';
import { activateMockWorkspaceMember, findActiveWorkspaceMemberByUserId } from './members';
import { waitForMembershipReplay } from './workspaceReplay';
import type {
    ApiResponse,
    ApiSuccessResponse
} from '../types';

export type WorkspaceListResponse =
    ApiSuccessResponse<WorkspaceSummary[]>;

export type CreateWorkspaceRequest = {
    name: string;
    description?: string;
};

export type CreateWorkspaceResponse = ApiResponse<WorkspaceSummary>;

// 실제 API 연동 전까지 생성·초대·탈퇴 결과를 현재 탭 생명주기 동안 유지합니다.
// 페이지 새로고침 시 Member·Project Mock과 ID 발급값을 포함한 전체 초기 상태가 함께 복구됩니다.
type StoredWorkspace = Omit<WorkspaceSummary, 'myRole'>;

const mockWorkspaces: StoredWorkspace[] = [
    {
        workspaceId: 1,
        name: 'YMS Media Team',
        activeProjectCount: 8
    },
    {
        workspaceId: 2,
        name: 'Sample Creator Team',
        activeProjectCount: 3
    },
    {
        workspaceId: 7,
        name: 'Game Channel Studio',
        activeProjectCount: 4
    }
];

let nextWorkspaceId = Math.max(...mockWorkspaces.map(workspace => workspace.workspaceId)) + 1;

/**
 * 로그인 사용자가 ACTIVE MEMBER로 참여 중인 Workspace 목록을 조회합니다.
 * 실제 연동 시 GET /api/workspaces 요청으로 교체할 Mock 함수입니다.
 * 호출부가 Mock 저장소를 직접 변경하지 못하도록 각 항목을 복사해 반환합니다.
 */
export async function getWorkspaces(userId: number): Promise<WorkspaceListResponse> {
    await new Promise(resolve => setTimeout(resolve, 200));
    await waitForMembershipReplay(userId);

    return {
        success: true,
        data: mockWorkspaces.flatMap(workspace => {
            const member = findActiveWorkspaceMemberByUserId(workspace.workspaceId, userId);
            return member ? [{ ...workspace, myRole: member.workspaceRole }] : [];
        })
    };
}

/**
 * 새 Workspace를 생성하고 생성 사용자를 OWNER로 등록한 요약 정보를 반환합니다.
 * 이름은 trim 후 1~100자, 선택 설명은 최대 500자로 현재 DB 설계와 맞춥니다.
 * 실제 연동 시 POST /api/workspaces 요청으로 교체할 Mock 함수입니다.
 */
export async function createWorkspace(
    request: CreateWorkspaceRequest,
    owner: AuthUser
): Promise<CreateWorkspaceResponse> {
    await new Promise(resolve => setTimeout(resolve, 350));

    const name = request.name.trim();
    const description = request.description?.trim() ?? '';

    if (!name || name.length > 100) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값 검증에 실패했습니다.',
            errors: [{
                field: 'name',
                value: request.name,
                reason: '제작팀 이름은 1자 이상 100자 이하로 입력해 주세요.'
            }]
        };
    }

    if (description.length > 500) {
        return {
            success: false,
            errorCode: 'INVALID_INPUT_VALUE',
            message: '입력값 검증에 실패했습니다.',
            errors: [{
                field: 'description',
                value: request.description ?? null,
                reason: '설명은 500자 이하로 입력해 주세요.'
            }]
        };
    }

    const workspace: StoredWorkspace = {
        workspaceId: nextWorkspaceId,
        name,
        activeProjectCount: 0
    };

    const membership = activateMockWorkspaceMember(workspace.workspaceId, owner, 'OWNER');
    if (!membership.success) return membership;
    nextWorkspaceId += 1;
    mockWorkspaces.push(workspace);

    return {
        success: true,
        message: '새 제작팀을 만들었습니다.',
        data: { ...workspace, myRole: membership.data.workspaceRole }
    };
}
