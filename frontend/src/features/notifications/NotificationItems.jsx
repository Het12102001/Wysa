import { useState } from 'react'
import { ArrowUpRight } from 'lucide-react'
import { Link, useNavigate } from 'react-router-dom'
import { notificationDestination, refreshNotifications } from './notificationApi.js'

const date = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', year: 'numeric' })
const labels = { WEEKLY: 'Weekly', MONTHLY: 'Monthly' }

export const destinationFailure = 'This reflection is no longer available. You can browse your saved reflections.'

export default function NotificationItems({ items, api, onUpdated, preview = false }) {
  const navigate = useNavigate()
  const [pending, setPending] = useState(null)
  const [failure, setFailure] = useState(null)

  async function act(item, open) {
    setPending(item.id)
    setFailure(null)
    try {
      if (open) {
        const destination = await api.open(item.id, 'IN_APP')
        refreshNotifications()
        navigate(notificationDestination(destination), { state: { notification: { id: item.id, channel: 'IN_APP' } } })
      } else {
        await api.read(item.id)
        onUpdated()
        refreshNotifications()
      }
    } catch (error) {
      setFailure({
        id: item.id,
        unavailable: open && [404, 409].includes(error.response?.status),
      })
    } finally {
      setPending(null)
    }
  }

  return <ul className="notification-list">
    {items.map(item => <li className={'notification-item' + (item.readAt ? '' : ' notification-unread')} key={item.id}>
      <div className="notification-item-meta">
        <span>{labels[item.cadence]} reflection</span>
        <time dateTime={item.createdAt}>{date.format(new Date(item.createdAt))}</time>
        <span className="notification-read-state">{item.readAt ? 'Read' : 'Unread'}</span>
      </div>
      <h3>{item.title}</h3>
      <p>{item.message}</p>
      <div className="notification-actions">
        <button type="button" className="notification-text" disabled={Boolean(pending)} onClick={() => act(item, true)}>
          View {labels[item.cadence].toLowerCase()} reflection <ArrowUpRight size={15} aria-hidden="true" />
        </button>
        {!preview && !item.readAt && <button type="button" className="notification-text" disabled={Boolean(pending)} onClick={() => act(item, false)}>
          Mark as read
        </button>}
      </div>
      {failure?.id === item.id && <p role="alert" className="notification-alert">
        {failure.unavailable ? <>{destinationFailure} <Link to={item.cadence === 'WEEKLY' ? '/reports/weekly' : '/reports/monthly'}>Browse reflections</Link></>
          : 'Could not complete that action. Try again.'}
      </p>}
    </li>)}
  </ul>
}
