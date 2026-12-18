import { useEffect, useEffectEvent, useState } from 'react';
import { AuthFailure, changeSession, REVISION } from '../../auth/session';
import { useCooldown } from '../../auth/useCooldown';
import {
    canRetryGoogle, googleCompletion, googleError, linkRequired, readGoogleReturn, startGoogle
} from '../../auth/google';

// 라우터가 초기 주소를 읽기 전에 결과를 꺼낸다. 새 로그인 화면에서는 이전 결과를 재처리하지 않는다.
const callback = readGoogleReturn(window);
const complete = callback?.attempt && ['complete', 'retry'].includes(callback.status)
    ? googleCompletion(callback.attempt) : null;
let handled = false;

/** 다른 탭이 로그인한 동안 돌아온 콜백은 복원된 계정을 바꾸거나 성공으로 표시하지 않는다. */
export function GoogleReturnGuard({ children }: { children: React.ReactNode }) {
    if (callback && !handled && (!callback.attempt || callback.attempt.revision !== localStorage.getItem(REVISION))) {
        return <main className="login-page"><section className="login-panel login-form">
            <h1>로그인 상태를 확인해 주세요</h1>
            <p>처음 인증한 탭이나 계정이 변경되어 Google 인증을 계속할 수 없습니다. 현재 로그인 상태를 유지합니다.</p>
            <a href="/">현재 계정으로 계속</a>
        </section></main>;
    }
    return children;
}

/** 연결 성공은 콜백과 현재 계정의 프로필 조회 결과가 일치할 때만 안내한다. */
function returnMessage(link: boolean, linked: boolean) {
    if (!callback || handled) return '';
    if (!callback.attempt || callback.attempt.revision !== localStorage.getItem(REVISION)) {
        return '처음 인증한 탭이나 로그인 상태가 변경됐습니다. 현재 계정을 확인한 뒤 다시 시작해 주세요.';
    }
    if (link) {
        if (callback.status === 'linked' && linked) return 'Google 계정을 연결했습니다.';
        if (callback.status === 'link_cancelled') return 'Google 계정 연결을 취소했습니다.';
        return '연결을 완료하지 못했습니다. 현재 이메일과 같은 Google 계정으로 다시 시도해 주세요.';
    }
    if (callback.status === 'link_required') return linkRequired;
    if (callback.status === 'cancelled') return 'Google 로그인을 취소했습니다.';
    if (callback.status === 'retry') return '이전 Google 인증을 완료하려면 다시 시도해 주세요.';
    return complete ? '' : 'Google 인증이 실패했거나 만료됐습니다. 다시 시도해 주세요.';
}

/** 로그인과 프로필 연결을 구분하고 메일 발송 제한 시 같은 시도의 재시도를 허용한다. */
export function GoogleAction({ linked, disabled, edited }: { linked?: boolean; disabled?: boolean; edited?: boolean }) {
    const link = linked !== undefined;
    const [message, setMessage] = useState(() => returnMessage(link, !!linked));
    const [initial] = useState(() => !handled && !link && !message && complete);
    const [busy, setBusy] = useState(!!initial);
    const [retry, setRetry] = useState(() => !handled && !link && callback?.status === 'retry' && !!complete);
    const { seconds, wait } = useCooldown(link ? 'google-link' : 'google-login');

    async function run(finish: boolean) {
        if (link && edited && !window.confirm('저장하지 않은 프로필 변경 사항이 사라집니다. 연결을 계속할까요?')) return;
        setBusy(true);
        try {
            if (finish && complete) {
                const result = await complete();
                setRetry(false);
                if (result === 'mail') {
                    setMessage('추가 확인이 필요합니다. 이 브라우저에서 받은 메일의 가입 링크를 열어 주세요. 메일이 오지 않으면 Google 로그인을 다시 시작해 주세요.');
                }
            } else await startGoogle(link);
        } catch (error) {
            setRetry(finish && canRetryGoogle(error));
            if (error instanceof AuthFailure) wait(error.retryAfter);
            setMessage(googleError(error));
        } finally {
            setBusy(false);
        }
    }

    const finishReturn = useEffectEvent(() => run(true));
    useEffect(() => {
        handled = true;
        if (initial) void finishReturn();
    }, [initial]);

    return <>
        {message && <p className="google-notice" role="status">{message}</p>}
        {linked ? <span>Google 계정 연결됨</span> :
            <button type="button" className="social-button google" disabled={disabled || busy || seconds > 0}
                onClick={() => void run(retry)}>
                <span className="social-icon" aria-hidden="true">G</span>
                {busy ? '인증 확인 중…' : seconds ? seconds + '초 후 다시 시도' : retry ? 'Google 인증 완료 다시 시도'
                    : link ? 'Google 계정 연결' : 'Google 계정으로 계속하기'}
            </button>}
    </>;
}

/** 메일 미리보기와 링크 방문만으로 가입되지 않도록 명시적인 확인 후에만 제출한다. */
export function GoogleEmailConfirmation({ token, signal }: { token: string; signal: AbortSignal }) {
    const [message, setMessage] = useState('');
    const [busy, setBusy] = useState(false);
    const [invalid, setInvalid] = useState(!token);
    const { seconds, wait } = useCooldown('google-confirm');

    async function confirm() {
        if (busy || invalid || seconds) return;
        setBusy(true);
        try {
            await changeSession('google/confirm-email', { token }, signal);
        } catch (error) {
            if (signal.aborted) return;
            if (error instanceof AuthFailure) {
                wait(error.retryAfter);
                setInvalid(!canRetryGoogle(error));
            }
            setMessage(googleError(error));
        } finally {
            setBusy(false);
        }
    }

    return <main className="login-page"><section className="login-panel login-form">
        <h1>Google 가입 이메일 확인</h1>
        <p role="status">{message || (invalid ? '유효하지 않은 링크입니다. Google 로그인을 다시 시작해 주세요.'
            : 'Google 로그인을 시작한 브라우저에서 가입을 완료해 주세요.')}</p>
        {!invalid && <button className="login-button" disabled={busy || seconds > 0} onClick={confirm}>
            {seconds ? seconds + '초 후 다시 시도' : '이메일 확인 및 가입'}
        </button>}
        <a href="/">로그인 화면으로 돌아가기</a>
    </section></main>;
}
