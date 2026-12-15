import type { BlockerFunction } from 'react-router';
import { isConfirmedNavigation } from './unsavedChangesGuard';

/**
 * 프로젝트 생성·수정 폼의 이력 이동과 제작팀 전환에 같은 이탈 기준을 적용합니다.
 * 저장 요청을 보낸 뒤에는 변경이 없는 수정 폼도 응답이 올 때까지 폐기할 수 없습니다.
 */
export function createProjectFormGuard({ dirty, saving }: { dirty: boolean; saving: boolean }) {
    if (!dirty && !saving) return null;

    const shouldBlock: BlockerFunction = ({ currentLocation, nextLocation }) => {
        if (saving) return true;
        return !isConfirmedNavigation()
            && (currentLocation.pathname !== nextLocation.pathname || currentLocation.search !== nextLocation.search);
    };

    const confirmDeparture = () => !saving && window.confirm('저장하지 않은 변경사항이 있습니다. 변경사항을 버리고 이동할까요?');
    return { shouldBlock, confirmDeparture };
}
