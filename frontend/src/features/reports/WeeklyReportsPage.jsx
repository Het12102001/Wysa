import { useCallback, useMemo, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import { weeklyApi, weeklyPath } from './weeklyApi.js'
import { formatWeek, weeklyStatus } from './weeklyDisplay.js'
import WeeklyReportContents from './WeeklyReportContents.jsx'
import ReportDetail from './ReportDetail.jsx'
import ReportHistory from './ReportHistory.jsx'
import NotificationBell from '../notifications/NotificationBell.jsx'
import './weekly.css'

function WeeklyHome({ api }) {
  const [query] = useSearchParams()
  const weekStart = query.get('weekStart') ?? ''
  const load = useCallback(signal => api.availability(signal, weekStart), [api, weekStart])
  const latest = useMoodResource(load)
  const navigate = useNavigate()
  const { state } = useLocation()
  const waiting = useRef(false)
  const [sending, setSending] = useState(false)
  const [failure, setFailure] = useState('')
  const report = latest.data

  async function generate() {
    if (waiting.current) return
    waiting.current = true
    setSending(true)
    setFailure('')
    try {
      const result = await api.generate(weekStart)
      if (result.id) navigate(weeklyPath + '/' + result.id, { state })
      else latest.replace(result)
    } catch {
      setFailure('The report could not be requested. Try again shortly.')
    } finally {
      waiting.current = false
      setSending(false)
    }
  }

  return <>
    <header className="weekly-hero">
      {report && <p className="weekly-date">{formatWeek(report.period)}</p>}
      <h1>Weekly reflections</h1>
      <p className="weekly-overview">{weekStart ? 'Revisit this completed week at your own pace.' : 'Revisit your last completed week at your own pace.'}</p>
    </header>
    <section className="weekly-card" aria-labelledby="latest-week-heading">
      <h2 id="latest-week-heading">{weeklyStatus[report?.status] ?? 'Latest completed week'}</h2>
      {latest.loading && <p role="status">Checking report availability…</p>}
      {latest.failed && <p role="alert">Could not check report availability. <button type="button" className="weekly-link" onClick={latest.reload}>Try again</button></p>}
      {weekStart && <Link to={weeklyPath} className="weekly-link">View the latest week</Link>}
      {report?.status === 'INSUFFICIENT_DATA' && <p className="weekly-note">Once a completed week has eligible check-ins or conversation activity, you can create a reflection here.</p>}
      {report?.status === 'CONSENT_REQUIRED' && <Link to="/onboarding" className="weekly-link">Review the privacy notice</Link>}
      {report?.status === 'NOT_GENERATED' && <button type="button" className="weekly-btn weekly-btn-primary" disabled={sending} onClick={generate}>
        {sending ? 'Requesting…' : 'Create weekly reflection'}
      </button>}
      {report?.id && <Link className="weekly-btn weekly-btn-primary" to={weeklyPath + '/' + report.id} state={state}>Open weekly report</Link>}
      {failure && <p className="weekly-alert" role="alert">{failure}</p>}
    </section>
    {report?.status !== 'CONSENT_REQUIRED' && <ReportHistory api={api} path={weeklyPath} formatPeriod={formatWeek} label="weekly" />}
  </>
}

export default function WeeklyReportsPage() {
  const { client } = useAuth()
  const { reportId } = useParams()
  const api = useMemo(() => weeklyApi(client), [client])
  return <div className="weekly-shell">
    <header className="weekly-top"><Brand /><nav aria-label="Workspace">
      <Link to="/dashboard">Dashboard</Link><Link to="/reports/monthly">Monthly</Link><Link to="/mood">Mood</Link><Link to="/chat">Chat</Link><Link to="/settings">Settings</Link><NotificationBell />
    </nav></header>
    <main className="weekly-main">{reportId ? <ReportDetail key={reportId} id={reportId} api={api} path={weeklyPath} label="weekly"
      formatPeriod={formatWeek} Contents={WeeklyReportContents} /> : <WeeklyHome api={api} />}</main>
  </div>
}
