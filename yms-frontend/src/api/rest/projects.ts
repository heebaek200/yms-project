import type * as Projects from '../projects/projects';
import type * as Members from '../projects/projectMembers';
import type * as Tasks from '../projects/projectTasks';
import type { ProjectDetailResponse, ProjectMemberItem, ProjectMemberListData } from '../../types/project';
import type { ProjectTaskListPage, SaveProjectTaskRequest } from '../../types/projectTask';
import type { ApiResponse } from '../types';
import { send, workspace } from './request';

export type { SaveProjectRequest } from '../projects/projects';
export type { ProjectTaskRequestContext } from '../projects/projectTasks';
export type { ProjectMemberRequestContext } from '../projects/projectMembers';

type Detail = {
    projectInfo: Omit<ProjectDetailResponse, 'members' | 'videoContents' | 'statusHistory' | 'status' | 'videoType' | 'isParticipant'> & {
        projectStatus: ProjectDetailResponse['status'];
        defaultVideoType: ProjectDetailResponse['videoType'];
    };
    projectMembers: ProjectMemberItem[];
    statusHistory: ProjectDetailResponse['statusHistory'];
    videoContents: ProjectDetailResponse['videoContents'];
};
const path = (id: number) => '/projects/' + id;

/** 프로젝트 단건 경로에는 제작팀 ID가 없으므로 현재 팀과 일치할 때만 상세를 사용한다. */
async function detail(workspaceId: number, userId: number, url: string, method = 'GET', body?: object):
    Promise<ApiResponse<ProjectDetailResponse>> {
    const response = await send<Detail>(url, method, body);
    if (!response.success) return { ...response, errors: response.errors?.map(error =>
        error.field === 'defaultVideoType' ? { ...error, field: 'videoType' } : error) ?? null };
    const { projectInfo, projectMembers, statusHistory, videoContents } = response.data;
    if (projectInfo.workspaceId !== workspaceId) return {
        success: false, errorCode: 'PROJECT_NOT_FOUND', message: '현재 제작팀의 프로젝트가 아닙니다.', errors: null
    };
    return { ...response, data: {
        ...projectInfo, videoType: projectInfo.defaultVideoType, status: projectInfo.projectStatus,
        members: projectMembers, isParticipant: projectMembers.some(item => item.userId === userId && item.active),
        statusHistory, videoContents
    } };
}

export type GroupOption = { projectGroupId: number; name: string };
export const getProjectGroupOptions = (id: number) =>
    send<{ projectGroups: GroupOption[] }>(workspace(id) + '/projects/filter-options');
export const getWorkspaceProjects: typeof Projects.getWorkspaceProjects = (id, query) =>
    send(workspace(id) + '/projects', 'GET', undefined, { ...query, view: query.view?.toUpperCase(), size: 6 });
export const getWorkspaceProject: typeof Projects.getWorkspaceProject = (id, project, context) =>
    detail(id, context.userId, path(project));

/** 선택하지 않은 일정은 null로 보내고 화면 전용 필드를 제외한다. */
function fields({ title, channelId, projectGroupId, content, videoType, status, dueDate, plannedUploadDate }: Projects.SaveProjectRequest) {
    return { title, channelId, projectGroupId, content, defaultVideoType: videoType, status,
        dueDate: dueDate || null, plannedUploadDate: plannedUploadDate || null };
}
export const createWorkspaceProject: typeof Projects.createWorkspaceProject = (id, body, context) =>
    detail(id, context.userId, workspace(id) + '/projects', 'POST', fields(body));
export const updateWorkspaceProject = (id: number, project: number, body: Projects.SaveProjectRequest,
    context: { userId: number }, expectedVersion?: number) =>
    detail(id, context.userId, path(project), 'PATCH', { ...fields(body), expectedVersion });
export const updateWorkspaceProjectStatus = (id: number, project: number, status: ProjectDetailResponse['status'],
    context: { userId: number }, expectedVersion?: number) =>
    detail(id, context.userId, path(project), 'PATCH', { status, expectedVersion });
