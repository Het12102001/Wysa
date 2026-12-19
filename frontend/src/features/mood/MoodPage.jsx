import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import NotificationBell from '../notifications/NotificationBell.jsx'
import { moodApi } from './moodApi.js'
import useMoodResource from './useMoodResource.js'
import MoodCheckIn from './MoodCheckIn.jsx'
import MoodCalendar from './MoodCalendar.jsx'
import MoodTrends from './MoodTrends.jsx'
import MoodHistory from './MoodHistory.jsx'
import MoodDeleteDialog from './MoodDeleteDialog.jsx'

export default function MoodPage() {
  const { client } = useAuth()
  const { hash } = useLocation()
  const api = useMemo(() => moodApi(client), [client])
  const today = useMoodResource(api.today)
  const date = today.data?.entryDate
  const [revision, setRevision] = useState(0)
  const [deleting, setDeleting] = useState(null)
  const [feedback, setFeedback] = useState('')

  useEffect(() => {
    if (hash === '#history' && date) document.getElementById('history')?.focus()
  }, [hash, date])

  const refreshViews = useCallback(() => setRevision((version) => version + 1), [])

  function edit() {
    document.getElementById('mood-check-in')?.focus()
  }

  async function remove(entry) {
    await api.remove(entry.id)
    if (today.data.entry?.id === entry.id) today.replace({ ...today.data, entry: null })
    setDeleting(null)
    setFeedback('The check-in was deleted.')
    refreshViews()
  }

  return (
    <div className="mood-shell">
      <header className="mood-top"><Brand /><nav aria-label="Workspace">
        <Link to="/dashboard">Dashboard</Link><Link to="/chat">Chat</Link><Link to="/settings">Settings</Link><NotificationBell />
      </nav></header>
      <main className="mood-main">
        <header className="mood-page-heading"><h1>Mood tracker</h1>
          <p>Record how you feel and revisit your own check-ins over time.</p></header>
        {feedback && <p role="status" className="mood-feedback">{feedback}</p>}
        <MoodCheckIn resource={today} api={api} onSaved={() => { setFeedback(''); refreshViews() }} />
        {date && <>
          <div className="mood-data-grid">
            <MoodTrends api={api} today={date} revision={revision} />
            <MoodCalendar api={api} today={date} revision={revision} remove={setDeleting} edit={edit} />
          </div>
          <MoodHistory key={date + ':' + revision} api={api} today={date} remove={setDeleting} edit={edit} />
        </>}
      </main>
      {deleting && <MoodDeleteDialog entry={deleting} close={() => setDeleting(null)} remove={remove} />}
    </div>
  )
}
