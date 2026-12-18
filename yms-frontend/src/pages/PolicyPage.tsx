import { useEffect, useState } from 'react';
import { useAuth } from '../contexts/AuthContext';
import { requestApi } from '../api/client';
import { normalizeApiError } from '../api/errors';
import { announceOnboarding, sameSession } from '../auth/session';
import { current, publish } from '../auth/authStorage';
import './AuthForm.css';

const POLICY_VERSION = '2026-12-18';

/** 문서와 서버가 서로 다른 버전일 때 새 내용으로 잘못 동의하지 않도록 차단한다. */
async function activePolicy() {
    const response = await fetch('/api/auth/policy', { cache: 'no-store' });
    const policy = await response.json();
    if (!response.ok || !policy.success || policy.data?.policyVersion !== POLICY_VERSION) {
        throw new Error('정책이 변경되었습니다. 페이지를 새로고침한 뒤 최신 문서를 확인해 주세요.');
    }
    return POLICY_VERSION;
}

/** 공개 정책 문서는 로그인이나 쿠키 없이 읽을 수 있다. */
export function PolicyPage({ privacy }: { privacy: boolean }) {
    return <main className="policy-document">
        <a href="/">YMS 홈</a>
        <h1>{privacy ? '개인정보 처리방침' : '이용약관'}</h1>
        <p>버전 {POLICY_VERSION}</p>
        {privacy ? <>
            <h2>계정과 제작팀 정보</h2>
            <p>YMS는 가입 확인과 로그인에 이메일과 비밀번호 해시를 사용합니다. 이름과 전문 역할은 제작팀에서 담당자를 찾는 데 사용하며, 정책 동의 버전과 시각을 보관합니다. 가입 확인과 초대 메일은 Gmail SMTP를 통해 수신 주소로 보냅니다.</p>
            <p>계정 정보와 프로젝트, 채팅, 비용 및 정산 기록은 시드니의 AWS 서버에 저장합니다. 제작팀과 프로젝트 참여자는 권한에 따라 이름, 역할과 협업 기록을 볼 수 있습니다. 계정 및 협업 기록은 로그아웃 후에도 남습니다.</p>
            <h2>쿠키와 브라우저 저장소</h2>
            <p>서버 세션 쿠키로 로그인을 복원합니다. 세션은 미사용 1시간 또는 로그인 후 8시간 중 먼저 도달하는 시점에 만료됩니다. 탭 메모리에 액세스 토큰을 두고 브라우저 저장소에 인증 변경 상태, 요청 대기 시간과 제작팀 선택을 저장합니다.</p>
            <h2>Google과 YouTube</h2>
            <p>YMS는 YouTube API 서비스를 사용합니다. 등록한 공개 영상의 ID를 Google에 보내 조회수, 좋아요와 댓글 수를 조회하고 제작팀의 성과 분석에 표시합니다. 지표는 마지막 성공 조회 후 최대 30일 보관하며 영상 등록 기록은 별도로 유지합니다.</p>
            <p>Google 계정 연결 시 식별자와 이메일, 표시명을 인증에 사용하며 Google 토큰은 신원 확인 후 폐기합니다. <a href="https://policies.google.com/privacy">Google 개인정보처리방침</a>과 <a href="https://security.google.com/settings/security/permissions">연결 권한 관리</a>를 확인하세요.</p>
            <h2>정보 확인과 삭제</h2>
            <p>등록한 이메일에서 삭제할 계정 또는 영상과 요청 범위를 알려 주세요. 본인 확인 후 처리 대상과 공유 기록의 처리 범위를 안내합니다. 비밀번호와 확인 링크는 보내지 마세요.</p>
        </> : <>
            <p>YMS는 영상 제작팀의 프로젝트, 일정, 협업과 정산을 관리하는 서비스입니다. 본인이 사용할 수 있는 이메일로 가입하고 계정과 확인 링크를 안전하게 관리해 주세요.</p>
            <h2>제작팀 이용</h2>
            <p>참여 권한이 있는 제작팀의 자료만 열람하고 공유 권한을 가진 콘텐츠만 등록하세요. 다른 사람의 계정을 사용하거나 팀의 비공개 정보와 정산 자료를 허가 없이 공개할 수 없습니다.</p>
            <h2>YouTube 서비스</h2>
            <p>YMS는 YouTube API 서비스를 이용합니다. YMS를 이용하면 <a href="https://www.youtube.com/t/terms">YouTube 이용약관</a>에도 동의하며 해당 약관을 준수해야 합니다.</p>
            <p>약관이나 개인정보 처리방침이 변경되면 업무 기능을 사용하기 전에 새 버전의 동의를 받습니다.</p>
        </>}
        <p>YMS 문의 및 삭제 요청 · <a href="mailto:heebaek200@gmail.com">heebaek200@gmail.com</a></p>
        <a href={privacy ? '/terms' : '/privacy'}>{privacy ? '이용약관' : '개인정보 처리방침'}</a>
    </main>;
}

/** 동의 버전 충돌이 발생하면 기존 선택을 폐기하고 최신 문서를 다시 확인한다. */
export function ConsentPage() {
    const { signOut, user } = useAuth();
    const [version, setVersion] = useState('');
    const [error, setError] = useState('');
    const [busy, setBusy] = useState(false);
    const [terms, setTerms] = useState(false);
    const [privacy, setPrivacy] = useState(false);
    useEffect(() => {
        let active = true;
        activePolicy().then(value => { if (active) setVersion(value); })
            .catch(() => { if (active) setError('정책 버전을 확인할 수 없습니다. 새로고침해 주세요.'); });
        return () => { active = false; };
    }, []);

    async function accept() {
        if (!terms || !privacy || !version || busy) return;
        setBusy(true);
        try {
            const { data } = await requestApi<{ policyVersion: string }>({
                url: '/auth/policy/accept', method: 'POST', data: { policyVersion: version }
            });
            const session = current().session;
            if (session && user && sameSession(user) && data.policyVersion === version) {
                publish({ ...session, policyConsentRequired: false });
                announceOnboarding(user, 'policy');
            }
        } catch (failure) {
            if (normalizeApiError(failure).errorCode === 'POLICY_VERSION_CHANGED') {
                setTerms(false);
                setPrivacy(false);
                setVersion('');
                window.location.reload();
            } else setError('동의를 저장하지 못했습니다. 다시 시도해 주세요.');
        } finally {
            setBusy(false);
        }
    }

    return <main className="login-page"><section className="login-panel login-form">
        <h1>이용약관 및 개인정보 처리방침 동의</h1>
        <p>{user?.email} · {version}</p>
        <a target="_blank" rel="noopener" href="/terms">이용약관 보기</a>
        <label><input type="checkbox" disabled={!version} checked={terms} onChange={e => setTerms(e.target.checked)} /> 이용약관에 동의합니다.</label>
        <a target="_blank" rel="noopener" href="/privacy">개인정보 처리방침 보기</a>
        <label><input type="checkbox" disabled={!version} checked={privacy} onChange={e => setPrivacy(e.target.checked)} /> 개인정보 처리방침에 동의합니다.</label>
        {error && <p role="alert">{error} <button onClick={() => window.location.reload()}>새로고침</button></p>}
        <button className="login-button" disabled={!version || !terms || !privacy || busy} onClick={accept}>동의하고 계속</button>
        <button disabled={busy} onClick={signOut}>로그아웃</button>
    </section></main>;
}
