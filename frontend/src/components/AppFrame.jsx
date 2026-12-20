import { Activity, CalendarDays, CalendarRange, LayoutGrid, MessageCircle, Settings, Shield, Sprout } from 'lucide-react'
import { Link, NavLink } from 'react-router-dom'
import { useAuth } from '../features/auth/AuthProvider.jsx'
import NotificationBell from '../features/notifications/NotificationBell.jsx'

const workspace = [
  ['/dashboard', 'Dashboard', LayoutGrid],
  ['/chat', 'Chat', MessageCircle],
  ['/mood', 'Mood', Activity],
]
const reports = [
  ['/reports/weekly', 'Weekly', CalendarDays],
  ['/reports/monthly', 'Monthly', CalendarRange],
]

function Navigation({ items }) {
  return items.map(([to, name, Icon]) => (
    <NavLink key={to} to={to} className="app-nav-link">
      <Icon size={19} strokeWidth={1.75} aria-hidden="true" />
      <span>{name}</span>
    </NavLink>
  ))
}

export default function AppFrame({ title, children, contentClass = '', notifications = true, footer }) {
  const { user } = useAuth()
  return (
    <div className="app-frame">
      <a href="#app-main" className="workspace-skip">Skip to main content</a>
      <aside className="app-rail">
        <Link to="/dashboard" className="app-brand" aria-label="MindReflect dashboard">
          <span className="app-brand-icon"><Sprout size={23} strokeWidth={1.8} aria-hidden="true" /></span>
          <span>MindReflect <b>AI</b></span>
        </Link>
        <nav className="app-nav" aria-label="Workspace">
          <Navigation items={workspace} />
          <p className="app-nav-section">Reflections</p>
          <Navigation items={reports} />
          <div className="app-nav-divider" />
          <Navigation items={[["/settings", 'Settings', Settings]]} />
          {user.role === 'ADMIN' && <Navigation items={[["/admin", 'Admin workspace', Shield]]} />}
        </nav>
        <div className="app-rail-footer">
          <div className="app-profile"><span aria-hidden="true">{Array.from(user.name)[0]?.toUpperCase()}</span><strong>{user.name}</strong></div>
          {footer}
        </div>
      </aside>
      <div className="app-column">
        <header className="app-topbar">
          <span className="app-page-name">{title}</span>
          {notifications && <NotificationBell />}
        </header>
        <main id="app-main" tabIndex={-1} className={'app-main ' + contentClass}>{children}</main>
      </div>
    </div>
  )
}
