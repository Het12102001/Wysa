import { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { ArrowUpRight } from 'lucide-react'
import { useAuth } from '../auth/AuthProvider.jsx'
import useMoodResource from '../mood/useMoodResource.js'
import { weeklyApi, weeklyPath } from './weeklyApi.js'
import { formatWeek, weeklyStatus } from './weeklyDisplay.js'
import './weekly.css'

export default function DashboardWeeklyReport() {
  const { client } = useAuth()
  const api = useMemo(() => weeklyApi(client), [client])
  const availability = useMoodResource(api.availability)
  const report = availability.data
  return (
    <section className="weekly-dashboard" aria-labelledby="dashboard-weekly-heading">
      {report && <p className="weekly-date">{formatWeek(report.period)}</p>}
      <h2 id="dashboard-weekly-heading">Weekly reflection</h2>
      {report && <p className="weekly-note">{weeklyStatus[report.status]}</p>}
      <Link className="weekly-link weekly-actions" to={report?.id ? weeklyPath + '/' + report.id : weeklyPath}>
        {report?.id ? 'Open weekly report' : 'Go to weekly reports'} <ArrowUpRight aria-hidden="true" size={15} />
      </Link>
    </section>
  )
}
