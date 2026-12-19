import { deleteWorkspaceProject, primaryCandidates } from '../api/rest/projects';
import type { ApiResponse } from '../api/types';
import type { ProjectDetailResponse } from '../types/project';

/** 삭제할 화면이 유지되는 동안에만 성과 이전을 확인하고 삭제 결과를 반환한다. */
export async function deleteViewedProject(detail: ProjectDetailResponse, manager: boolean, isCurrent: () => boolean):
    Promise<ApiResponse<{ projectId: number }> | undefined> {
    const primaryProjectReassignments: Array<{ videoContentId: number; newPrimaryProjectId: number }> = [];
    for (const content of detail.videoContents.filter(item => item.primaryProjectId === detail.projectId)) {
        if (content.connectedProjectCount <= 1) continue;
        const options = await primaryCandidates(detail, content.videoContentId, manager);
        if (!isCurrent()) return;
        if (!options.success) return options;
        const candidates = options.data;
        if (candidates.length === 1) {
            if (!window.confirm(`${content.title} 콘텐츠의 성과 집계 프로젝트를 #${candidates[0]}로 이전하고 삭제할까요?`)) return;
            primaryProjectReassignments.push({ videoContentId: content.videoContentId, newPrimaryProjectId: candidates[0] });
        } else if (candidates.length > 1) {
            const selected = Number(window.prompt(`${content.title} 콘텐츠의 새 성과 집계 프로젝트 ID를 입력해 주세요.\n선택 가능: ${candidates.join(', ')}`, String(candidates[0])));
            if (!candidates.includes(selected)) {
                return { success: false, errorCode: 'INVALID_INPUT_VALUE', errors: null,
                    message: '연결된 프로젝트 중에서 새 성과 집계 프로젝트를 선택해 주세요.' };
            }
            primaryProjectReassignments.push({ videoContentId: content.videoContentId, newPrimaryProjectId: selected });
        }
    }
    if (!window.confirm('프로젝트를 삭제할까요? 비용·수익·정산과 콘텐츠·YouTube 동영상 이력은 유지됩니다.')) return;
    if (!isCurrent()) return;
    const response = await deleteWorkspaceProject(detail.projectId, detail.version, primaryProjectReassignments);
    if (!isCurrent()) return;
    return response;
}
