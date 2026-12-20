import { Brand } from '../auth/AuthLayout.jsx'
import AppFrame from '../../components/AppFrame.jsx'

export default function WorkspaceLayout({ children, notifications = false, title }) {
  if (title) {
    return <AppFrame title={title} notifications={notifications} contentClass="app-page workspace-container">
      <div className="workspace-layout">{children}</div>
    </AppFrame>
  }
  return (
    <div className="mx-auto min-h-svh w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      <a href="#workspace-main" className="workspace-skip">Skip to main content</a>
      <Brand />
      <main className="workspace-layout" id="workspace-main" tabIndex={-1}>{children}</main>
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
