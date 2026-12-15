import { useEffect, useRef, type ReactNode } from 'react';

import './ModalDialog.css';
import CloseIcon from './CloseIcon';
import restoreModalFocus from './restoreModalFocus';

type ModalDialogProps = {
    titleId: string;
    title: string;
    description: string;
    children: ReactNode;
    onRequestClose: () => void;
    closeDisabled?: boolean;
    /** 긴 확인 내역은 하단 버튼으로 스크롤하지 않고 상단 안내부터 읽도록 합니다. */
    initialFocus?: 'title' | 'auto';
    /** 호출 버튼이 제거되거나 교체된 경우 목록에서 다시 찾을 포커스 대상입니다. */
    focusFallback?: () => HTMLElement | null;
};

/**
 * 화면별 입력과 확인 단계를 공통 Dialog로 표시합니다.
 * Escape·배경·닫기 버튼을 같은 닫기 경로로 모아 미저장 확인이 빠지지 않게 합니다.
 */
function ModalDialog({
    titleId,
    title,
    description,
    children,
    onRequestClose,
    closeDisabled = false,
    initialFocus = 'auto',
    focusFallback
}: ModalDialogProps) {
    const dialogRef = useRef<HTMLDivElement>(null);
    const titleRef = useRef<HTMLHeadingElement>(null);
    const triggerRef = useRef<HTMLElement | null>(null);
    const onRequestCloseRef = useRef<(() => void) | null>(onRequestClose);
    const fallbackRef = useRef(focusFallback);
    const descriptionId = `${titleId}-description`;

    // 닫기 함수가 바뀌어도 모달의 최초 포커스와 복원 대상을 다시 잡지 않도록 최신 함수만 보관합니다.
    useEffect(() => {
        onRequestCloseRef.current = closeDisabled ? null : onRequestClose;
        fallbackRef.current = focusFallback;
    }, [closeDisabled, focusFallback, onRequestClose]);

    // 모달 안에 포커스를 가두고 닫힐 때 모달을 열었던 요소로 복원합니다.
    useEffect(() => {
        // StrictMode에서 같은 모달에 효과가 다시 연결되어도 최초 호출 위치를 유지합니다.
        if (!triggerRef.current && document.activeElement instanceof HTMLElement) {
            triggerRef.current = document.activeElement;
        }
        const previouslyFocused = triggerRef.current;
        const previousOverflow = document.body.style.overflow;
        document.body.style.overflow = 'hidden';

        const dialog = dialogRef.current;
        const autofocusTarget = dialog
            ?.querySelector<HTMLElement>('[data-autofocus]:not(:disabled)');
        (autofocusTarget ?? dialog)?.focus();

        const handleKeyDown = (event: KeyboardEvent) => {
            if (event.key === 'Escape' && !event.isComposing) {
                event.preventDefault();
                onRequestCloseRef.current?.();
                return;
            }

            if (event.key !== 'Tab' || !dialog) {
                return;
            }

            // 현재 보이는 상호작용 요소만 순회해 배경 화면으로 포커스가 빠지지 않게 합니다.
            const focusableElements = Array.from(
                dialog.querySelectorAll<HTMLElement>([
                    'a[href]',
                    'button:not([disabled])',
                    'input:not([disabled])',
                    'select:not([disabled])',
                    'textarea:not([disabled])',
                    '[tabindex]:not([tabindex="-1"])'
                ].join(','))
            ).filter(element => element.getClientRects().length > 0);

            if (focusableElements.length === 0) {
                event.preventDefault();
                dialog.focus();
                return;
            }

            const firstElement = focusableElements[0];
            const lastElement = focusableElements[focusableElements.length - 1];
            const activeElement = document.activeElement;

            if (activeElement === dialog || activeElement === titleRef.current || !dialog.contains(activeElement)) {
                event.preventDefault();
                (event.shiftKey ? lastElement : firstElement).focus();
            } else if (event.shiftKey && activeElement === firstElement) {
                event.preventDefault();
                lastElement.focus();
            } else if (!event.shiftKey && activeElement === lastElement) {
                event.preventDefault();
                firstElement.focus();
            }
        };

        document.addEventListener('keydown', handleKeyDown);

        return () => {
            document.body.style.overflow = previousOverflow;
            document.removeEventListener('keydown', handleKeyDown);
            restoreModalFocus(previouslyFocused, fallbackRef.current?.());
        };
    }, []);

    return (
        <div
            className="modal-dialog-backdrop"
            onPointerDown={event => {
                // Dialog 내부 클릭은 닫기 동작으로 해석하지 않습니다.
                if (!closeDisabled && event.target === event.currentTarget) {
                    event.preventDefault();
                    onRequestClose();
                }
            }}
        >
            <div
                ref={dialogRef}
                className="modal-dialog"
                role="dialog"
                aria-modal="true"
                aria-labelledby={titleId}
                aria-describedby={descriptionId}
                tabIndex={-1}
            >
                <header className="modal-dialog__header">
                    <div>
                        <h2
                            id={titleId}
                            ref={titleRef}
                            tabIndex={initialFocus === 'title' ? -1 : undefined}
                            data-autofocus={initialFocus === 'title' || undefined}
                        >
                            {title}
                        </h2>
                        <p id={descriptionId}>{description}</p>
                    </div>

                    <button
                        type="button"
                        className="modal-dialog__close"
                        aria-label={`${title} 닫기`}
                        disabled={closeDisabled}
                        onClick={onRequestClose}
                    >
                        <CloseIcon />
                    </button>
                </header>

                {children}
            </div>
        </div>
    );
}

export default ModalDialog;
