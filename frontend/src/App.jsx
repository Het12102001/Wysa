import { lazy, Suspense } from 'react'
import { Route, Routes } from 'react-router-dom'
import ProtectedRoute from './features/auth/ProtectedRoute.jsx'
import Dashboard from './features/dashboard/Dashboard.jsx'
import ChatPage from './features/chat/ChatPage.jsx'
import LoginPage from './features/login/LoginPage.jsx'
import OnboardingPage from './features/onboarding/OnboardingPage.jsx'
import RegistrationPage from './features/registration/RegistrationPage.jsx'
import SettingsPage from './features/settings/SettingsPage.jsx'
import LandingPage from './pages/LandingPage.jsx'

const MoodPage = lazy(() => import('./features/mood/MoodPage.jsx'))
const WeeklyReportsPage = lazy(() => import('./features/reports/WeeklyReportsPage.jsx'))
const MonthlyReportsPage = lazy(() => import('./features/reports/MonthlyReportsPage.jsx'))
const NotificationsPage = lazy(() => import('./features/notifications/NotificationsPage.jsx'))

export default function App() {
  return (
    <Routes>
      <Route path="/register" element={<RegistrationPage />} />
      <Route path="/login" element={<LoginPage />} />
      <Route path="/dashboard" element={<ProtectedRoute><Dashboard /></ProtectedRoute>} />
      <Route path="/chat/:conversationId?" element={<ProtectedRoute><ChatPage /></ProtectedRoute>} />
      <Route path="/mood" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading mood tracker…</p>}><MoodPage /></Suspense></ProtectedRoute>} />
      <Route path="/reports/weekly/:reportId?" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading weekly reports…</p>}><WeeklyReportsPage /></Suspense></ProtectedRoute>} />
      <Route path="/reports/monthly/:reportId?" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading monthly reports…</p>}><MonthlyReportsPage /></Suspense></ProtectedRoute>} />
      <Route path="/notifications" element={<ProtectedRoute><Suspense fallback={<p role="status">Loading notifications…</p>}><NotificationsPage /></Suspense></ProtectedRoute>} />
      <Route path="/onboarding" element={<ProtectedRoute><OnboardingPage /></ProtectedRoute>} />
      <Route path="/settings" element={<ProtectedRoute><SettingsPage /></ProtectedRoute>} />
      <Route path="*" element={<LandingPage />} />
    </Routes>
  )
}
