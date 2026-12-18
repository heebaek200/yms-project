import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import AuthProvider from './contexts/AuthContext.tsx'
import WorkspaceProvider from './contexts/WorkspaceContext.tsx'
import ChatProvider from './chat/ChatProvider.tsx'
import App from './App.tsx'
import './index.css'
import { PolicyPage } from './pages/PolicyPage'

const path = location.pathname.replace(/\/$/, '')

createRoot(document.getElementById('root')!).render(
    <StrictMode>
        {path === '/terms' || path === '/privacy' ? <PolicyPage privacy={path === '/privacy'} /> : <AuthProvider>
            {/* 인증 사용자 범위 안에서 현재 Workspace 상태를 공유합니다. */}
            <WorkspaceProvider>
                <ChatProvider><App /></ChatProvider>
            </WorkspaceProvider>
        </AuthProvider>}
    </StrictMode>,
)
