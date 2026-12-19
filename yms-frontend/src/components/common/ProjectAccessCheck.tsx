import { useEffect, useState } from 'react';
import type { ProjectTaskRequestContext } from '../../api/rest/projects';
import type { ProjectDetailResponse } from '../../types/project';
import { retryProjectAccess, watchProjectAccess } from '../../navigation/accessRefresh';
import FeedbackMessage from './FeedbackMessage';

/** 백그라운드 조회 장애 시 현재 화면을 유지하며 재시도를 제공한다. */
export default function ProjectAccessCheck({ project, context }: {
    project: ProjectDetailResponse;
    context: ProjectTaskRequestContext;
}) {
    const [failed, setFailed] = useState(false);
    useEffect(() => watchProjectAccess(project, context, setFailed), [project, context]);
    return failed ? <FeedbackMessage type="error" message="프로젝트 권한을 확인하지 못했습니다."
        onRetry={() => window.dispatchEvent(new Event(retryProjectAccess))} /> : null;
}
