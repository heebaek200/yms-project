import Brand from './Brand';
import './AppHeader.css';
import { Link, NavLink, useLocation, useNavigate } from 'react-router';
import { useAuth } from '../../contexts/AuthContext'
import { useCallback, useEffect, useRef, useState } from 'react';
import WorkspaceSwitcher from './WorkspaceSwitcher';
import NotificationDrawer from './NotificationDrawer';
import { useNotifications } from '../../hooks/useNotifications';
import { useWorkspace } from '../../hooks/useWorkspace';
import { getNavigationItems } from '../../routes/navigation';
import { confirmUnsavedChanges } from '../../navigation/unsavedChangesGuard';

/**
 * 인증 화면의 Workspace 전환, 주요 메뉴와 사용자 동작을 제공하는 공통 Header입니다.
 * 공통 알림 상태의 미확인 개수를 배지로 표시하고 Drawer 열림 상태를 관리합니다.
 * 사용자 메뉴와 알림 Drawer는 동시에 열리지 않도록 전환 시 반대쪽을 닫습니다.
 */
function AppHeader() {
    const { user, signOut } = useAuth();
    const { unreadCount } = useNotifications();
    const { currentWorkspace } = useWorkspace();
    const navigate = useNavigate();
    const location = useLocation();

    const [isUserMenuOpen, setIsUserMenuOpen] = useState(false);
    const [isNotificationDrawerOpen, setIsNotificationDrawerOpen] = useState(false);
    const notificationButtonRef = useRef<HTMLButtonElement>(null);
    const profileRef = useRef<HTMLButtonElement>(null);
    const navigationRef = useRef<HTMLElement>(null);
    const navigationItems = currentWorkspace
        ? getNavigationItems(currentWorkspace.myRole)
        : [];
    const workNavigationItems = navigationItems.filter(
        item => item.section === 'work'
    );
    const managementNavigationItems = navigationItems.filter(
        item => item.section === 'management'
    );
    const navigationGroups = [
        {
            key: 'work',
            label: '업무 메뉴',
            items: workNavigationItems
        },
        {
            key: 'management',
            label: '관리 메뉴',
            items: managementNavigationItems
        }
    ].filter(group => group.items.length > 0);

    /** 알림 이동 성공이나 다른 Header 조작에서는 새 목적지의 포커스를 보존하며 Drawer만 닫습니다. */
    const closeNotificationDrawerWithoutFocus = useCallback(() => {
        setIsNotificationDrawerOpen(false);
    }, []);

    /** 닫기 조작으로 Drawer를 해제하면 DOM 제거 뒤 알림 버튼으로 포커스를 복원합니다. */
    const handleNotificationDrawerDismiss = useCallback(() => {
        setIsNotificationDrawerOpen(false);

        window.requestAnimationFrame(() => {
            notificationButtonRef.current?.focus();
        });
    }, []);

    // 화면 회전과 역할 전환으로 메뉴 폭이 바뀌어도 본문의 스크롤 위치를 유지합니다.
    useEffect(() => {
        const nav = navigationRef.current;
        const activeLink = nav?.querySelector<HTMLElement>('[aria-current="page"]');
        if (!nav || !activeLink) return;

        const observer = new ResizeObserver(() => {
            const bounds = nav.getBoundingClientRect();
            const link = activeLink.getBoundingClientRect();
            if (link.left >= bounds.left && link.right <= bounds.right) return;
            const offset = link.left < bounds.left
                ? Math.floor(link.left - bounds.left)
                : Math.ceil(link.right - bounds.right);
            nav.scrollBy({
                left: offset,
                behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth'
            });
        });
        observer.observe(nav);
        observer.observe(activeLink);
        return () => observer.disconnect();
    }, [location.pathname, currentWorkspace?.myRole]);

    // 프로필 메뉴 밖으로 이동하면 닫고 Escape로 닫을 때만 호출 버튼으로 복귀합니다.
    useEffect(() => {
        if (!isUserMenuOpen) return;

        const dismissOutside = (event: Event) => {
            if (event.target instanceof Element && !event.target.closest('.app-header__user, .app-user-menu')) {
                setIsUserMenuOpen(false);
            }
        };
        const dismissOnEscape = (event: KeyboardEvent) => {
            if (event.key === 'Escape') {
                setIsUserMenuOpen(false);
                profileRef.current?.focus();
            }
        };
        document.addEventListener('pointerdown', dismissOutside);
        document.addEventListener('focusin', dismissOutside);
        document.addEventListener('keydown', dismissOnEscape);
        return () => {
            document.removeEventListener('pointerdown', dismissOutside);
            document.removeEventListener('focusin', dismissOutside);
            document.removeEventListener('keydown', dismissOnEscape);
        };
    }, [isUserMenuOpen]);

    /** Route 또는 현재 제작팀이 바뀌면 열린 Header UI를 목적지 포커스를 빼앗지 않고 정리합니다. */
    useEffect(() => {
        closeNotificationDrawerWithoutFocus();
        setIsUserMenuOpen(false);
    }, [closeNotificationDrawerWithoutFocus, currentWorkspace?.workspaceId, location.key]);

    return (
        <>
            <header
                className="app-header"
                onClickCapture={event => {
                    const control = event.target instanceof Element
                        ? event.target.closest('a, button')
                        : null;
                    if (isNotificationDrawerOpen
                        && control
                        && control !== notificationButtonRef.current) {
                        closeNotificationDrawerWithoutFocus();
                    }
                }}
            >
                <div className="app-header__inner">

                <NavLink
                    to="/dashboard"
                    className="app-header__brand"
                >
                    <Brand />
                </NavLink>

                {/* 모든 Workspace 하위 화면에서 사용할 현재 업무 범위를 선택합니다. */}
                <WorkspaceSwitcher />

                <nav
                    ref={navigationRef}
                    className="app-nav"
                    aria-label="주요 메뉴"
                >
                    {navigationGroups.map(group => (
                        <div
                            key={group.key}
                            className={
                                `app-nav__group app-nav__group--${group.key}`
                            }
                            role="group"
                            aria-label={group.label}
                        >
                            {group.items.map(item => {
                                const isActive = (item.activePaths ?? [item.path]).some(path => (
                                    location.pathname === path
                                    || location.pathname.startsWith(`${path}/`)
                                ));

                                return (
                                <Link
                                    key={item.key}
                                    to={item.path}
                                    aria-current={isActive ? 'page' : undefined}
                                    className={[
                                        'app-nav__link',
                                        isActive ? 'app-nav__link--active' : ''
                                    ].filter(Boolean).join(' ')}
                                >
                                    <span
                                        className="app-nav__icon"
                                        aria-hidden="true"
                                    >
                                        {item.icon}
                                    </span>
                                    <span className="app-nav__label">
                                        {item.label}
                                    </span>
                                </Link>
                                );
                            })}
                        </div>
                    ))}
                </nav>

                <div className="app-header__actions">
                    <button
                        ref={notificationButtonRef}
                        type="button"
                        className="app-header__notification"
                        onClick={() => {
                            setIsUserMenuOpen(false);
                            setIsNotificationDrawerOpen(prev => !prev);
                        }}
                        aria-label={`알림 ${unreadCount}개`}
                        aria-expanded={isNotificationDrawerOpen}
                        aria-haspopup="dialog"
                    >
                        <span aria-hidden="true">🔔</span>

                        {unreadCount > 0 && (
                            <span className="app-header__notification-badge">
                                {unreadCount > 99 ? '99+' : unreadCount}
                            </span>
                        )}
                    </button>

                    <button
                        type="button"
                        ref={profileRef}
                        className="app-header__user"
                        onClick={() => {
                            setIsNotificationDrawerOpen(false);
                            setIsUserMenuOpen(prev => !prev);
                        }}
                        aria-expanded={isUserMenuOpen}
                    >
                        <span className="app-header__user-icon" aria-hidden="true">👤</span>

                        <span className="app-header__user-name">
                            {user?.name} 님
                        </span>
                    </button>

                    {isUserMenuOpen && (
                        <div
                            className="app-user-menu"
                        >
                            <div className="app-user-menu__identity">
                                <strong>{user?.name}</strong>
                                <span>{user?.email}</span>
                            </div>

                            <div className="app-user-menu__divider" />

                            <button
                                type="button"
                                className="app-user-menu__item"
                                onClick={() => {
                                    navigate('/profile-setup');
                                }}
                            >
                                프로필 설정
                            </button>

                            <div className="app-user-menu__divider" />

                            <a className="app-user-menu__item" href="/terms" target="_blank" rel="noopener">이용약관</a>
                            <a className="app-user-menu__item" href="/privacy" target="_blank" rel="noopener">개인정보 처리방침</a>
                            <button
                                type="button"
                                className="app-user-menu__item app-user-menu__item--danger"
                                onClick={() => {
                                    if (confirmUnsavedChanges()) {
                                        signOut();
                                    }
                                }}
                            >
                                로그아웃
                            </button>
                        </div>
                    )}

                </div>

                </div>
            </header>

            {/* Header의 backdrop-filter가 fixed Drawer의 기준 영역을 제한하지 않도록 형제로 렌더링합니다. */}
            {isNotificationDrawerOpen && (
                <NotificationDrawer
                    onDismiss={handleNotificationDrawerDismiss}
                    onNavigationSuccess={closeNotificationDrawerWithoutFocus}
                />
            )}
        </>
    );
}

export default AppHeader;
