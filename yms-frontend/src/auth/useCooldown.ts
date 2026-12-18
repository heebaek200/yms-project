import { useEffect, useState } from 'react';

/** 폼을 전환하거나 새로고침해도 서버의 재시도 대기 시간을 유지한다. */
export function useCooldown(action: string) {
    const key = 'yms-wait-' + action;
    const [until, setUntil] = useState(() => Number(sessionStorage.getItem(key)));
    const [now, setNow] = useState(Date.now);
    const seconds = Math.max(0, Math.ceil((until - now) / 1000));
    useEffect(() => {
        if (seconds === 0) return;
        const timer = setTimeout(() => setNow(Date.now()), 1000);
        return () => clearTimeout(timer);
    }, [seconds, now]);
    return { seconds, wait(duration: number) {
        if (duration <= 0) return;
        const deadline = Date.now() + duration * 1000;
        sessionStorage.setItem(key, String(deadline));
        setNow(Date.now());
        setUntil(deadline);
    } };
}