export const setWorkspaceProjectArchived = (id: number, project: number, archive: boolean,
    context: { userId: number }, expectedVersion?: number) =>
    detail(id, context.userId, path(project) + '/archive', archive ? 'POST' : 'DELETE', { expectedVersion });
export const deleteWorkspaceProject = (project: number, expectedVersion: number | undefined,
    primaryProjectReassignments: Projects.DeleteProjectRequest['primaryProjectReassignments']) =>
    send<{ projectId: number }>(path(project), 'DELETE', { expectedVersion, primaryProjectReassignments });

/** 직접 진입한 참여자 화면에서도 프로젝트의 소속을 먼저 검증한다. */
export const getProjectMembers: typeof Members.getProjectMembers = async (id, project, context) => {
    const owner = await getWorkspaceProject(id, project, context);
    if (!owner.success) return owner;
    return send(path(project) + '/members');
};
export const getProjectMemberCandidates: typeof Members.getProjectMemberCandidates = (_id, project) =>
    send(path(project) + '/member-candidates');
export const addProjectMembers: typeof Members.addProjectMembers = (_id, project, body) =>
    send(path(project) + '/members', 'POST', body);
export const updateProjectMemberPermission: typeof Members.updateProjectMemberPermission =
    (_id, project, member, permissionLevel) => send(path(project) + '/members/' + member, 'PATCH', { permissionLevel });
export const removeProjectMember: typeof Members.removeProjectMember = (_id, project, member) =>
    send(path(project) + '/members/' + member, 'DELETE');
export const transferProjectOwnership = (project: number, newOwnerProjectMemberId: number, expectedVersion?: number) =>
    send<ProjectMemberListData>(path(project) + '/transfer-owner', 'POST', { newOwnerProjectMemberId, expectedVersion });
export const getProjectMemberHistories: typeof Members.getProjectMemberHistories = (_id, project, member) =>
    send(path(project) + '/members/' + member + '/histories');

/** 화면과 URL은 1부터, 작업 API만 0부터 페이지를 센다. */
export const getProjectTasks: typeof Tasks.getProjectTasks = async (_id, project, query) => {
    const response = await send<ProjectTaskListPage>(path(project) + '/tasks', 'GET', undefined,
        { ...query, page: (query.page ?? 1) - 1 });
    return response.success ? { ...response, data: { ...response.data, page: response.data.page + 1 } } : response;
};
export const getProjectTask: typeof Tasks.getProjectTask = (_id, project, task) =>
    send(path(project) + '/tasks/' + task);

/** 폼 내부 ID와 표시용 상태는 작업 본문에 포함하지 않는다. */
function taskFields({ taskTypeId, assigneeProjectMemberId, content, startDate, endDate, workerAmount }: SaveProjectTaskRequest) {
    return { taskTypeId, assigneeProjectMemberId, content, startDate: startDate || null, endDate: endDate || null, workerAmount };
}
export const createProjectTask: typeof Tasks.createProjectTask = (_id, project, body) =>
    send(path(project) + '/tasks', 'POST', taskFields(body));
export const updateProjectTask: typeof Tasks.updateProjectTask = (_id, project, task, body) =>
    send(path(project) + '/tasks/' + task, 'PATCH', { ...taskFields(body), expectedVersion: body.expectedVersion });
export const changeProjectTaskStatus: typeof Tasks.changeProjectTaskStatus = (_id, project, task, body) =>
    send(path(project) + '/tasks/' + task + '/status', 'PATCH', body);
export const deleteProjectTask: typeof Tasks.deleteProjectTask = (_id, project, task, body) =>
    send(path(project) + '/tasks/' + task, 'DELETE', body);
export const restoreProjectTask: typeof Tasks.restoreProjectTask = (_id, project, task, body) =>
    send(path(project) + '/tasks/' + task + '/restore', 'POST', body);
export const getProjectTaskHistories: typeof Tasks.getProjectTaskHistories = (_id, project, task) =>
    send(path(project) + '/tasks/' + task + '/histories');
