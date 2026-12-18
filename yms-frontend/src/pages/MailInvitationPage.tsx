import { useEffect, useState } from 'react';
import { requestApi } from '../api/client';
import { useAuth } from '../contexts/AuthContext';

type Invitation = { invitationId: number; workspaceName: string; inviterName: string; expiresAt: string };

/** 수신자에게 허용된 대기 초대만 조회하고 링크 방문으로 수락하지 않는다. */
export default function MailInvitationPage({ id }: { id: string }) {
    const { signOut } = useAuth();
    const [target, setTarget] = useState<Invitation | null>(null);
    const [message, setMessage] = useState('초대를 확인하고 있습니다.');
    useEffect(() => {
        let active = true;
        requestApi<Invitation[]>({ url: '/workspace-invitations', params: { status: 'PENDING' } })
            .then(({ data }) => {
                if (!active) return;
                const match = data.find(item => String(item.invitationId) === id && Date.parse(item.expiresAt) > Date.now());
                if (match) setTarget(match);
                else setMessage('이 계정으로 확인할 수 있는 대기 초대가 없습니다. 초대받은 주소와 만료일을 확인해 주세요.');
            }).catch(() => { if (active) setMessage('초대 조회에 실패했습니다. 새로고침해 주세요.'); });
        return () => { active = false; };
    }, [id]);
    return <main className="login-page"><section className="login-panel login-form">
        <h1>제작팀 초대</h1>
        {target ? <>
            <h2>{target.workspaceName}</h2>
            <p>{target.inviterName}님의 초대 · 수락 대기 중</p>
            <p>만료일 {new Date(target.expiresAt).toLocaleString('ko-KR')}</p>
        </> : <p role="status">{message}</p>}
        <a href="/workspaces">제작팀 목록</a>
        <button onClick={signOut}>로그아웃</button>
    </section></main>;
}
