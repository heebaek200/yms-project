import { useState } from 'react';
import { AuthFailure } from '../../auth/session';
import { requestSignup, confirmSignup } from '../../auth/signup';
import { useCooldown } from '../../auth/useCooldown';

/** 가입 여부를 구분하지 않고 주소만 접수한다. */
export default function SignupForm({ resend = false }: { resend?: boolean }) {
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [sent, setSent] = useState(false);
    const { seconds, wait } = useCooldown('signup');

    async function submit(event: React.SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        if (busy || seconds) return;
        const email = String(new FormData(event.currentTarget).get('email')).trim();
        setBusy(true);
        setError('');
        try {
            await requestSignup(email, location.search, resend);
            setSent(true);
            wait(60);
        } catch (failure) {
            if (failure instanceof AuthFailure) wait(failure.retryAfter);
            setError('가입 메일을 요청하지 못했습니다. 잠시 후 다시 요청해 주세요.');
        } finally {
            setBusy(false);
        }
    }

    return <form className="login-form" onSubmit={submit}>
        <label className="form-field">이메일
            <input required type="email" name="email" autoComplete="email" maxLength={255}
                disabled={busy} onChange={() => setSent(false)} />
        </label>
        {sent && <p role="status">입력한 주소에서 가입 확인 메일을 확인해 주세요. 링크는 30분 동안 한 번만 사용할 수 있습니다.</p>}
        {error && <p role="alert" className="form-error">{error}</p>}
        <button className="login-button" disabled={busy || seconds > 0}>
            {seconds ? seconds + '초 후 다시 요청' : sent ? '메일 다시 보내기' : '가입 확인 메일 요청'}
        </button>
    </form>;
}

/** 기존 계정을 교체하려면 사용자가 직접 로그아웃해야 한다. */
export function SignupEntry({ email, token, signal, signOut }: {
    email?: string;
    token: string;
    signal: AbortSignal;
    signOut: () => void;
}) {
    if (!email) return <ConfirmSignup token={token} signal={signal} />;
    return <main className="login-page"><section className="login-panel login-form">
        <h1>이미 로그인되어 있습니다</h1>
        <p>현재 계정은 {email}입니다. 새 계정을 만들려면 로그아웃 후 이 화면에서 가입을 계속해 주세요.</p>
        <button className="login-button" type="button" onClick={signOut}>로그아웃 후 가입 계속</button>
        <a href="/">현재 계정 유지</a>
    </section></main>;
}

/** 메일을 여는 동작은 토큰을 소비하지 않는다. */
function ConfirmSignup({ token, signal }: { token: string; signal: AbortSignal }) {
    const [invalid, setInvalid] = useState(!/^[A-Za-z0-9_-]{43}$/.test(token));
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);
    const { seconds, wait } = useCooldown('confirm');

    async function submit(event: React.SubmitEvent<HTMLFormElement>) {
        event.preventDefault();
        if (busy || seconds) return;
        const form = new FormData(event.currentTarget);
        const name = String(form.get('name')).trim();
        const password = String(form.get('password'));
        if (name.length < 2 || name.length > 50) return setError('이름은 2~50자로 입력해 주세요.');
        if (Array.from(password).length < 6 || new TextEncoder().encode(password).length > 72) {
            return setError('비밀번호는 6자 이상, UTF-8 기준 72바이트 이하로 입력해 주세요.');
        }
        if (password !== form.get('repeat')) return setError('비밀번호가 일치하지 않습니다.');
        setBusy(true);
        setError('');
        try {
            const destination = await confirmSignup({ token, name, password }, signal);
            // 새 문서에서 쿠키로 복원하고 가입 토큰을 보유한 화면은 기록에서 제거한다.
            if (!signal.aborted) window.location.replace(destination);
        } catch (failure) {
            if (signal.aborted) return;
            if (failure instanceof AuthFailure) {
                wait(failure.retryAfter);
                if (failure.code === 'INVALID_SIGNUP_TOKEN') setInvalid(true);
                setError(failure.message);
            } else setError('가입 결과를 확인하지 못했습니다. 로그인 상태를 확인해 주세요.');
        } finally {
            setBusy(false);
        }
    }

    return <main className="login-page"><section className="login-panel">
        <h1>이메일 가입 완료</h1>
        {invalid ? <>
            <p>유효하지 않거나 만료된 링크입니다. 이미 사용했다면 로그인하고, 가입 전이라면 메일을 다시 요청해 주세요.</p>
            <SignupForm resend />
        </> : <form className="login-form" onSubmit={submit}>
            <label className="form-field">이름 또는 닉네임<input name="name" required maxLength={50} autoComplete="nickname" /></label>
            <label className="form-field">비밀번호<input name="password" type="password" required autoComplete="new-password" /></label>
            <label className="form-field">비밀번호 확인<input name="repeat" type="password" required autoComplete="new-password" /></label>
            {error && <p className="form-error" role="alert">{error}</p>}
            <button className="login-button" disabled={busy || seconds > 0}>{seconds ? seconds + '초 후 다시 시도' : '계정 활성화'}</button>
        </form>}
        <nav className="policy-links"><a href="/">로그인</a><a href="/terms" target="_blank" rel="noopener">이용약관</a>
            <a href="/privacy" target="_blank" rel="noopener">개인정보 처리방침</a></nav>
    </section></main>;
}
