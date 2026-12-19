import { useEffect, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { notificationApi } from '../notifications/notificationApi.js'
import { weeklyStatus } from './weeklyDisplay.js'

export default function ReportDetail({ api, id, path, label, formatPeriod, Contents, selector, statuses = weeklyStatus }) {
  const { client } = useAuth()
  const notification = useLocation().state?.notification
  const [report, setReport] = useState(null)
  const [issue, setIssue] = useState(null)
  const [version, setVersion] = useState(0)
  const [sending, setSending] = useState(false)
  const [retryError, setRetryError] = useState('')
  const inFlight = useRef(false)
  const opened = useRef(false)
  const tracked = useRef(new Set())
  const attributed = useRef(false)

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

  useEffect(() => {
    if (!show || !notification || attributed.current) return
    attributed.current = true
    notificationApi(client).attributed(notification.id, notification.channel, id)
      .catch(() => { attributed.current = false })
  }, [client, id, notification, show])

  function track(type) {
    if (tracked.current.has(type)) return
    tracked.current.add(type)
    api.event(id, type).catch(() => tracked.current.delete(type))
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
    <header className={"weekly-hero" + (label === "monthly" ? " monthly-hero" : "")}>
      <Link className="weekly-link" to={path}>All {label} reflections</Link>
      {selector?.(report?.period)}
      {report && <p className="weekly-date mt-3">{formatPeriod(report.period)} · {report.period.timezone}</p>}
      <h1>Your {label} reflection</h1>
      {show && report.reflection && <p className="weekly-overview">{report.reflection.overview}</p>}
    </header>
    {!report && !issue && <p className="weekly-card" role="status">Loading your {label} reflection…</p>}
    {issue && <section className="weekly-card">
      <p role="alert">{issue === 'access' ? 'This report is unavailable.' : 'Could not load this report.'}</p>
      {issue === 'load' && <button className="weekly-btn" onClick={() => setVersion((value) => value + 1)}>Try again</button>}
    </section>}
    {report && report.status !== 'COMPLETED' && <section className="weekly-card">
      <h2>{statuses[report.status]}</h2>
      {report.status === 'PROCESSING' && <p role="status">Preparing your {label} reflection…</p>}
      {report.status === 'STALE' && <p className="weekly-note">Create a fresh reflection to use the data that is available now.</p>}
      {report.status === 'INSUFFICIENT_DATA' && <p className="weekly-note">There is no longer enough information for this {label === "monthly" ? "month" : "week"}.</p>}
      {report.status === 'PARTIAL' && <p className="weekly-note">{report.retryable
        ? 'Your statistics are available. Personalized reflections are temporarily unavailable.'
        : 'This report shows the information available for this period. A personalized reflection is unavailable.'}</p>}
      {report.retryable && <button className="weekly-btn" disabled={sending} onClick={retry}>
        {report.status === 'STALE' ? 'Regenerate reflection' : 'Retry reflection'}
      </button>}
      {retryError && <p role="alert" className="weekly-alert">{retryError}</p>}
    </section>}
    {show && <Contents report={report} api={api} engage={() => track("ENGAGED")} compare={() => track("COMPARISON_VIEWED")} />}
  </>
}
