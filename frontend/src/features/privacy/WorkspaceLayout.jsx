import { Brand } from '../auth/AuthLayout.jsx'
import NotificationBell from '../notifications/NotificationBell.jsx'
import './workspace.css'

export default function WorkspaceLayout({ children, notifications = false }) {
  return (
    <div className="mx-auto min-h-svh w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      {notifications ? <div className="notification-header"><Brand /><NotificationBell /></div> : <Brand />}
      <main className="workspace-layout">{children}</main>
    </div>
  )
}

export function LoadingPanel({ loading, retry }) {
  if (loading) return <p className="workspace-card" role="status">Loading your account settings…</p>
  return (
    <section className="workspace-card">
      <p role="alert">We could not load your account settings. Check your connection and try again.</p>
      <button type="button" onClick={retry} className="workspace-action">Try again</button>
    </section>
  )
}
