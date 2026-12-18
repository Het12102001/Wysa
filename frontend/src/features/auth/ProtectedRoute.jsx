import { Navigate } from 'react-router-dom'
import { useAuth } from './AuthProvider.jsx'

export default function ProtectedRoute({ children }) {
  const { status, refresh } = useAuth()

  if (status === 'checking') {
    return <p role="status" className="mx-auto max-w-lg p-8">Checking your session…</p>
  }
  if (status === 'unavailable') {
    return (
      <main className="mx-auto max-w-lg space-y-4 p-8">
        <h1 className="text-2xl font-semibold">Your session could not be checked</h1>
        <p role="alert">Check your connection and try again.</p>
        <button type="button" className="rounded-lg bg-[#30543f] px-4 py-3 text-white"
          onClick={() => { void refresh().catch(() => {}) }}>
          Try again
        </button>
      </main>
    )
  }
  return status === 'authenticated' ? children : <Navigate to="/login" replace />
}
