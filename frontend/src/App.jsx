import { Route, Routes } from 'react-router-dom'
import RegistrationPage from './features/registration/RegistrationPage.jsx'
import LandingPage from './pages/LandingPage.jsx'

export default function App() {
  return (
    <Routes>
      <Route path="/register" element={<RegistrationPage />} />
      <Route path="*" element={<LandingPage />} />
    </Routes>
  )
}
