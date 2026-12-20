import { useCallback, useEffect, useMemo, useState } from 'react'
import { useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import AppFrame from '../../components/AppFrame.jsx'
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
    <AppFrame title="Mood tracker" contentClass="app-page mood-shell">
      <header className="app-page-heading">
        <h1>Mood tracker</h1>
        <p>Check in with yourself and see how your mood changes over time.</p>
      </header>
      {feedback && <p role="status" className="mood-feedback">{feedback}</p>}
      <div className="mood-main">
        <MoodCheckIn resource={today} api={api} onSaved={() => { setFeedback(''); refreshViews() }} />
        {date && <>
          <MoodCalendar api={api} today={date} revision={revision} remove={setDeleting} edit={edit} />
          <MoodTrends api={api} today={date} revision={revision} />
          <MoodHistory key={date + ':' + revision} api={api} today={date} remove={setDeleting} edit={edit} />
        </>}
      </div>
      {deleting && <MoodDeleteDialog entry={deleting} close={() => setDeleting(null)} remove={remove} />}
    </AppFrame>
  )
}
