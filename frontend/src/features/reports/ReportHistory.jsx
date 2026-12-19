import { useCallback, useState } from 'react'
import { Link } from 'react-router-dom'
import { formatDate } from '../mood/moodDisplay.js'
import useMoodResource from '../mood/useMoodResource.js'
import { weeklyStatus } from './weeklyDisplay.js'

export default function ReportHistory({ api, path, formatPeriod, label, statuses = weeklyStatus }) {
  const [page, setPage] = useState(0)
  const load = useCallback((signal) => api.history(page, signal), [api, page])
  const history = useMoodResource(load)
  return <section className="weekly-card" aria-labelledby="weekly-history">
    <h2 id="weekly-history">Past reflections</h2>
    {history.loading && <p role="status">Loading report history…</p>}
    {history.failed && <p role="alert">Could not load report history. <button className="weekly-link" type="button" onClick={history.reload}>Try again</button></p>}
    {history.data?.items.length === 0 && <p className="weekly-note">Your saved {label} reflections will appear here.</p>}
    {history.data?.items.length > 0 && <ul className="weekly-history">
      {history.data.items.map((row) => <li key={row.id}>
        <div><Link className="weekly-link" to={path + '/' + row.id}>{formatPeriod(row.period)}</Link>
          <p className="weekly-note">{statuses[row.status]}{row.generatedAt && ' · Saved ' + formatDate(row.generatedAt.slice(0, 10))}</p></div>
      </li>)}
    </ul>}
    <div className="weekly-actions">
      {page > 0 && <button className="weekly-btn" onClick={() => setPage(page - 1)}>Newer reports</button>}
      {history.data?.hasNext && <button className="weekly-btn" onClick={() => setPage(page + 1)}>Older reports</button>}
    </div>
  </section>
}
