import type * as Groups from '../projectGroups/projectGroups';
import type { ProjectGroupProject, ProjectGroupSummary } from '../../types/projectGroup';
import { allPages, result, send, workspace } from './request';

const path = (id: number) => workspace(id) + '/project-groups';

/** 선택 당시 각 프로젝트 버전을 일괄 연결 요청에 함께 전달한다. */
export function selection(projectIds: number[], options: ProjectGroupProject[]) {
    return { projectIds, expectedProjectVersions: projectIds.map(projectId => ({
        projectId, expectedVersion: options.find(item => item.projectId === projectId)?.version
    })) };
}

export const getWorkspaceProjectGroups: typeof Groups.getWorkspaceProjectGroups = (id, _user, params) =>
    result(() => allPages<ProjectGroupSummary>(path(id), params));
export const getWorkspaceProjectGroup: typeof Groups.getWorkspaceProjectGroup = (id, _user, group) =>
    send(path(id) + '/' + group);
export const getUngroupedProjects = (id: number, _user: number) =>
    result(() => allPages<ProjectGroupProject>(workspace(id) + '/projects', { view: 'ALL', group: 'UNGROUPED' }));
export const createWorkspaceProjectGroup: typeof Groups.createWorkspaceProjectGroup = (id, _user, body) =>
    send(path(id), 'POST', body);
export const updateWorkspaceProjectGroup: typeof Groups.updateWorkspaceProjectGroup =
    (id, _user, group, { name, description, startDate, endDate, status }) =>
        send(path(id) + '/' + group, 'PATCH', { name, description, startDate: startDate || null, endDate: endDate || null, status });
export const deleteWorkspaceProjectGroup: typeof Groups.deleteWorkspaceProjectGroup = (id, _user, group) =>
    send(path(id) + '/' + group, 'DELETE');
export const addProjectsToProjectGroup: typeof Groups.addProjectsToProjectGroup = (id, _user, group, body) =>
    send(path(id) + '/' + group + '/projects', 'POST', body);
export const removeProjectFromProjectGroup = (id: number, _user: number, group: number, project: number, expectedVersion?: number) =>
    send<import('../../types/projectGroup').ProjectGroupDetail>(
        path(id) + '/' + group + '/projects/' + project, 'DELETE', undefined, { expectedVersion });
