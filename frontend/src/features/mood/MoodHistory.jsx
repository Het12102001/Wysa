import { useEffect, useRef, useState } from 'react'
import { formatDate, moodAt, offsetDate } from './moodDisplay.js'

export default function MoodHistory({ api, today, remove, edit }) {
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(true)
  const [failed, setFailed] = useState(false)
  const busy = useRef(false)
  const request = useRef(null)

  useEffect(() => {
    load(0)
    return () => request.current?.abort()
  }, [api, today])

  async function load(page) {
    if (page > 0 && busy.current) return
    request.current?.abort()
    const controller = new AbortController()
    request.current = controller
    busy.current = true
    setLoading(true)
    setFailed(false)
    try {
      const next = await api.history({ from: offsetDate(today, -29), to: today, page, size: 10 }, controller.signal)
      if (!controller.signal.aborted) setData((previous) => ({
        ...next,
        items: page === 0 ? next.items : [...previous.items, ...next.items.filter((item) => !previous.items.some((row) => row.id === item.id))],
      }))
    } catch {
      if (!controller.signal.aborted) setFailed(true)
    } finally {
      if (!controller.signal.aborted) {
        busy.current = false
        setLoading(false)
      }
    }
  }

  return (
    <section className="mood-panel mood-history" id="history" tabIndex={-1} aria-labelledby="mood-history-heading">
      <div className="mood-panel-head">
        <div><h2 id="mood-history-heading">Recent check-ins</h2><p className="mood-muted">Entries from the past 30 days.</p></div>
      </div>
      {loading && <p role="status" className="mood-muted">Loading mood history…</p>}
      {failed && <p role="alert" className="mood-alert">Could not load mood history.{' '}
        <button type="button" className="mood-link" onClick={() => load(data ? data.page + 1 : 0)}>Try again</button></p>}
      {data?.items.length === 0 && <p className="mood-placeholder">Your recent check-ins will appear here.</p>}
      {data?.items.length > 0 && (
        <ul className="mood-history-list">
          {data.items.map((entry) => {
            const { Icon, label } = moodAt(entry.moodScore)
            return <li key={entry.id}>
              <span className="mood-history-icon" data-score={entry.moodScore}><Icon size={22} aria-hidden="true" /></span>
              <div><h3>{label}</h3><time dateTime={entry.entryDate}>{formatDate(entry.entryDate)}</time>
                {entry.note && <p className="mood-note-text">{entry.note}</p>}</div>
              <div className="mood-entry-actions">
                {entry.entryDate === today && <button type="button" className="mood-link" onClick={edit}>Edit today</button>}
                <button type="button" className="mood-link mood-delete" onClick={() => remove(entry)}
                  aria-label={'Delete check-in for ' + formatDate(entry.entryDate)}>Delete</button>
              </div>
            </li>
          })}
        </ul>
      )}
      {data?.hasNext && !failed && <button type="button" className="mood-secondary" disabled={loading}
        onClick={() => load(data.page + 1)}>Load older check-ins</button>}
    </section>
  )
}
