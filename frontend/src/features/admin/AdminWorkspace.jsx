import { useCallback, useMemo, useState } from 'react'
import { Activity, ArrowLeft, Bell, Bot, CalendarDays, ChartColumn, Funnel, Grid2X2, History, LayoutDashboard, Server, Sprout, Users, Waypoints } from 'lucide-react'
import { Link, NavLink, useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { adminApi } from './adminApi.js'
import AdminAccounts, { AuditHistory } from './AdminAccounts.jsx'
import { AnalyticsTable, FunnelChart, MetricCards, ResourceState, TrendChart } from './AdminVisuals.jsx'
import useAdminResource from './useAdminResource.js'

const sections = [
  { key: 'overview', label: 'Overview', icon: LayoutDashboard, description: 'Acquisition, activation, participation, report engagement, and AI reliability.' },
  { key: 'users', label: 'User management', icon: Users, description: 'Review account access and manage suspensions.' },
  { key: 'acquisition', label: 'Acquisition', icon: CalendarDays, description: 'Track registration volume and cumulative growth over time.' },
  { key: 'activation', label: 'Activation', icon: Waypoints, description: 'Follow measured participants through the first seven days.' },
  { key: 'engagement', label: 'Engagement', icon: Activity, description: 'See how many measured users returned to meaningful product actions.' },
  { key: 'retention', label: 'Retention', icon: Grid2X2, description: 'Compare mature registration cohorts across observation windows.' },
  { key: 'features', label: 'Feature adoption', icon: ChartColumn, description: 'Compare reach and repeated use within each measured feature.' },
  { key: 'reports', label: 'Report analytics', icon: ChartColumn, description: 'Track eligible periods, report use, and current feedback by cadence.' },
  { key: 'funnels', label: 'Report conversion', icon: Funnel, description: 'Follow the same measured report periods through each stage.' },
  { key: 'notifications', label: 'Notification analytics', icon: Bell, description: 'Measure reminder delivery and attributed report use.' },
  { key: 'ai-performance', label: 'AI performance', icon: Bot, description: 'Review recorded request outcomes and latency by feature.' },
  { key: 'system-health', label: 'System health', icon: Server, description: 'Check connectivity, worker activity, and recent operating signals.' },
  { key: 'audit-history', label: 'Audit history', icon: History, description: 'Review administrative account status actions.' },
]
const nonAnalytics = new Set(['users', 'system-health', 'audit-history'])
const syntheticDemo = import.meta.env.DEV && import.meta.env.VITE_ADMIN_DEMO === 'true'
const millisPerDay = 86400000

function utcDate(daysAgo = 0) {
  return new Date(Date.now() - daysAgo * millisPerDay).toISOString().slice(0, 10)
}

function preset(days) {
  return { start: utcDate(days), end: utcDate() }
}

function DateFilter({ range, onChange }) {
  const [mode, setMode] = useState('30')
  const [draft, setDraft] = useState(range)
  const [error, setError] = useState('')

  function select(event) {
    const value = event.target.value
    setMode(value)
    setError('')
    if (value === 'custom') setDraft(range)
    else onChange(preset(Number(value)))
  }

  function apply(event) {
    event.preventDefault()
    const days = (Date.parse(draft.end) - Date.parse(draft.start)) / millisPerDay
    if (!Number.isFinite(days) || days < 7 || days > 90 || draft.end > utcDate() || draft.start < utcDate(730)) {
      setError('Choose 7 to 90 completed UTC days within the last two years.')
      return
    }
    setError('')
    onChange(draft)
  }

  return <form className="admin-filters" onSubmit={apply}>
    <label>Date range <select value={mode} onChange={select}>
      <option value="7">Last 7 days</option><option value="30">Last 30 days</option><option value="90">Last 90 days</option>
      <option value="custom">Custom range</option>
    </select></label>
    {mode === 'custom' && <>
      <label>Start date<input type="date" required max={utcDate()} value={draft.start} onChange={event => setDraft({ ...draft, start: event.target.value })} /></label>
      <label>Ends before<input type="date" required max={utcDate()} value={draft.end} onChange={event => setDraft({ ...draft, end: event.target.value })} /></label>
      <button className="admin-btn admin-primary" type="submit">Apply dates</button>
    </>}
    <span className="admin-date-context">UTC · {range.start} through {new Date(Date.parse(range.end) - millisPerDay).toISOString().slice(0, 10)}</span>
    {error && <p role="alert" className="admin-error">{error}</p>}
  </form>
}

function AnalyticsPage({ api, section, range, cadence, channel }) {
  const { start, end } = range
  const load = useCallback(signal => {
    const params = { start, end }
    if (section === 'overview') return api.overview(params, signal)
    return api.analytics(section, { ...params, cadence, channel }, signal)
  }, [api, cadence, channel, end, section, start])
  const resource = useAdminResource(load)
  const result = resource.data
  if (!result) return <ResourceState resource={resource} label="analytics" />
  const partial = section !== 'acquisition' && result.trackingSince && start <= result.trackingSince.slice(0, 10)
  return <>
    {partial && <p className="admin-panel admin-muted" role="status">This range includes dates before full product measurement began. Historical gaps are shown as unavailable.</p>}
    <MetricCards metrics={result.metrics} />
    <div className="admin-chart-grid">{result.charts.map(chart => <TrendChart key={chart.title} chart={chart} />)}</div>
    {result.tables.map(table => <AnalyticsTable key={table.title} table={table} />)}
    <div className="admin-chart-grid">{result.funnels.map(funnel => <FunnelChart key={funnel.title} funnel={funnel} />)}</div>
    {(result.notes.length > 0 || result.trackingSince) && <section className="admin-panel admin-notes">
      <h2>Interpreting these metrics</h2>
      {result.notes.map(note => <p key={note}>{note}</p>)}
      {section !== 'acquisition' && result.trackingSince && <p>Prospective measurement began {result.trackingSince.slice(0, 10)} UTC.</p>}
    </section>}
  </>
}

const stateLabels = { HEALTHY: 'Healthy', DEGRADED: 'Degraded', UNAVAILABLE: 'Unavailable', NOT_CONFIGURED: 'Not configured', UNKNOWN: 'Unknown' }

function HealthPage({ api }) {
  const resource = useAdminResource(api.health)
  if (!resource.data) return <ResourceState resource={resource} label="system health" />
  return <>
    <section className="admin-panel">
      <div className="admin-panel-heading"><h2>Service status</h2><button className="admin-btn" onClick={resource.retry}>Refresh health</button></div>
      <ul className="admin-health-list">
        {resource.data.checks.map(check => <li key={check.component}>
          <div><strong>{check.component}</strong><p className="admin-muted">{check.detail}</p></div>
          <span className={'admin-tag admin-' + check.state.toLowerCase()}>{stateLabels[check.state]}</span>
        </li>)}
      </ul>
      <p className="admin-muted">Checked {resource.data.checkedAt.slice(0, 19).replace('T', ' ')} UTC</p>
    </section>
    <section className="admin-panel">
      <h2>Recent operational failures</h2>
      {resource.data.failures.length === 0 ? <p className="admin-empty">No failure records are available for the last 24 hours.</p>
        : <div className="admin-table-wrap"><table className="admin-table">
          <thead><tr><th scope="col">Feature</th><th scope="col">Category</th><th scope="col">Occurrences</th></tr></thead>
          <tbody>{resource.data.failures.map(failure => <tr key={failure.feature + failure.category}>
            <th scope="row">{failure.feature.toLowerCase()}</th>
            <td>{failure.category.replaceAll('_', ' ').toLowerCase()}</td><td>{failure.count}</td>
          </tr>)}</tbody></table></div>}
    </section>
  </>
}

function AdminContent({ api, user }) {
  const { pathname } = useLocation()
  const section = sections.find(item => item.key === (pathname.split('/')[2] || 'overview'))
  const [range, setRange] = useState(() => preset(30))
  const [cadence, setCadence] = useState('ALL')
  const [channel, setChannel] = useState('ALL')
  const key = section?.key
  const dated = key && !nonAnalytics.has(key)

  return <div className="admin-shell">
    <a className="admin-skip" href="#admin-content">Skip to admin content</a>
    <aside className="admin-sidebar">
      <Link className="admin-brand" to="/admin"><span><Sprout size={22} aria-hidden="true" /></span><div>MindReflect AI<small>Admin workspace</small></div></Link>
      <nav aria-label="Admin workspace">
        {sections.map(({ key: sectionKey, label, icon: Icon }) => <NavLink key={sectionKey} end={sectionKey === 'overview'}
          to={sectionKey === 'overview' ? '/admin' : '/admin/' + sectionKey}>
          <Icon size={17} strokeWidth={1.7} aria-hidden="true" />{label}
        </NavLink>)}
      </nav>
      <Link className="admin-return" to="/dashboard"><ArrowLeft size={16} aria-hidden="true" /> Back to app</Link>
    </aside>
    <main className="admin-main" id="admin-content" tabIndex={-1}>
      <header className="admin-heading">
        <div><h1>{section?.label ?? 'Page unavailable'}</h1>
          {section && <p>{section.description}</p>}
        </div>
        {syntheticDemo && <span className="admin-demo">Synthetic demo data</span>}
      </header>
      {dated && <DateFilter range={range} onChange={setRange} />}
      {['reports', 'funnels', 'notifications'].includes(key) && <div className="admin-filters admin-scopes">
        <label>Report cadence <select value={cadence} onChange={event => setCadence(event.target.value)}>
          <option value="ALL">Weekly and monthly</option><option value="WEEKLY">Weekly</option><option value="MONTHLY">Monthly</option>
        </select></label>
        {key === 'notifications' && <label>Delivery channel <select value={channel} onChange={event => setChannel(event.target.value)}>
          <option value="ALL">All channels</option><option value="IN_APP">In-app</option><option value="EMAIL">Email</option>
        </select></label>}
      </div>}
      {dated && <AnalyticsPage key={key} api={api} section={key} range={range}
        cadence={['reports', 'funnels', 'notifications'].includes(key) ? cadence : 'ALL'}
        channel={key === 'notifications' ? channel : 'ALL'} />}
      {key === 'users' && <AdminAccounts api={api} self={user.id} />}
      {key === 'system-health' && <HealthPage api={api} />}
      {key === 'audit-history' && <AuditHistory api={api} />}
      {!section && <Link className="admin-link-button" to="/admin">Return to overview</Link>}
    </main>
  </div>
}

export default function AdminWorkspace() {
  const { user, client } = useAuth()
  const api = useMemo(() => adminApi(client), [client])
  if (user?.role !== 'ADMIN') return <main className="admin-denied" role="alert">
    <h1>Administrator access required</h1><p>Your account cannot open the admin workspace.</p>
    <Link className="admin-btn" to="/dashboard">Back to dashboard</Link>
  </main>
  return <AdminContent api={api} user={user} />
}
