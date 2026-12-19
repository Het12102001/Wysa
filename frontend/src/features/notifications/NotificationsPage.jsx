import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import WorkspaceLayout from '../privacy/WorkspaceLayout.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import NotificationItems, { destinationFailure } from './NotificationItems.jsx'
import { emailNotification, notificationApi, notificationDestination, refreshNotifications } from './notificationApi.js'
import './notifications.css'

function EmailDestination({ id, api }) {
  const navigate = useNavigate()
  const request = useRef(null)
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    let active = true
    request.current ??= api.open(id, 'EMAIL')
    request.current.then(destination => {
      if (active) {
        refreshNotifications()
        navigate(notificationDestination(destination), { replace: true, state: { notification: { id, channel: 'EMAIL' } } })
      }
    }).catch(() => { if (active) setFailed(true) })
    return () => { active = false }
  }, [api, id, navigate])

  return <section className="workspace-card">{failed
    ? <><p role="alert">{destinationFailure}</p><Link to="/notifications" className="notification-text">Go to notifications</Link></>
    : <p role="status">Opening your reflection…</p>}</section>
}

function Center({ api }) {
  const [page, setPage] = useState(0)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState(false)
  const load = useCallback(signal => api.list(page, 12, signal), [api, page])
  const resource = useMoodResource(load)

  async function readAll() {
    setPending(true)
    setError(false)
    try {
      await api.readAll()
      resource.reload()
      refreshNotifications()
    } catch {
      setError(true)
    } finally {
      setPending(false)
    }
  }

  return <>
    <div className="workspace-actions notification-center-heading">
      <h1>Notifications</h1>
      <Link to="/dashboard" className="workspace-text-button">Back to dashboard</Link>
    </div>
    <section className="workspace-card">
      <div className="notification-center-tools">
        <h2>Recent reminders</h2>
        <button type="button" className="workspace-text-button" onClick={readAll}
          disabled={pending || !resource.data?.unreadCount}>{pending ? 'Updating…' : 'Mark all as read'}</button>
      </div>
      {resource.loading && <p role="status">Loading notifications…</p>}
      {resource.failed && <p role="alert">Could not load notifications. <button onClick={resource.reload} className="notification-text">Try again</button></p>}
      {error && <p role="alert">Could not mark notifications as read. Try again.</p>}
      {resource.data?.items?.length === 0 && <p>No notifications to show. Report reminders will appear here when a reflection is available.</p>}
      {resource.data?.items?.length > 0 && <NotificationItems items={resource.data.items} api={api} onUpdated={resource.reload} />}
      <div className="notification-actions">
        {page > 0 && <button type="button" className="workspace-text-button" onClick={() => setPage(page - 1)}>Newer notifications</button>}
        {resource.data?.hasNext && <button type="button" className="workspace-text-button" onClick={() => setPage(page + 1)}>Older notifications</button>}
      </div>
    </section>
  </>
}

export default function NotificationsPage() {
  const { client } = useAuth()
  const [params] = useSearchParams()
  const api = useMemo(() => notificationApi(client), [client])
  const id = emailNotification(params)
  return <WorkspaceLayout notifications>
    {id ? <EmailDestination key={id} id={id} api={api} /> : <Center api={api} />}
  </WorkspaceLayout>
}
