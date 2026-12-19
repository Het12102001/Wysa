import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import { formatDate } from '../mood/moodDisplay.js'
import useMoodResource from '../mood/useMoodResource.js'
import { weeklyApi, weeklyPath } from './weeklyApi.js'
import { formatWeek, weeklyStatus } from './weeklyDisplay.js'
import WeeklyReportContents from './WeeklyReportContents.jsx'
import './weekly.css'

function History({ api }) {
  const [page, setPage] = useState(0)
  const load = useCallback((signal) => api.history(page, signal), [api, page])
  const history = useMoodResource(load)
  return <section className="weekly-card" aria-labelledby="weekly-history">
    <h2 id="weekly-history">Past reflections</h2>
    {history.loading && <p role="status">Loading report history…</p>}
    {history.failed && <p role="alert">Could not load report history. <button className="weekly-link" type="button" onClick={history.reload}>Try again</button></p>}
    {history.data?.items.length === 0 && <p className="weekly-note">Your saved weekly reflections will appear here.</p>}
    {history.data?.items.length > 0 && <ul className="weekly-history">
      {history.data.items.map((row) => <li key={row.id}>
        <div><Link className="weekly-link" to={weeklyPath + '/' + row.id}>{formatWeek(row.period)}</Link>
          <p className="weekly-note">{weeklyStatus[row.status]}{row.generatedAt && ' · Saved ' + formatDate(row.generatedAt.slice(0, 10))}</p></div>
      </li>)}
    </ul>}
    <div className="weekly-actions">
      {page > 0 && <button className="weekly-btn" onClick={() => setPage(page - 1)}>Newer reports</button>}
      {history.data?.hasNext && <button className="weekly-btn" onClick={() => setPage(page + 1)}>Older reports</button>}
    </div>
  </section>
}

function WeeklyHome({ api }) {
  const latest = useMoodResource(api.availability)
  const navigate = useNavigate()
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
      const result = await api.generate()
      if (result.id) navigate(weeklyPath + '/' + result.id)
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
      <p className="weekly-overview">Revisit your last completed week at your own pace.</p>
    </header>
    <section className="weekly-card" aria-labelledby="latest-week-heading">
      <h2 id="latest-week-heading">{weeklyStatus[report?.status] ?? 'Latest completed week'}</h2>
      {latest.loading && <p role="status">Checking report availability…</p>}
      {latest.failed && <p role="alert">Could not check report availability. <button type="button" className="weekly-link" onClick={latest.reload}>Try again</button></p>}
      {report?.status === 'INSUFFICIENT_DATA' && <p className="weekly-note">Once a completed week has eligible check-ins or conversation activity, you can create a reflection here.</p>}
      {report?.status === 'CONSENT_REQUIRED' && <Link to="/onboarding" className="weekly-link">Review the privacy notice</Link>}
      {report?.status === 'NOT_GENERATED' && <button type="button" className="weekly-btn weekly-btn-primary" disabled={sending} onClick={generate}>
        {sending ? 'Requesting…' : 'Create weekly reflection'}
      </button>}
      {report?.id && <Link className="weekly-btn weekly-btn-primary" to={weeklyPath + '/' + report.id}>Open weekly report</Link>}
      {failure && <p className="weekly-alert" role="alert">{failure}</p>}
    </section>
    {report?.status !== 'CONSENT_REQUIRED' && <History api={api} />}
  </>
}

