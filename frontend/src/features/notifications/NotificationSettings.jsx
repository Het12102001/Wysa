import { useMemo, useState } from 'react'
import useMoodResource from '../mood/useMoodResource.js'
import { notificationApi, refreshNotifications } from './notificationApi.js'
import './notifications.css'

const flags = [
  ['weekly', 'Weekly reflection reminders'],
  ['monthly', 'Monthly reflection reminders'],
  ['inApp', 'In-app delivery'],
  ['email', 'Email delivery'],
]
const times = [
  ['deliveryTime', 'Preferred local delivery time'],
  ['quietStart', 'Quiet hours start'],
  ['quietEnd', 'Quiet hours end'],
]

function NotificationForm({ api, initial, onSaved }) {
  const [values, setValues] = useState(initial)
  const [status, setStatus] = useState(null)
  const [saving, setSaving] = useState(false)
  const emailAvailable = values.emailVerified && values.emailConfigured

  function change(name, value) {
    setStatus(null)
    setValues(previous => ({ ...previous, [name]: value }))
  }

  async function save(event) {
    event.preventDefault()
    setSaving(true)
    setStatus(null)
    try {
      const payload = Object.fromEntries([...flags, ...times].map(([name]) => [name, values[name]]))
      const saved = await api.savePreferences(payload)
      setValues(saved)
      onSaved(saved)
      setStatus({ text: 'Notification preferences saved.' })
      refreshNotifications()
    } catch (failure) {
      const invalidTime = failure.response?.data?.fieldErrors?.deliveryTime
      setStatus({ error: true, text: invalidTime ?? 'Could not save notification preferences. Check your choices and try again.' })
    } finally {
      setSaving(false)
    }
  }

  return <form onSubmit={save} aria-busy={saving} className="notification-form">
    <p>Schedule timezone <strong>{values.timezone}</strong>. Change it in Preferences above.</p>
    <fieldset disabled={saving}>
      <legend>Reminders and delivery</legend>
      {flags.map(([name, label]) => <label key={name}>
        <input type="checkbox" checked={values[name]} disabled={name === 'email' && !emailAvailable && !values.email}
          onChange={event => change(name, event.target.checked)} />
        {label}
      </label>)}
      {!emailAvailable && <p className="workspace-hint">Email delivery requires a verified address and an enabled email service.</p>}
    </fieldset>
    <fieldset disabled={saving}>
      <legend>Delivery schedule</legend>
      <div className="notification-times">
        {times.map(([name, label]) => <label key={name}>
          {label}
          <input type="time" step="60" required value={values[name]?.slice(0, 5) ?? ''}
            onChange={event => change(name, event.target.value)} />
        </label>)}
      </div>
      <p className="workspace-hint">Quiet hours can run overnight. Matching start and end times turn quiet hours off.</p>
    </fieldset>
    <button type="submit" className="workspace-action" disabled={saving}>{saving ? 'Saving…' : 'Save notification preferences'}</button>
    {status && <p className="workspace-message" role={status.error ? 'alert' : 'status'}>{status.text}</p>}
  </form>
}

export default function NotificationSettings({ client, timezone, onSaved }) {
  const api = useMemo(() => notificationApi(client), [client])
  const resource = useMoodResource(api.preferences)
  return <section id="notification-preferences" className="workspace-card" aria-labelledby="notification-settings-heading">
    <h2 id="notification-settings-heading">Report notifications</h2>
    {resource.loading && <p role="status">Loading notification preferences…</p>}
    {resource.failed && <p role="alert">Could not load notification preferences. <button onClick={resource.reload} className="notification-text">Try again</button></p>}
    {resource.data && <NotificationForm api={api} initial={{ ...resource.data, timezone }} key={timezone}
      onSaved={saved => { resource.replace(saved); onSaved(saved) }} />}
  </section>
}
