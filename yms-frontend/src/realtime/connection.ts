import { Client, Versions, type StompSubscription } from '@stomp/stompjs';
import { current, publish } from '../auth/authStorage';
import { refresh, sameSession } from '../auth/session';

const CONTROL = '/user/queue/subscription-status';
type Handler = {
    message: (body: unknown) => void;
    ready?: () => void;
    rejected?: (code: string) => void;
    disconnected?: () => void;
};
type Request = Handler & { destination: string; workspaceId?: number };
type Status = { subscriptionId: string; destination: string; status: string; errorCode?: string };
type Active = { request: Request; subscription: StompSubscription; timer?: ReturnType<typeof setTimeout> };

/** STOMP 오류나 메시지 원문에는 인증 정보가 있을 수 있어 로그에 남기지 않는다. */
function decode(body: string) {
    try { return JSON.parse(body); } catch { return null; }
}

/** 로그인 세션 하나에서 구독 의도와 실제 연결별 구독 ID를 분리한다. */
export class RealtimeConnection {
    private requests = new Set<Request>();
    private active = new Map<string, Active>();
    private client?: Client;
    private enabled = false;
    private controlled = false;
    private delay = 1000;
    private epoch = 0;
    private retry?: ReturnType<typeof setTimeout>;
    private rejectedToken?: string;
    private readonly context: string;

    constructor(context: string) {
        this.context = context;
    }

    /** 현재 로그인과 정책·프로필 상태를 재확인하고 필요한 경우에만 토큰을 갱신한다. */
    private session() {
        const session = current().session;
        return session && session.sessionContext === this.context && sameSession(session)
            && !session.policyConsentRequired && !session.profileSetupRequired ? session : null;
    }

    start() {
        if (this.enabled) return;
        this.enabled = true;
        void this.connect();
    }

    stop() {
        this.enabled = false;
        this.reset();
    }

    /** 사용자가 명시적으로 재시도할 때 예약된 자동 재연결을 대체한다. */
    reconnect = () => {
        if (!this.enabled) return;
        this.reset();
        void this.connect();
    };

    private async connect() {
        const epoch = ++this.epoch;
        let session = this.session();
        if (!session) return;
        if (session.accessToken === this.rejectedToken || Date.parse(session.accessTokenExpiresAt) <= Date.now() + 5000) {
            const ok = await refresh(session).catch(() => false);
            session = this.session();
            if (!session || epoch !== this.epoch) return;
            if (!ok) return this.failed();
        }
        const token = session.accessToken;
        const client = new Client({
            brokerURL: (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws',
            stompVersions: new Versions(['1.2']),
            connectHeaders: { Authorization: 'Bearer ' + token },
            heartbeatIncoming: 10000, heartbeatOutgoing: 10000,
            connectionTimeout: 10000, reconnectDelay: 0,
            onConnect: () => {
                if (this.client !== client || !this.session()) return;
                this.register({ destination: CONTROL, message: body => this.status(body as Status),
                    ready: () => {
                        this.controlled = true;
                        this.requests.forEach(request => this.register(request));
                    },
                    rejected: () => this.failed() });
            },
            onStompError: frame => {
                if (this.client !== client) return;
                const code = decode(frame.body)?.errorCode;
                if (code === 'UNAUTHORIZED_SESSION') this.rejectedToken = token;
                const owner = this.session();
                if (owner && code === 'POLICY_CONSENT_REQUIRED') {
                    this.stop();
                    publish({ ...owner, policyConsentRequired: true });
                } else this.failed();
            },
            onWebSocketClose: () => { if (this.client === client) this.failed(); }
        });
        this.client = client;
        client.activate();
    }

    /** 연결 해제 시 기존 REST 복구와 구독 콜백을 무효화한다. */
    private reset() {
        ++this.epoch;
        clearTimeout(this.retry);
        const client = this.client;
        this.client = undefined;
        this.controlled = false;
        this.active.forEach(entry => clearTimeout(entry.timer));
        this.active.clear();
        this.requests.forEach(request => request.disconnected?.());
        void client?.deactivate({ force: true });
    }

    private failed() {
        this.reset();
        if (!this.enabled || !this.session()) return;
        this.retry = setTimeout(() => void this.connect(), this.delay);
        this.delay = Math.min(30000, this.delay * 2);
    }

    /** 제어 구독의 READY 이후에만 실제 데이터 구독을 시작한다. */
    subscribe(request: Request) {
        this.requests.add(request);
        if (this.controlled) this.register(request);
        return () => {
            this.requests.delete(request);
            for (const [id, entry] of this.active) {
                if (entry.request !== request) continue;
                this.active.delete(id);
                clearTimeout(entry.timer);
                if (this.client?.connected) entry.subscription.unsubscribe();
            }
        };
    }

    private register(request: Request) {
        const client = this.client;
        if (!client?.connected) return;
        const id = crypto.randomUUID();
        const headers: Record<string, string> = { id, ack: 'auto' };
        if (request.workspaceId) headers.workspaceId = String(request.workspaceId);
        const subscription = client.subscribe(request.destination, frame => {
            if (!this.active.has(id) || !this.session()) return;
            const data = decode(frame.body);
            if (data) request.message(data);
        }, headers);
        this.active.set(id, { request, subscription, timer: setTimeout(() => this.failed(), 10000) });
    }

    private status(event: Status) {
        const entry = this.active.get(event.subscriptionId);
        if (!entry?.timer || event.destination !== entry.request.destination) return;
        clearTimeout(entry.timer);
        entry.timer = undefined;
        if (event.status === 'READY') entry.request.ready?.();
        else {
            this.active.delete(event.subscriptionId);
            entry.request.rejected?.(event.errorCode ?? 'INVALID_INPUT_VALUE');
        }
        if (this.controlled && ![...this.active.values()].some(item => item.timer)) this.delay = 1000;
    }

    /** 전송 확인은 브로커 전송 성공과 별도로 사용자별 결과 큐에서 처리한다. */
    send(projectId: number, body: string) {
        if (!this.client?.connected || !this.session()) return false;
        this.client.publish({ destination: '/app/projects/' + projectId + '/messages',
            headers: { 'content-type': 'application/json' }, body });
        return true;
    }
}
