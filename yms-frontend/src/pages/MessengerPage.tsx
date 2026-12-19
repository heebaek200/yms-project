import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { getProjectMembers } from '../api/rest/projects';
import ChatConversation from '../chat/ChatConversation';
import { useChatRoom, useChatSession } from '../chat/chatContext';
import type { ChatSession } from '../chat/chatSession';
import { useAuth } from '../contexts/AuthContext';
import { useWorkspace } from '../hooks/useWorkspace';
import { shouldFocusNotificationTarget } from '../navigation/notificationNavigationHistory';
import './MessengerPage.css';

type RoomPage = { ids: number[]; page: number; size: number; totalCount: number };
const UNAVAILABLE = '이 채팅방을 열 수 없습니다.';
const timeFormat = new Intl.DateTimeFormat('ko-KR', { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });

/** 제작팀 범위가 바뀌면 메신저의 검색과 목록 상태도 새로 시작합니다. */
export default function MessengerPage() {
    const session = useChatSession();
    if (!session) return <p role="status">메신저를 불러오는 중입니다.</p>;
    return <Messenger key={`${session.scope.userId}:${session.scope.workspaceId}:${session.scope.selectionRevision}`} session={session} />;
}

/** URL은 선택한 방을, 현재 화면은 목록 검색과 페이지를 관리합니다. */
function Messenger({ session }: { session: ChatSession }) {
    const location = useLocation();
    const navigate = useNavigate();
    const [params] = useSearchParams();
    const rawSelection = params.get('projectId');
    const requestedId = Number(rawSelection);
    const projectId = rawSelection && /^\d+$/.test(rawSelection) && Number.isSafeInteger(requestedId) && requestedId > 0 ? requestedId : null;
    const selected = useChatRoom(session, projectId ?? 0);
    const closedRoomAccess = useSyncExternalStore(session.subscribe, () => session.getClosedRoomAccessStatus(projectId));
    const [notice, setNotice] = useState('');
    const [input, setInput] = useState('');
    const [composing, setComposing] = useState(false);
    const [query, setQuery] = useState({ keyword: '', page: 1 });
    const [result, setResult] = useState<{ query: typeof query; page?: RoomPage; error?: string }>();
    const [listRetry, setListRetry] = useState(0);
    const listHeading = useRef<HTMLHeadingElement>(null);

    useEffect(() => {
        if (composing) return;
        const keyword = input.trim();
        const timer = window.setTimeout(() => setQuery(current => current.keyword === keyword ? current : { keyword, page: 1 }), 250);
        return () => window.clearTimeout(timer);
    }, [composing, input]);

    useEffect(() => {
        let active = true;
        let pending: number | undefined;
        let page = query.page;
        const load = async () => {
            const response = await session.listRooms({ keyword: query.keyword, page });
            if (!active || !response) return;
            if (response.success) {
                const { items, ...pagination } = response.data;
                page = pagination.page;
                setResult({ query, page: { ...pagination, ids: items.map(item => item.projectId) } });
            } else {
                setResult({ query, error: response.message });
            }
        };
        const stop = session.subscribeRoomChanges(() => {
            window.clearTimeout(pending);
            pending = window.setTimeout(() => void load(), 40);
        });
        void load();
        return () => {
            active = false;
            stop();
            window.clearTimeout(pending);
        };
    }, [listRetry, query, session]);

    useEffect(() => {
        if (rawSelection === null) return;
        if (projectId === null || session.getRoom(projectId).access === 'denied') {
            setNotice(UNAVAILABLE);
            void navigate('/messenger', { replace: true });
        } else {
            setNotice('');
        }
    }, [navigate, projectId, rawSelection, selected.access, session]);

    const current = result?.query === query ? result : undefined;
    const page = current?.page;
    const notificationFocusKey = shouldFocusNotificationTarget(location.state)
        ? location.key
        : undefined;

    return <section className="messenger-page" aria-labelledby="messenger-heading">
        <h1 id="messenger-heading" ref={listHeading} tabIndex={-1}>메신저</h1>
        {notice && <p className="messenger-notice" role="status">{notice}</p>}
        <div className={`messenger-layout${projectId ? ' messenger-layout--selected' : ''}`}>
            <section className="messenger-rooms" aria-label="채팅방 목록">
                <input type="search" aria-label="채팅방 검색" placeholder="프로젝트명 또는 최근 메시지 검색" value={input}
                    onChange={event => setInput(event.target.value)} onCompositionStart={() => setComposing(true)}
                    onCompositionEnd={event => { setInput(event.currentTarget.value); setComposing(false); }} />
                {closedRoomAccess === 'checking' && <p role="status">채팅방 접근 권한을 확인하는 중입니다.</p>}
                {closedRoomAccess === 'failed' && <div className="messenger-rooms__access-error">
                    <p role="status">일부 채팅방의 접근 권한을 확인하지 못했습니다.</p>
                    <button type="button" className="project-button" onClick={() => void session.retryClosedRoomAccess(projectId)}>다시 확인</button>
                </div>}
                {!current && <p role="status">채팅방을 불러오는 중입니다.</p>}
                {current?.error && <div role="alert"><p>{current.error}</p><button className="project-button" type="button" onClick={() => setListRetry(value => value + 1)}>다시 시도</button></div>}
                {page && (page.totalCount ? <ul className="messenger-rooms__list">
                    {page.ids.map(id => <RoomLink key={id} session={session} projectId={id} selected={projectId === id} />)}
                </ul> : <p role="status">{query.keyword ? '검색 결과가 없습니다.' : '참여 중인 채팅방이 없습니다.'}</p>)}
                {page && page.totalCount > page.size && <nav className="messenger-rooms__pagination" aria-label="채팅방 페이지">
                    <button className="project-button" type="button" disabled={page.page === 1} onClick={() => setQuery({ ...query, page: page.page - 1 })}>이전</button>
                    <span>{page.page} / {Math.ceil(page.totalCount / page.size)}</span>
                    <button className="project-button" type="button" disabled={page.page * page.size >= page.totalCount} onClick={() => setQuery({ ...query, page: page.page + 1 })}>다음</button>
                </nav>}
            </section>
            {projectId ? <ChatConversation key={projectId} session={session} projectId={projectId} mode="messenger"
                notificationFocusKey={notificationFocusKey}
                onClose={() => { void navigate('/messenger'); listHeading.current?.focus(); }}
                members={<ChatMembers projectId={projectId} />} /> : <p className="messenger-placeholder">채팅방을 선택해 주세요</p>}
        </div>
    </section>;
}

