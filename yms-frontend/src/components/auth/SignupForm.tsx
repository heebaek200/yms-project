import { useState } from 'react';
import { authPost, AuthFailure, changeSession } from '../../auth/session';
import { useCooldown } from '../../auth/useCooldown';

/** 가입 여부를 구분하지 않고 주소만 접수한다. */
export default function SignupForm() {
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
            await authPost('signup', { email });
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

/** 메일을 여는 동작은 토큰을 소비하지 않는다. */
export function ConfirmSignup({ token }: { token: string }) {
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
            await changeSession('signup/confirm', { token, name, password });
        } catch (failure) {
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
            <SignupForm />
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
