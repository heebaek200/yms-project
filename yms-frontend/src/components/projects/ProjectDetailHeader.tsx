import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { useLocation } from 'react-router';
import ChatConversation from '../../chat/ChatConversation';
import { useChatRoom, useChatSession } from '../../chat/chatContext';
import type { ChatSession } from '../../chat/chatSession';
import { shouldFocusNotificationTarget } from '../../navigation/notificationNavigationHistory';
import { projectListDestination } from '../../navigation/projectListHistory';
import type { ProjectStatus } from '../../types/projectGroup';
import { PROJECT_STATUS_LABELS } from '../../projectStatuses';
import ProjectAreaTabs from '../project-groups/ProjectAreaTabs';
import ResourceNavigationLink from '../common/ResourceNavigationLink';
import ProjectDetailTabs from './ProjectDetailTabs';
import './ProjectDetailHeader.css';

type ProjectDetailHeaderProps = {
    projectId: number;
    title: string;
    channelName: string;
    ownerName: string;
    status: ProjectStatus;
    children: ReactNode;
};

/** 모든 Project 하위 탭에서 목록 복귀·기본 정보·상태·탭을 같은 위치에 표시합니다. */
function ProjectDetailHeader({ projectId, title, channelName, ownerName, status, children }: ProjectDetailHeaderProps) {
    const location = useLocation();
    const session = useChatSession();
    const [openRoom, setOpenRoom] = useState<{ session: ChatSession; projectId: number } | null>(null);
    const trigger = useRef<HTMLButtonElement>(null);
    const heading = useRef<HTMLHeadingElement>(null);
    const isOpen = Boolean(session && openRoom?.session === session && openRoom.projectId === projectId);
    const closeChat = () => {
        setOpenRoom(null);
        // 모바일에서 숨겨졌던 탭이 복원된 뒤 버튼으로 돌아갑니다.
        window.requestAnimationFrame(() => trigger.current?.focus());
    };
    const closeDeniedChat = () => {
        const focused = document.activeElement;
        // 접근 권한 확인 중 대화 입력창이 먼저 사라질 수 있습니다.
        if (focused === document.body || focused === trigger.current || document.getElementById(`project-chat-${projectId}`)?.contains(focused)) {
            window.requestAnimationFrame(() => heading.current?.focus());
        }
        setOpenRoom(null);
    };

    /** Project 자체를 가리킨 알림 이동은 로드된 상세 제목으로 포커스를 전달합니다. */
    useEffect(() => {
        if (
            location.pathname !== `/projects/${projectId}`
            || !shouldFocusNotificationTarget(location.state)
        ) return;

        const frame = window.requestAnimationFrame(() => {
            heading.current?.focus({ preventScroll: true });
            heading.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
        });
        return () => window.cancelAnimationFrame(frame);
    }, [location.key, location.pathname, location.state, projectId]);

    return <>
        <ProjectAreaTabs />
        <div className="project-detail-shell__back">
            <ResourceNavigationLink {...projectListDestination(location.state)} label="프로젝트 목록" variant="back" />
        </div>
        <header className="project-detail-shell__header">
            <div>
                <p className="project-detail-shell__eyebrow">PROJECT</p>
                <h1 data-modal-detail ref={heading} tabIndex={-1}>{title}</h1>
                <p>{channelName} · 소유자 {ownerName}</p>
            </div>
            <div className="project-detail-shell__actions">
                <span className={`project-status project-status--${status.toLowerCase()}`}>{PROJECT_STATUS_LABELS[status]}</span>
                {session && <ProjectChatTrigger session={session} projectId={projectId} open={isOpen} trigger={trigger} onAccessLost={closeDeniedChat} onToggle={() => {
                    if (isOpen) closeChat();
                    else setOpenRoom({ session, projectId });
                }} />}
            </div>
        </header>
        <ProjectDetailTabs projectId={projectId} />
        <div className={`project-chat-layout${isOpen ? ' project-chat-layout--open' : ''}`}>
            <div className="project-chat-layout__body">{children}</div>
            {isOpen && session && <ChatConversation key={projectId} session={session} projectId={projectId} onClose={closeChat} />}
        </div>
    </>;
}

/** 실제 프로젝트 참여가 확인된 사용자에게만 채팅 진입점을 제공합니다. */
function ProjectChatTrigger({ session, projectId, open, trigger, onAccessLost, onToggle }: {
    session: ChatSession;
    projectId: number;
    open: boolean;
    trigger: React.RefObject<HTMLButtonElement | null>;
    onAccessLost: () => void;
    onToggle: () => void;
}) {
    const state = useChatRoom(session, projectId);
    useEffect(() => { void session.refreshRoom(projectId); }, [projectId, session]);
    useLayoutEffect(() => {
        if (open && state.access === 'denied') onAccessLost();
    }, [onAccessLost, open, state.access]);

    if (state.access !== 'allowed' && !open) {
        return state.roomError ? <button type="button" className="project-button" onClick={() => void session.refreshRoom(projectId)}>채팅 상태 다시 확인</button> : null;
    }

    return <button ref={trigger} type="button" className="project-button" aria-expanded={open}
        aria-controls={open ? `project-chat-${projectId}` : undefined} onClick={onToggle}>
        채팅
        {state.access === 'allowed' && (state.room?.unreadCount ?? 0) > 0 &&
            <span className="chat-conversation__badge" aria-label={`읽지 않은 메시지 ${state.room?.unreadCount}개`}>{state.room?.unreadCount}</span>}
    </button>;
}

export default ProjectDetailHeader;
