import { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { ArrowUpRight, CalendarDays, CalendarRange } from 'lucide-react'
import { useAuth } from '../auth/AuthProvider.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import { monthlyApi, monthlyPath, weeklyApi, weeklyPath } from './weeklyApi.js'
import { formatMonth, monthlyStatus } from './monthlyDisplay.js'
import { formatWeek, weeklyStatus } from './weeklyDisplay.js'

export default function DashboardReport({ monthly = false }) {
  const { client } = useAuth()
  const api = useMemo(() => (monthly ? monthlyApi : weeklyApi)(client), [client, monthly])
  const availability = useMoodResource(api.availability)
  const report = availability.data
  const label = monthly ? 'monthly' : 'weekly'
  const headingId = 'dashboard-' + label + '-heading'
  const path = monthly ? monthlyPath : weeklyPath
  const status = (monthly ? monthlyStatus : weeklyStatus)[report?.status]
  const Icon = monthly ? CalendarRange : CalendarDays
  return (
    <section className="weekly-dashboard" aria-labelledby={headingId}>
      <div className="dashboard-report-heading">
        <span className={'dashboard-report-icon ' + label}><Icon size={20} strokeWidth={1.7} aria-hidden="true" /></span>
        <div>
          <h2 id={headingId}>{monthly ? 'Monthly reflection' : 'Weekly reflection'}</h2>
          {report && <p className="weekly-date">{(monthly ? formatMonth : formatWeek)(report.period)}</p>}
        </div>
      </div>
      {report && <p className="weekly-note">{status}</p>}
      <Link className="weekly-link weekly-actions" to={report?.id ? path + '/' + report.id : path}>
        {report?.id ? 'Open ' + label + ' report' : 'Go to ' + label + ' reports'} <ArrowUpRight aria-hidden="true" size={15} />
      </Link>
    </section>
  )
}