function WeeklyDetail({ api, id }) {
  const [report, setReport] = useState(null)
  const [issue, setIssue] = useState(null)
  const [version, setVersion] = useState(0)
  const [sending, setSending] = useState(false)
  const [retryError, setRetryError] = useState('')
  const inFlight = useRef(false)
  const opened = useRef(false)
  const engaged = useRef(false)

  useEffect(() => {
    let timer
    let request
    function refresh(clear = false) {
      clearTimeout(timer)
      request?.abort()
      request = new AbortController()
      const { signal } = request
      if (clear) setReport(null)
      api.detail(id, signal).then((data) => {
        if (signal.aborted) return
        setReport(data)
        setIssue(null)
        timer = setTimeout(refresh, data.status === 'PROCESSING' ? 1000 : 15000)
      }).catch((failure) => {
        if (signal.aborted) return
        setReport(null)
        const code = failure.response?.status
        setIssue(code === 401 || code === 403 || code === 404 ? 'access' : 'load')
      })
    }
    function focus() { refresh(true) }
    refresh()
    window.addEventListener('focus', focus)
    return () => { request?.abort(); clearTimeout(timer); window.removeEventListener('focus', focus) }
  }, [api, id, version])

  const show = Boolean(report?.statistics) && ['COMPLETED', 'PARTIAL', 'PROCESSING'].includes(report.status)
  useEffect(() => {
    if (!show || opened.current) return
    opened.current = true
    api.event(id, 'OPENED').catch(() => { opened.current = false })
  }, [api, id, show])

  function engage() {
    if (engaged.current) return
    engaged.current = true
    api.event(id, 'ENGAGED').catch(() => { engaged.current = false })
  }

  async function retry() {
    if (inFlight.current) return
    inFlight.current = true
    setSending(true)
    setRetryError('')
    try {
      const response = await api.retry(id)
      setReport((current) => response.status === 'PROCESSING' && current?.status === 'PARTIAL'
        ? { ...response, statistics: current.statistics }
        : response)
      if (response.status !== 'INSUFFICIENT_DATA') setVersion((value) => value + 1)
    } catch (failure) {
      const delay = Number(failure.response?.headers?.['retry-after'])
      setRetryError(delay > 0 ? 'Try again in ' + delay + ' seconds.' : 'Could not retry this report. Try again shortly.')
    } finally {
      inFlight.current = false
      setSending(false)
    }
  }

  return <>
    <header className="weekly-hero">
      <Link className="weekly-link" to={weeklyPath}>All weekly reflections</Link>
      {report && <p className="weekly-date mt-3">{formatWeek(report.period)} · {report.period.timezone}</p>}
      <h1>Your weekly reflection</h1>
      {show && report.reflection && <p className="weekly-overview">{report.reflection.overview}</p>}
    </header>
    {!report && !issue && <p className="weekly-card" role="status">Loading your weekly reflection…</p>}
    {issue && <section className="weekly-card">
      <p role="alert">{issue === 'access' ? 'This report is unavailable.' : 'Could not load this report.'}</p>
      {issue === 'load' && <button className="weekly-btn" onClick={() => setVersion((value) => value + 1)}>Try again</button>}
    </section>}
    {report && report.status !== 'COMPLETED' && <section className="weekly-card">
      <h2>{weeklyStatus[report.status]}</h2>
      {report.status === 'PROCESSING' && <p role="status">Preparing your weekly reflection…</p>}
      {report.status === 'STALE' && <p className="weekly-note">Create a fresh reflection to use the data that is available now.</p>}
      {report.status === 'INSUFFICIENT_DATA' && <p className="weekly-note">There is no longer enough information for this week.</p>}
      {report.status === 'PARTIAL' && <p className="weekly-note">{report.retryable
        ? 'Your statistics are available. Personalized reflections are temporarily unavailable.'
        : 'This report shows the information available for this week. A personalized reflection is unavailable.'}</p>}
      {report.retryable && <button className="weekly-btn" disabled={sending} onClick={retry}>
        {report.status === 'STALE' ? 'Regenerate reflection' : 'Retry reflection'}
      </button>}
      {retryError && <p role="alert" className="weekly-alert">{retryError}</p>}
    </section>}
    {show && <WeeklyReportContents report={report} api={api} engage={engage} />}
  </>
}

export default function WeeklyReportsPage() {
  const { client } = useAuth()
  const { reportId } = useParams()
  const api = useMemo(() => weeklyApi(client), [client])
  return <div className="weekly-shell">
    <header className="weekly-top"><Brand /><nav aria-label="Workspace">
      <Link to="/dashboard">Dashboard</Link><Link to="/mood">Mood</Link><Link to="/chat">Chat</Link><Link to="/settings">Settings</Link>
    </nav></header>
    <main className="weekly-main">{reportId ? <WeeklyDetail key={reportId} id={reportId} api={api} /> : <WeeklyHome api={api} />}</main>
  </div>
}
