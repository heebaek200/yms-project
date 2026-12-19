import { useEffect, useLayoutEffect, useRef, useState, type FormEvent, type KeyboardEvent, type ReactNode } from 'react';
import { Link } from 'react-router';
import { useChatRoom } from './chatContext';
import type { ChatSession } from './chatSession';
import './ChatConversation.css';

type Props = {
    session: ChatSession;
    projectId: number;
    onClose: () => void;
    mode?: 'panel' | 'messenger';
    members?: ReactNode;
    notificationFocusKey?: string;
};

/** 프로젝트 상세와 통합 메신저에서 재사용하는 방 대화 UI입니다. */
export default function ChatConversation({ session, projectId, onClose, mode = 'panel', members, notificationFocusKey }: Props) {
    const state = useChatRoom(session, projectId);
    const [draft, setDraft] = useState('');
    const composing = useRef(false);
    const viewport = useRef<HTMLDivElement>(null);
    const heading = useRef<HTMLHeadingElement>(null);
    const atBottom = useRef(true);
    const previousFirst = useRef<number | undefined>(undefined);
    const previousHeight = useRef(0);
    const lastVisibleId = useRef<number | null>(null);
    const visible = state.access === 'allowed';
    const canSend = visible && state.loaded && !state.hasGap && state.room?.archived === false && state.connection === 'connected';

    useLayoutEffect(() => session.openRoom(projectId, mode === 'messenger'), [projectId, session, mode]);
    useEffect(() => { heading.current?.focus(); }, []);
    // 같은 방을 가리키는 새 알림 이력은 대화를 재마운트하지 않고 제목 포커스만 복원합니다.
    useEffect(() => {
        if (notificationFocusKey) heading.current?.focus();
    }, [notificationFocusKey]);
    useLayoutEffect(() => {
        if (!canSend) composing.current = false;
    }, [canSend]);

    useLayoutEffect(() => {
        const element = viewport.current;
        if (!element || !state.messages.length) return;
        const first = state.messages[0].chatMessageId;
        if (previousFirst.current !== undefined && first < previousFirst.current) {
            element.scrollTop += element.scrollHeight - previousHeight.current;
        } else if (atBottom.current) {
            element.scrollTop = element.scrollHeight;
        }
        previousFirst.current = first;
        previousHeight.current = element.scrollHeight;
    }, [state.messages, visible]);

    useEffect(() => {
        const element = viewport.current;
        if (!element || !visible || state.connection !== 'connected' || state.hasGap) return;
        let frame = 0;

        // Only messages intersecting the conversation viewport and visible window advance the cursor.
        const inspect = () => {
            window.cancelAnimationFrame(frame);
            frame = window.requestAnimationFrame(() => {
                atBottom.current = element.scrollHeight - element.scrollTop - element.clientHeight < 24;
                if (document.visibilityState !== 'visible') return;
                const bounds = element.getBoundingClientRect();
                const top = Math.max(0, bounds.top);
                const bottom = Math.min(window.innerHeight, bounds.bottom);
                if (bottom <= top) return;
                const items = element.querySelectorAll<HTMLElement>('[data-chat-message-id]');
                for (let index = items.length - 1; index >= 0; index -= 1) {
                    const item = items[index];
                    const rect = item.getBoundingClientRect();
                    if (rect.bottom > top && rect.top < bottom) {
                        const id = Number(item.dataset.chatMessageId);
                        lastVisibleId.current = id;
                        void session.markVisible(projectId, id);
                        break;
                    }
                }
            });
        };

        const observer = new ResizeObserver(inspect);
        observer.observe(element);
        inspect();
        element.addEventListener('scroll', inspect, { passive: true });
        window.addEventListener('scroll', inspect, true);
        document.addEventListener('visibilitychange', inspect);
        return () => {
            window.cancelAnimationFrame(frame);
            observer.disconnect();
            element.removeEventListener('scroll', inspect);
            window.removeEventListener('scroll', inspect, true);
            document.removeEventListener('visibilitychange', inspect);
        };
    }, [projectId, session, state.connection, state.hasGap, state.messages, visible]);

    /** 입력 버퍼를 비우기 전에 현재 방에서 전송 가능한지 확인합니다. */
    function submit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        if (!canSend || !draft.trim()) return;
        void session.send(projectId, draft);
        setDraft('');
    }

    /** Alt+Enter uses the composer form while normal Enter and IME composition keep their native behavior. */
    function handleComposerKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
        if (event.key !== 'Enter' || !event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
        // Some IMEs report the last composition keystroke as 229 even when isComposing is already false.
        if (composing.current || event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229) return;
        event.preventDefault();
        if (!event.repeat) event.currentTarget.form?.requestSubmit();
    }

    return <aside id={`project-chat-${projectId}`} className="chat-conversation" aria-labelledby={`chat-title-${projectId}`} onKeyDown={event => {
        if (event.key === 'Escape' && !event.nativeEvent.isComposing) onClose();
    }}>
        <header className="chat-conversation__header">
            <h2 id={`chat-title-${projectId}`} tabIndex={-1} ref={heading}>{mode === 'messenger' && visible ? state.room?.projectTitle : '프로젝트 채팅'}</h2>
            <button type="button" className="project-button" onClick={onClose}>{mode === 'messenger' ? '목록으로 돌아가기' : '채팅 닫기'}</button>
        </header>
        {visible && (mode === 'messenger' ? <div className="chat-conversation__links">
            <Link className="chat-conversation__link" to={`/projects/${projectId}`}>프로젝트 바로가기</Link>
            {members}
        </div> : <Link className="chat-conversation__link" to={`/messenger?projectId=${projectId}`}>메신저에서 보기</Link>)}
        {state.connection !== 'connected' && <div className="chat-conversation__status" role="status">
            {state.connection === 'connecting' ? '채팅 연결 중…' : <>채팅 연결이 끊겼습니다. <button type="button" className="project-button" onClick={() => session.reconnect()}>다시 연결</button></>}
        </div>}
        {!visible && <div className="chat-conversation__status" role="status">
            {state.access === 'denied' ? '이 프로젝트의 채팅에 접근할 수 없습니다.' : '채팅 접근 권한을 확인 중입니다.'}
        </div>}
        {state.roomError && <ChatRetry message={state.roomError} onRetry={() => void session.refreshRoom(projectId, !visible)} />}
        {visible && <>
            <div ref={viewport} className="chat-conversation__messages" aria-label="대화 기록" tabIndex={0} aria-busy={state.loading !== null}>
                {state.before !== null && <button type="button" className="project-button chat-conversation__older" disabled={state.loading !== null || state.hasGap} onClick={() => void session.loadOlder(projectId)}>
                    {state.loading === 'older' ? '이전 메시지를 불러오는 중…' : '이전 메시지 불러오기'}
                </button>}
                {state.errors.older && <ChatRetry message={state.errors.older} onRetry={() => void session.loadOlder(projectId)} />}
                {!state.loaded && !state.errors.initial && <p role="status">대화를 불러오는 중…</p>}
                {state.errors.initial && <ChatRetry message={state.errors.initial} onRetry={() => void session.loadLatest(projectId)} />}
                {state.loaded && !state.messages.length && <p>아직 메시지가 없습니다.</p>}
                <ol>
                    {state.messages.map(message => <li key={message.chatMessageId} data-chat-message-id={message.chatMessageId} className={message.senderUserId === session.scope.userId ? 'chat-message chat-message--mine' : 'chat-message'}>
                        <div className="chat-message__meta"><strong>{message.senderName}</strong> <time dateTime={message.sentAt}>{new Date(message.sentAt).toLocaleString('ko-KR', { month: 'numeric', day: 'numeric', hour: 'numeric', minute: '2-digit' })}</time></div>
                        <p>{message.message}</p>
                    </li>)}
                </ol>
                {state.loading === 'recover' && <p role="status">누락된 메시지를 확인 중입니다.</p>}
                {state.errors.recover && <ChatRetry message={state.errors.recover} onRetry={() => void session.loadLatest(projectId)} />}
                {state.pending.map(item => <div key={item.clientMessageId} className="chat-message chat-message--mine">
                    <p>{item.message}</p>
                    {item.error ? <ChatRetry message={item.error} disabled={!canSend} label="다시 보내기" onRetry={() => void session.send(projectId, item.message, item.clientMessageId)} /> : <small role="status">{item.confirmed ? '전송됨 · 대화 동기화 중…' : '전송 중…'}</small>}
                </div>)}
            </div>
            {state.errors.read && <ChatRetry message={state.errors.read} onRetry={() => {
                if (lastVisibleId.current !== null && document.visibilityState === 'visible') void session.markVisible(projectId, lastVisibleId.current, true);
            }} />}
            {state.room?.archived && <p className="chat-conversation__status">보관된 프로젝트입니다. 복원 후 메시지를 보낼 수 있습니다.</p>}
            <form className="chat-conversation__composer" onSubmit={submit}>
                <textarea aria-label="메시지" aria-describedby={`chat-shortcut-${projectId}`} placeholder="메시지 입력" rows={2}
                    maxLength={2000} disabled={!canSend} value={draft} onChange={event => setDraft(event.target.value)}
                    onKeyDown={handleComposerKeyDown} onCompositionStart={() => { composing.current = true; }}
                    onCompositionEnd={() => { composing.current = false; }} onBlur={() => { composing.current = false; }} />
                <button type="submit" className="project-button project-button--primary" aria-keyshortcuts="Alt+Enter" disabled={!canSend || !draft.trim()}>보내기</button>
            </form>
            <small className="chat-conversation__shortcut" id={`chat-shortcut-${projectId}`}>Alt+Enter로 보내기</small>
        </>}
    </aside>;
}

/** 요청 오류 가까이에 해당 동작의 재시도 버튼을 배치합니다. */
function ChatRetry({ message, onRetry, label = '다시 시도', disabled = false }: { message: string; onRetry: () => void; label?: string; disabled?: boolean }) {
    return <div className="chat-conversation__error" role="alert">
        <span>{message}</span>
        <button type="button" className="project-button" disabled={disabled} onClick={onRetry}>{label}</button>
    </div>;
}
