import { useEffect, useState } from 'react'
import { LogOut } from 'lucide-react'
import { Link, Navigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import DashboardMood from '../mood/DashboardMood.jsx'
import DashboardReport from '../reports/DashboardReport.jsx'
import { getConsent } from '../privacy/privacyApi.js'
import NotificationBell from '../notifications/NotificationBell.jsx'

export default function Dashboard() {
  const { user, logout, client } = useAuth()
  const [profile, setProfile] = useState(null)
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)
  const [policy, setPolicy] = useState('checking')
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    client.get('/api/v1/users/me', { signal: controller.signal })
      .then(({ data }) => setProfile(data))
      .catch(() => {
        if (!controller.signal.aborted) setNotice('Your account details could not be refreshed.')
      })
    return () => controller.abort()
  }, [client, user.id])

  useEffect(() => {
    const controller = new AbortController()
    setPolicy('checking')
    getConsent(client, controller.signal)
      .then((status) => {
        if (!controller.signal.aborted) {
          setPolicy(status.consents.PRIVACY_POLICY.currentVersionAccepted ? 'accepted' : 'required')
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) setPolicy('unavailable')
      })
    return () => controller.abort()
  }, [client, user.id, retry])

  async function signOut() {
    setPending(true)
    setNotice('')
    try {
      await logout()
    } catch {
      setNotice('We could not sign you out. Check your connection and try again.')
      setPending(false)
    }
  }

  if (policy === 'required') return <Navigate to="/onboarding" replace />

  return (
    <div className="registration-shell mx-auto w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      <div className="notification-header"><Brand />{policy === 'accepted' && <NotificationBell />}</div>
      <main className="mx-auto my-10 max-w-3xl rounded-3xl border border-[#dedfd2] bg-[#fbfaf5] p-7 sm:p-12">
        {policy === 'checking' && <p role="status">Checking setup…</p>}
        {policy === 'unavailable' && (
          <div>
            <p role="alert">We could not check your setup.</p>
            <button type="button" className="workspace-text-button mt-2" onClick={() => setRetry(retry + 1)}>Try again</button>
          </div>
        )}
        {policy === 'accepted' && (
          <>
            <h1 className="break-words font-serif text-4xl tracking-tight">Welcome, {profile?.name ?? user.name}</h1>
            <p className="mt-4 leading-relaxed text-[#48584e]">Start a reflection or return to a conversation.</p>
            <Link to="/chat" className="workspace-action mt-4">Start a conversation</Link>
            <DashboardReport />
            <DashboardReport monthly />
            <DashboardMood />
          </>
        )}
        {notice && <p role="alert" className="registration-notice mt-5">{notice}</p>}
        <nav aria-label="Workspace" className="mt-5 flex flex-wrap gap-x-5 gap-y-2">
          <Link to="/mood" className="registration-home">Mood</Link>
          <Link to="/reports/weekly" className="registration-home">Reports</Link>
          <Link to="/chat" className="registration-home">Chat</Link>
          <Link to="/settings" className="registration-home">Settings</Link>
          <button type="button" className="registration-home" onClick={signOut} disabled={pending}>
            <LogOut size={17} aria-hidden="true" /> {pending ? 'Signing out…' : 'Sign out'}
          </button>
        </nav>
      </main>
    </div>
  )
}
