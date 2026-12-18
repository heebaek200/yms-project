import { useState } from 'react';
import { isValidEmail } from '../../utils/validation';
import { changeSession, AuthFailure } from '../../auth/session';
import { useCooldown } from '../../auth/useCooldown';

/** 로그인 필수 항목과 각 필드의 검증 결과를 표시합니다. */
function LoginForm() {
    const { seconds, wait } = useCooldown('login');

    const [isLoggingIn, setIsLoggingIn] = useState(false);
    const [loginError, setLoginError] = useState("");

    const [loginEmail, setLoginEmail] = useState("");
    const [loginPassword, setLoginPassword] = useState("");

    const [loginEmailError, setLoginEmailError] = useState("");
    const [loginPasswordError, setLoginPasswordError] = useState("");

    const [loginEmailFlash, setLoginEmailFlash] = useState(0);
    const [loginPasswordFlash, setLoginPasswordFlash] = useState(0);

    /** 입력값 검증 후 로그인을 요청하고 성공한 세션을 저장합니다. */
    const handleLoginSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
        e.preventDefault();

        // 이미 로그인 요청 중이면 추가 요청 차단
        if (isLoggingIn || seconds) {
            return;
        }

        let hasError = false;

        setLoginEmailError("");
        setLoginPasswordError("");
        setLoginError("");

        if (!loginEmail.trim()) {
            setLoginEmailError("이메일을 입력해 주세요.");
            setLoginEmailFlash((prev) => prev + 1);
            hasError = true;
        } else if (!isValidEmail(loginEmail) || e.currentTarget.querySelector<HTMLInputElement>('input[type="email"]')?.validity.typeMismatch) {
            setLoginEmailError("올바른 이메일 형식으로 입력해 주세요.");
            setLoginEmailFlash((prev) => prev + 1);
            hasError = true;
        }

        if (!loginPassword) {
            setLoginPasswordError("비밀번호를 입력해 주세요.");
            setLoginPasswordFlash((prev) => prev + 1);
            hasError = true;
        } else if (new TextEncoder().encode(loginPassword).length > 72) {
            setLoginPasswordError("비밀번호는 UTF-8 기준 72바이트 이하로 입력해 주세요.");
            setLoginPasswordFlash((prev) => prev + 1);
            hasError = true;
        }

        if (hasError) {
            return;
        }

        // 로그인 API 호출
        try {
            setIsLoggingIn(true);

            await changeSession('login', { email: loginEmail.trim(), password: loginPassword });
        } catch (error) {
            if (error instanceof AuthFailure) {
                wait(error.retryAfter);
                setLoginError(error.message);
            } else setLoginError('서버와 통신할 수 없습니다. 잠시 후 다시 시도해 주세요.');
        } finally {
            setIsLoggingIn(false);
        }
    };

    return (
        <form className="login-form" noValidate onSubmit={handleLoginSubmit}>
            <div className={`form-field ${loginEmailError
                ? `form-field--error ${loginEmailFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="login-email">이메일 <span>필수</span></label>

                <input
                    id="login-email"
                    aria-invalid={Boolean(loginEmailError)}
                    aria-describedby={loginEmailError ? 'login-email-error' : undefined}
                    type="email"
                    autoComplete="email"
                    placeholder="user@example.com"
                    value={loginEmail}
                    required
                    pattern="^[^\s@]+@[^\s@]+\.[^\s@]+$"
                    onChange={(e) => {
                        setLoginEmail(e.target.value);
                        setLoginEmailError('');
                    }}
                />

                {loginEmailError && (
                    <p id="login-email-error" className="form-error" role="alert">{loginEmailError}</p>
                )}
            </div>


            <div className={`form-field ${loginPasswordError
                ? `form-field--error ${loginPasswordFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="login-password">비밀번호 <span>필수</span></label>

                <input
                    id="login-password"
                    aria-invalid={Boolean(loginPasswordError)}
                    aria-describedby={loginPasswordError ? 'login-password-error' : undefined}
                    type="password"
                    autoComplete="current-password"
                    value={loginPassword}
                    required
                    onChange={(e) => {
                        setLoginPassword(e.target.value);
                        setLoginPasswordError('');
                    }}
                />

                {loginPasswordError && (
                    <p id="login-password-error" className="form-error" role="alert">{loginPasswordError}</p>
                )}
            </div>

            {loginError && (
                <p className="form-error" role="alert">
                    {loginError}
                </p>
            )}

            <button
                type="submit"
                className="login-button"
                disabled={isLoggingIn || seconds > 0}
            >
                {seconds ? seconds + '초 후 다시 시도' : isLoggingIn ? '로그인 중...' : '로그인'}
            </button>
        </form>
    );
}

export default LoginForm;
