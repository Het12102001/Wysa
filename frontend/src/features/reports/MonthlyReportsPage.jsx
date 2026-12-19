import { useCallback, useMemo, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { Brand } from '../auth/AuthLayout.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import ReportDetail from './ReportDetail.jsx'
import ReportHistory from './ReportHistory.jsx'
import MonthlyReportContents from './MonthlyReportContents.jsx'
import { monthlyApi, monthlyPath, weeklyPath } from './weeklyApi.js'
import { formatMonth, monthOptions, monthlyStatus } from './monthlyDisplay.js'
import NotificationBell from '../notifications/NotificationBell.jsx'
import './weekly.css'
import './monthly.css'

function MonthSelector({ latest, selected, change }) {
  if (!latest) return null
  const options = monthOptions(latest.period.start)
  const unsupported = selected && !options.some(option => option.month === selected)
  return <label className="monthly-selector">
    Report month
    <select value={selected || options[0].month} onChange={(event) => change(event.target.value)}>
      {unsupported && <option value={selected}>Older saved month</option>}
      {options.map(option => <option key={option.month} value={option.month}>{option.label}</option>)}
    </select>
  </label>
}

function MonthHome({ api, latest }) {
  const [params, setParams] = useSearchParams()
  const chosen = params.get('month') ?? ''
  const navigate = useNavigate()
  const { state } = useLocation()
  const inFlight = useRef(false)
  const [pending, setPending] = useState(false)
  const [issue, setIssue] = useState('')
  const load = useCallback((signal) => chosen ? api.availability(signal, chosen) : Promise.resolve(null), [api, chosen])
  const selected = useMoodResource(load)
  const availability = chosen ? selected : latest
  const report = availability.data

  function choose(month) {
    setIssue('')
    setParams(month === latest.data?.period.start.slice(0, 7) ? {} : { month })
  }

  async function generate() {
    if (inFlight.current) return
    inFlight.current = true
    setPending(true)
    setIssue('')
    try {
      const result = await api.generate(chosen)
      if (result.id) navigate(monthlyPath + '/' + result.id, { state })
      else availability.replace(result)
    } catch {
      setIssue('Could not request the monthly report. Try again shortly.')
    } finally {
      inFlight.current = false
      setPending(false)
    }
  }

  return <>
    <header className="weekly-hero monthly-hero">
      <h1>Monthly reflections</h1>
      <p className="weekly-overview">Revisit the moments, routines, and concerns you recorded over a full calendar month.</p>
      <MonthSelector latest={latest.data} selected={chosen} change={choose} />
    </header>
    <section className="weekly-card" aria-labelledby="monthly-availability">
      {report && <p className="weekly-date">{formatMonth(report.period)}</p>}
      <h2 id="monthly-availability">{monthlyStatus[report?.status] ?? 'Report availability'}</h2>
      {availability.loading && <p role="status">Checking this month…</p>}
      {availability.failed && <p role="alert">Could not check this month. <button type="button" className="weekly-link" onClick={availability.reload}>Try again</button></p>}
      {report?.status === 'INSUFFICIENT_DATA' && <p className="weekly-note">This month needs a mood check-in or eligible conversation activity before a reflection can be created.</p>}
      {report?.status === 'CONSENT_REQUIRED' && <Link to="/onboarding" className="weekly-link">Review the privacy notice</Link>}
      {report?.status === 'NOT_GENERATED' && <button className="weekly-btn weekly-btn-primary" type="button" disabled={pending} onClick={generate}>
        {pending ? 'Requesting…' : 'Create monthly reflection'}
      </button>}
      {report?.id && <Link className="weekly-btn weekly-btn-primary" to={monthlyPath + '/' + report.id} state={state}>Open monthly report</Link>}
      {issue && <p role="alert" className="weekly-alert">{issue}</p>}
    </section>
    {report?.status !== 'CONSENT_REQUIRED' && <ReportHistory api={api} path={monthlyPath} formatPeriod={formatMonth} label="monthly" statuses={monthlyStatus} />}
  </>
}

export default function MonthlyReportsPage() {
  const { client } = useAuth()
  const { reportId } = useParams()
  const navigate = useNavigate()
  const api = useMemo(() => monthlyApi(client), [client])
  const latest = useMoodResource(api.availability)
  return <div className="weekly-shell monthly-shell">
    <header className="weekly-top"><Brand /><nav aria-label="Workspace">
      <Link to="/dashboard">Dashboard</Link><Link to={weeklyPath}>Weekly</Link><Link to="/mood">Mood</Link><Link to="/settings">Settings</Link><NotificationBell />
    </nav></header>
    <main className="weekly-main">
      {reportId
        ? <ReportDetail key={reportId} id={reportId} api={api} path={monthlyPath} label="monthly" formatPeriod={formatMonth} statuses={monthlyStatus}
            Contents={MonthlyReportContents} selector={(period) => <MonthSelector latest={latest.data} selected={period?.start.slice(0, 7)}
              change={(month) => navigate(monthlyPath + '?month=' + month)} />} />
        : <MonthHome api={api} latest={latest} />}
    </main>
  </div>
}
