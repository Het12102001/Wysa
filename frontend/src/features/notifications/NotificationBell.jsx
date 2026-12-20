import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Bell } from 'lucide-react'
import { Link, useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import { notificationApi, notificationChanged, notificationsPath } from './notificationApi.js'
import NotificationItems from './NotificationItems.jsx'

export default function NotificationBell() {
  const { client } = useAuth()
  const { key } = useLocation()
  const api = useMemo(() => notificationApi(client), [client])
  const [open, setOpen] = useState(false)
  const loadCount = useCallback((signal) => api.count(signal), [api])
  const loadPreview = useCallback((signal) => open ? api.list(0, 3, signal) : Promise.resolve(null), [api, open])
  const count = useMoodResource(loadCount)
  const preview = useMoodResource(loadPreview)
  const previousLocation = useRef(key)

  useEffect(() => {
    if (previousLocation.current !== key) {
      previousLocation.current = key
      count.reload()
    }
  }, [key, count.reload])

  useEffect(() => {
    function refresh() {
      if (document.visibilityState === 'hidden') return
      count.reload()
      if (open) preview.reload()
    }
    window.addEventListener('focus', refresh)
    window.addEventListener(notificationChanged, refresh)
    const timer = window.setInterval(refresh, 60000)
    return () => {
      window.removeEventListener('focus', refresh)
      window.removeEventListener(notificationChanged, refresh)
      window.clearInterval(timer)
    }
  }, [count.reload, open, preview.reload])

  const label = count.data > 0 ? 'Notifications, ' + count.data + ' unread' : 'Notifications'

  return <details className="notification-bell" open={open} onToggle={event => setOpen(event.currentTarget.open)}
    onKeyDown={event => {
      if (event.key === 'Escape') {
        event.currentTarget.querySelector('summary').focus()
        setOpen(false)
      }
    }}>
    <summary aria-label={label} title={label}>
      <Bell size={21} strokeWidth={1.65} aria-hidden="true" />
      {count.data > 0 && <span className="notification-badge" aria-hidden="true">{count.data > 99 ? '99+' : count.data}</span>}
    </summary>
    {open && <section className="notification-preview" aria-label="Recent notifications">
      <header><h2>Notifications</h2><Link to={notificationsPath} className="notification-text" onClick={() => setOpen(false)}>View all notifications</Link></header>
      {preview.loading && <p role="status">Loading notifications…</p>}
      {preview.failed && <p role="alert">Could not load notifications. <button className="notification-text" onClick={preview.reload}>Try again</button></p>}
      {preview.data?.items?.length === 0 && <p>You’re all caught up.</p>}
      {preview.data?.items?.length > 0 && <NotificationItems items={preview.data.items} api={api} onUpdated={preview.reload} preview />}
    </section>}
  </details>
}
