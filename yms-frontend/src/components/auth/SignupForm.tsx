import { useState } from 'react';
import { useNavigate } from 'react-router';
import { isValidEmail, isValidPassword, isValidName } from '../../utils/validation';
import { signup } from '../../api/auth/signup';
import { useAuth } from '../../contexts/AuthContext';

/** 회원가입 필수 항목과 각 필드의 검증 결과를 표시합니다. */
function SignupForm() {
    const { signIn } = useAuth();
    const navigate = useNavigate();

    const [isSigningUp, setIsSigningUp] = useState(false);
    const [signupError, setSignupError] = useState("");

    const [signupEmail, setSignupEmail] = useState("");
    const [signupPassword, setSignupPassword] = useState("");
    const [signupPasswordConfirm, setSignupPasswordConfirm] = useState("");
    const [signupName, setSignupName] = useState("");

    const [signupEmailError, setSignupEmailError] = useState("");
    const [signupPasswordError, setSignupPasswordError] = useState("");
    const [signupPasswordConfirmError, setSignupPasswordConfirmError] = useState("");
    const [signupNameError, setSignupNameError] = useState("");

    const [signupEmailFlash, setSignupEmailFlash] = useState(0);
    const [signupPasswordFlash, setSignupPasswordFlash] = useState(0);
    const [signupPasswordConfirmFlash, setSignupPasswordConfirmFlash] = useState(0);
    const [signupNameFlash, setSignupNameFlash] = useState(0);

    /** 입력값 검증 후 회원가입을 요청하고 성공한 세션을 저장합니다. */
    const handleSignupSubmit = async (e: React.SubmitEvent<HTMLFormElement>) => {
        e.preventDefault();

        if (isSigningUp) {
            return;
        }

        let hasError = false;

        setSignupEmailError("");
        setSignupPasswordError("");
        setSignupPasswordConfirmError("");
        setSignupNameError("");
        setSignupError("");

        if (!signupEmail.trim()) {
            setSignupEmailError("이메일을 입력해 주세요.");
            setSignupEmailFlash((prev) => prev + 1);
            hasError = true;
        } else if (!isValidEmail(signupEmail) || e.currentTarget.querySelector<HTMLInputElement>('input[type="email"]')?.validity.typeMismatch) {
            setSignupEmailError("올바른 이메일 형식으로 입력해 주세요.");
            setSignupEmailFlash((prev) => prev + 1);
            hasError = true;
        }

        if (!signupPassword.trim()) {
            setSignupPasswordError("비밀번호를 입력해 주세요.");
            setSignupPasswordFlash((prev) => prev + 1);
            hasError = true;
        } else if (!isValidPassword(signupPassword)) {
            setSignupPasswordError("비밀번호는 6자 이상 100자 이하로 입력해 주세요.");
            setSignupPasswordFlash((prev) => prev + 1);
            hasError = true;
        }

        if (!signupPasswordConfirm.trim() || signupPassword !== signupPasswordConfirm) {
            setSignupPasswordConfirmError(signupPasswordConfirm.trim()
                ? "비밀번호가 일치하지 않습니다."
                : "비밀번호를 다시 입력해 주세요.");
            setSignupPasswordConfirmFlash((prev) => prev + 1);
            hasError = true;
        }

        if (!signupName.trim()) {
            setSignupNameError("이름을 입력해 주세요.");
            setSignupNameFlash((prev) => prev + 1);
            hasError = true;
        } else if (!isValidName(signupName)) {
            setSignupNameError('이름은 2자 이상 50자 이하로 입력해 주세요.');
            setSignupNameFlash(prev => prev + 1);
            hasError = true;
        }

        if (hasError) {
            return;
        }

        // 회원가입 API 호출
        try {
            setIsSigningUp(true);

            const response = await signup({
                email: signupEmail,
                password: signupPassword,
                name: signupName
            });

            if (!response.success) {
                if (
                    (response.errorCode === 'INVALID_INPUT_VALUE' || response.errorCode === 'DUPLICATE_EMAIL')
                    && response.errors
                ) {
                    let handled = false;

                    response.errors.forEach(error => {
                        if (error.field === 'email') {
                            setSignupEmailError(error.reason);
                            setSignupEmailFlash(prev => prev + 1);
                            handled = true;
                        }

                        if (error.field === 'password') {
                            setSignupPasswordError(error.reason);
                            setSignupPasswordFlash(prev => prev + 1);
                            handled = true;
                        }

                        if (error.field === 'name') {
                            setSignupNameError(error.reason);
                            setSignupNameFlash(prev => prev + 1);
                            handled = true;
                        }
                    });

                    if (!handled) {
                        setSignupError(response.message);
                    }

                    return;
                }

                setSignupError(response.message);
                return;
            }

            // 로그인 성공 시 인증 정보 저장
            signIn(response.data);

            // 로그인 후 메인 페이지 재이동
            navigate('/');
        } catch (error) {
            console.error(error);

            setSignupError(
                '서버와 통신할 수 없습니다. 잠시 후 다시 시도해 주세요.'
            );
        } finally {
            setIsSigningUp(false);
        }
    };

    return (

        <form className="login-form" noValidate onSubmit={handleSignupSubmit}>
            <div className={`form-field ${signupEmailError
                ? `form-field--error ${signupEmailFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="signup-email">이메일 <span>필수</span></label>

                <input
                    id="signup-email"
                    aria-invalid={Boolean(signupEmailError)}
                    aria-describedby={signupEmailError ? 'signup-email-error' : undefined}
                    type="email"
                    autoComplete="email"
                    placeholder="user@example.com"
                    value={signupEmail}
                    required
                    pattern="^[^\s@]+@[^\s@]+\.[^\s@]+$"
                    onChange={(e) => {
                        setSignupEmail(e.target.value);
                        setSignupEmailError('');
                    }}
                />

                {signupEmailError && (
                    <p id="signup-email-error" className="form-error" role="alert">{signupEmailError}</p>
                )}
            </div>

            <div className={`form-field ${signupPasswordError
                ? `form-field--error ${signupPasswordFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="signup-password">비밀번호 <span>필수</span></label>

                <input
                    id="signup-password"
                    aria-invalid={Boolean(signupPasswordError)}
                    aria-describedby={signupPasswordError ? 'signup-password-error' : undefined}
                    type="password"
                    autoComplete="new-password"
                    value={signupPassword}
                    required
                    minLength={6}
                    onChange={(e) => {
                        setSignupPassword(e.target.value);
                        setSignupPasswordError('');
                    }}
                />

                {signupPasswordError && (
                    <p id="signup-password-error" className="form-error" role="alert">{signupPasswordError}</p>
                )}
            </div>

            <div className={`form-field ${signupPasswordConfirmError
                ? `form-field--error ${signupPasswordConfirmFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="signup-password-confirm">비밀번호 재입력 <span>필수</span></label>

                <input
                    id="signup-password-confirm"
                    aria-invalid={Boolean(signupPasswordConfirmError)}
                    aria-describedby={signupPasswordConfirmError ? 'signup-password-confirm-error' : undefined}
                    type="password"
                    autoComplete="new-password"
                    value={signupPasswordConfirm}
                    required
                    minLength={6}
                    onChange={(e) => {
                        setSignupPasswordConfirm(e.target.value);
                        setSignupPasswordConfirmError('');
                    }}
                />
                {signupPasswordConfirmError && (
                    <p id="signup-password-confirm-error" className="form-error" role="alert">{signupPasswordConfirmError}</p>
                )}
            </div>

            <div className={`form-field ${signupNameError
                ? `form-field--error ${signupNameFlash % 2 === 0
                    ? "form-field--flash-a"
                    : "form-field--flash-b"
                }`
                : ""
                }`}>
                <label htmlFor="signup-nickname">이름 / 닉네임 <span>필수</span></label>

                <input
                    id="signup-nickname"
                    aria-invalid={Boolean(signupNameError)}
                    aria-describedby={signupNameError ? 'signup-nickname-error' : undefined}
                    type="text"
                    value={signupName}
                    required
                    minLength={2}
                    maxLength={50}
                    onChange={(e) => {
                        setSignupName(e.target.value);
                        setSignupNameError('');
                    }}
                />

                {signupNameError && (
                    <p id="signup-nickname-error" className="form-error" role="alert">{signupNameError}</p>
                )}
            </div>

            {signupError && (
                <p className="form-error" role="alert">
                    {signupError}
                </p>
            )}

            <button
                type="submit"
                className="login-button"
                disabled={isSigningUp}
            >
                {isSigningUp ? '가입 중...' : '회원가입'}
            </button>
        </form>
    );
}

export default SignupForm;