/** 목록과 열린 대화는 같은 방 요약을 구독합니다. */
function RoomLink({ session, projectId, selected }: { session: ChatSession; projectId: number; selected: boolean }) {
    const { access, room } = useChatRoom(session, projectId);
    if (!room || access === 'checking' || access === 'denied') return null;
    return <li><Link className="messenger-room" to={`/messenger?projectId=${projectId}`} aria-current={selected ? 'page' : undefined}>
        <strong>{room.projectTitle}</strong>
        {room.lastMessageAt && <time dateTime={room.lastMessageAt}>{timeFormat.format(new Date(room.lastMessageAt))}</time>}
        <span className="messenger-room__preview">{room.lastMessage ?? '아직 메시지가 없습니다.'}</span>
        {!!room.unreadCount && <span className="chat-conversation__badge" aria-label={`읽지 않은 메시지 ${room.unreadCount}개`}>{room.unreadCount}</span>}
    </Link></li>;
}

/** 참여자 표시를 펼칠 때 기존 프로젝트 API에서 활성 명단을 조회합니다. */
function ChatMembers({ projectId }: { projectId: number }) {
    const { user } = useAuth();
    const { currentWorkspace } = useWorkspace();
    const [open, setOpen] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const [result, setResult] = useState<{ attempt: number; names?: { id: number; name: string }[]; error?: string }>();
    useEffect(() => {
        if (!open || !user || !currentWorkspace) return;
        let active = true;
        void getProjectMembers(currentWorkspace.workspaceId, projectId, {
            userId: user.userId, userName: user.name, workspaceRole: currentWorkspace.myRole
        }).then(response => {
            if (!active) return;
            if (response.success) {
                setResult({ attempt, names: response.data.activeMembers.filter(member => member.workspaceMemberStatus === 'ACTIVE')
                    .map(member => ({ id: member.projectMemberId, name: member.name })) });
            } else setResult({ attempt, error: response.message });
        });
        return () => { active = false; };
    }, [attempt, currentWorkspace, open, projectId, user]);

    return <details onToggle={event => {
        setOpen(event.currentTarget.open);
        if (event.currentTarget.open) setAttempt(value => value + 1);
    }}>
        <summary>참여자</summary>
        {open && (result?.attempt !== attempt ? <p role="status">참여자를 불러오는 중입니다.</p> : result.error
            ? <div role="alert"><p>{result.error}</p><button type="button" className="project-button" onClick={() => setAttempt(value => value + 1)}>다시 시도</button></div>
            : <ul>{result.names?.map(member => <li key={member.id}>{member.name}</li>)}</ul>)}
    </details>;
}
