import { getWorkspaceProject, type ProjectTaskRequestContext } from '../api/rest/projects';
import { projectAccessEvent } from '../api/rest/request';
import type { ProjectDetailResponse } from '../types/project';

/** 새 포커스 요청 또는 화면 이탈 이후 도착한 이전 응답은 무시한다. */
export function watchAccess<T>(load: () => Promise<T>, apply: (value: T) => void, warn: (failed: boolean) => void, retryEvent: string) {
    let revision = 0;
    const refresh = async () => {
        const request = ++revision;
        try {
            const next = await load();
            if (request !== revision) return;
            apply(next);
            warn(false);
        } catch {
            if (request === revision) warn(true);
        }
    };
    window.addEventListener('focus', refresh);
    window.addEventListener(retryEvent, refresh);
    return () => {
        revision++;
        window.removeEventListener('focus', refresh);
        window.removeEventListener(retryEvent, refresh);
    };
}

export const retryProjectAccess = 'yms:retry-project-access';

/** 제작팀 역할이 같아도 프로젝트 참여 권한이 달라지면 금액·이력과 편집창을 함께 폐기한다. */
export function watchProjectAccess(project: ProjectDetailResponse, context: ProjectTaskRequestContext,
    warn: (failed: boolean) => void) {
    const member = (detail: ProjectDetailResponse) => detail.members.find(row => row.active && row.userId === context.userId);
    const previous = member(project);
    return watchAccess(async () => {
        const response = await getWorkspaceProject(project.workspaceId, project.projectId, context);
        if (!response.success) throw new Error(response.message);
        return response.data;
    }, next => {
        const current = member(next);
        if (previous?.permission !== current?.permission || previous?.isOwner !== current?.isOwner
            || Boolean(project.archivedAt) !== Boolean(next.archivedAt)) {
            window.dispatchEvent(new CustomEvent(projectAccessEvent, { detail: { id: project.projectId, denied: false } }));
        }
    }, warn, retryProjectAccess);
}
