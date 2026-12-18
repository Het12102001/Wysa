import { Route, Routes } from 'react-router-dom'
import ProtectedRoute from './features/auth/ProtectedRoute.jsx'
import Dashboard from './features/dashboard/Dashboard.jsx'
import LoginPage from './features/login/LoginPage.jsx'
import OnboardingPage from './features/onboarding/OnboardingPage.jsx'
import RegistrationPage from './features/registration/RegistrationPage.jsx'
import SettingsPage from './features/settings/SettingsPage.jsx'
import LandingPage from './pages/LandingPage.jsx'

export default function App() {
  return (
    <Routes>
      <Route path="/register" element={<RegistrationPage />} />
      <Route path="/login" element={<LoginPage />} />
      <Route path="/dashboard" element={<ProtectedRoute><Dashboard /></ProtectedRoute>} />
      <Route path="/onboarding" element={<ProtectedRoute><OnboardingPage /></ProtectedRoute>} />
      <Route path="/settings" element={<ProtectedRoute><SettingsPage /></ProtectedRoute>} />
      <Route path="*" element={<LandingPage />} />
    </Routes>
  )
}
