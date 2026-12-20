import { useEffect, useState } from 'react'
import { ArrowRight, LogOut, MessageCircle } from 'lucide-react'
import { Link, Navigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import AppFrame from '../../components/AppFrame.jsx'
import DashboardMood from '../mood/DashboardMood.jsx'
import DashboardReport from '../reports/DashboardReport.jsx'
import { getConsent } from '../privacy/privacyApi.js'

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
    <AppFrame title="Dashboard" contentClass="app-page" notifications={policy === 'accepted'} footer={
      <button type="button" className="dashboard-sign-out" onClick={signOut} disabled={pending}>
        <LogOut size={17} aria-hidden="true" /> {pending ? 'Signing out…' : 'Sign out'}
      </button>
    }>
        {policy === 'checking' && <p role="status">Checking setup…</p>}
        {policy === 'unavailable' && (
          <div>
            <p role="alert">We could not check your setup.</p>
            <button type="button" className="workspace-text-button mt-2" onClick={() => setRetry(retry + 1)}>Try again</button>
          </div>
        )}
        {policy === 'accepted' && (
          <>
            <header className="app-page-heading dashboard-heading"><h1>Welcome, {profile?.name ?? user.name}</h1></header>
            <section className="dashboard-reflect" aria-labelledby="dashboard-reflect-heading">
              <div>
                <span className="dashboard-reflect-icon"><MessageCircle size={20} aria-hidden="true" /></span>
                <h2 id="dashboard-reflect-heading">Take a moment to reflect</h2>
                <p>Talk through your day and explore what’s on your mind.</p>
                <Link to="/chat" className="dashboard-cta">Start a conversation <ArrowRight size={17} aria-hidden="true" /></Link>
              </div>
            </section>
            <div className="dashboard-grid">
              <DashboardMood />
              <section className="dashboard-reports" aria-labelledby="dashboard-reports-heading">
                <h2 id="dashboard-reports-heading">Your reflections</h2>
                <DashboardReport />
                <DashboardReport monthly />
              </section>
            </div>
          </>
        )}
        {notice && <p role="alert" className="registration-notice mt-5">{notice}</p>}
    </AppFrame>
  )
}
