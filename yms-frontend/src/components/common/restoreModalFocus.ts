/**
 * 모달 종료 후 화면 갱신으로 사라진 버튼 대신 갱신된 상세·다음 항목·목록 순으로 복귀합니다.
 * @param trigger 모달을 열기 직전의 포커스
 * @param fallback 목록 항목이 제거된 경우 다음 항목의 동작
 */
export default function restoreModalFocus(trigger: HTMLElement | null, fallback?: HTMLElement | null) {
    const path = window.location.pathname;
    window.requestAnimationFrame(() => {
        // 탭 이동, 연속 모달과 저장 후 특정 카드로 옮긴 포커스를 가로채지 않습니다.
        if (window.location.pathname !== path || document.activeElement !== document.body) return;
        const dialog = document.querySelector<HTMLElement>('[role="dialog"][aria-modal="true"]');
        const scope = dialog ?? document;
        const targets = [
            trigger,
            scope.querySelector<HTMLElement>('[data-modal-detail]'),
            fallback,
            scope.querySelector<HTMLElement>('[data-modal-list]'),
            scope.querySelector<HTMLElement>(dialog ? '[data-autofocus], button:not(:disabled)' : 'h1')
        ];
        for (const target of targets) {
            if (!target || target === document.body || !scope.contains(target)
                || target.matches(':disabled, [aria-disabled="true"]') || !target.getClientRects().length) continue;
            if (target.matches('h1, h2, h3')) target.tabIndex = -1;
            target.focus();
            if (document.activeElement === target) break;
        }
    });
}
