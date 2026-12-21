import { Component, lazy, Suspense } from 'react'
import { Link, Route, Routes } from 'react-router-dom'
import ProtectedRoute from './features/auth/ProtectedRoute.jsx'
import Dashboard from './features/dashboard/Dashboard.jsx'
import LoginPage from './features/login/LoginPage.jsx'
import ForgotPasswordPage from './features/passwordRecovery/ForgotPasswordPage.jsx'
import ResetPasswordPage from './features/passwordRecovery/ResetPasswordPage.jsx'
import OnboardingPage from './features/onboarding/OnboardingPage.jsx'
import RegistrationPage from './features/registration/RegistrationPage.jsx'
import LandingPage from './pages/LandingPage.jsx'
import WorkspaceLayout from './features/privacy/WorkspaceLayout.jsx'

const ChatPage = lazy(() => import('./features/chat/ChatPage.jsx'))
const SettingsPage = lazy(() => import('./features/settings/SettingsPage.jsx'))
const VerifyEmailPage = lazy(() => import('./features/verification/VerifyEmailPage.jsx'))
const MoodPage = lazy(() => import('./features/mood/MoodPage.jsx'))
const WeeklyReportsPage = lazy(() => import('./features/reports/WeeklyReportsPage.jsx'))
const MonthlyReportsPage = lazy(() => import('./features/reports/MonthlyReportsPage.jsx'))
const NotificationsPage = lazy(() => import('./features/notifications/NotificationsPage.jsx'))
const AdminWorkspace = lazy(() => import('./features/admin/AdminWorkspace.jsx'))

class PageBoundary extends Component {
  state = { failed: false }

  static getDerivedStateFromError() { return { failed: true } }

  render() {
    if (!this.state.failed) return this.props.children
    return <WorkspaceLayout><section className="workspace-card">
      <h1>Something went wrong</h1>
      <p role="alert">Reload the page to try again.</p>
      <button type="button" className="workspace-action" onClick={() => window.location.reload()}>Reload page</button>
    </section></WorkspaceLayout>
  }
}

export default function App() {
  return (
    <PageBoundary>
    <Routes>
      <Route path="/register" element={<RegistrationPage />} />
      <Route path="/login" element={<LoginPage />} />
      <Route path="/forgot-password" element={<ForgotPasswordPage />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="/dashboard" element={<ProtectedRoute><Dashboard /></ProtectedRoute>} />
      <Route path="/chat/:conversationId?" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading conversations…</p>}><ChatPage /></Suspense></ProtectedRoute>} />
      <Route path="/mood" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading mood tracker…</p>}><MoodPage /></Suspense></ProtectedRoute>} />
      <Route path="/reports/weekly/:reportId?" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading weekly reports…</p>}><WeeklyReportsPage /></Suspense></ProtectedRoute>} />
      <Route path="/reports/monthly/:reportId?" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading monthly reports…</p>}><MonthlyReportsPage /></Suspense></ProtectedRoute>} />
      <Route path="/notifications" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading notifications…</p>}><NotificationsPage /></Suspense></ProtectedRoute>} />
      <Route path="/admin/*" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading admin workspace…</p>}><AdminWorkspace /></Suspense></ProtectedRoute>} />
      <Route path="/onboarding" element={<ProtectedRoute><OnboardingPage /></ProtectedRoute>} />
      <Route path="/settings" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading settings…</p>}><SettingsPage /></Suspense></ProtectedRoute>} />
      <Route path="/verify-email" element={<Suspense fallback={<p role="status">Loading email verification…</p>}><VerifyEmailPage /></Suspense>} />
      <Route path="/" element={<LandingPage />} />
      <Route path="*" element={<WorkspaceLayout><section className="workspace-card"><h1>Page unavailable</h1>
        <p>We could not find this page.</p><Link className="workspace-text-button" to="/">Go to home</Link>
      </section></WorkspaceLayout>} />
    </Routes>
    </PageBoundary>
  )
}
