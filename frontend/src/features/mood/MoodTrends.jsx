import { useCallback, useState } from 'react'
import { ChartNoAxesCombined } from 'lucide-react'
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { formatDate, moodAt, moods, offsetDate } from './moodDisplay.js'
import useMoodResource from './useMoodResource.js'

const dates = { month: 'short', day: 'numeric' }

function TrendTooltip({ active, label, payload }) {
  if (!active || !label) return null
  const mood = moodAt(payload?.[0]?.value)
  return <p className="mood-tooltip" role="status">{formatDate(label, dates)} · {mood?.label ?? 'No check-in'}</p>
}

export function MoodTrendChart({ data }) {
  return (
    <div className="mood-chart" role="group" aria-label="Mood trend from 1 to 5">
      <ResponsiveContainer width="100%" height="100%" initialDimension={{ width: 320, height: 208 }}>
        <LineChart data={data} accessibilityLayer aria-label="Mood trend from 1 to 5"
          margin={{ top: 10, right: 16, bottom: 0, left: 4 }}>
          <CartesianGrid vertical={false} stroke="#dbe4d9" />
          <XAxis dataKey="date" tickFormatter={(value) => formatDate(value, dates)} minTickGap={18}
            tick={{ fontSize: 11, fill: '#50675a' }} axisLine={false} tickLine={false} />
          <YAxis domain={[1, 5]} ticks={[1, 2, 3, 4, 5]} width={22}
            tick={{ fontSize: 11, fill: '#50675a' }} axisLine={false} tickLine={false} />
          <Tooltip content={<TrendTooltip />} filterNull={false} />
          <Line type="linear" dataKey="moodScore" stroke="#3a6451" strokeWidth={2.5}
            dot={{ r: 3.5, fill: '#3a6451' }} activeDot={{ r: 5 }} connectNulls={false} isAnimationActive={false} />
        </LineChart>
      </ResponsiveContainer>
    </div>
  )
}

export default function MoodTrends({ api, today, revision }) {
  const [days, setDays] = useState(7)
  const load = useCallback((signal) => api.summary(offsetDate(today, 1 - days), today, signal), [api, today, days, revision])
  const summary = useMoodResource(load)
  const data = summary.data

  return (
    <section className="mood-panel mood-trends" aria-labelledby="mood-trend-heading">
      <div className="mood-panel-head">
        <div><h2 id="mood-trend-heading">Mood over time</h2><p className="mood-muted">Your recorded check-ins across the period.</p></div>
        <div className="mood-toggle" role="group" aria-label="Trend period">
          {[7, 30].map((period) => (
            <button type="button" key={period} aria-pressed={days === period} onClick={() => setDays(period)}>{period} days</button>
          ))}
        </div>
      </div>
      {summary.loading && <p role="status" className="mood-muted mood-placeholder">Loading mood trends…</p>}
      {summary.failed && <p role="alert" className="mood-alert">Could not load mood trends.{' '}
        <button type="button" className="mood-link" onClick={summary.reload}>Try again</button></p>}
      {data && (
        <>
          <div className="mood-metrics">
            <p><strong>{data.recordedDays}</strong><span>Recorded check-ins</span></p>
            <p><strong>{data.averageMood == null ? '—' : data.averageMood.toFixed(1)}</strong><span>Average mood{data.averageMood != null && ' out of 5'}</span></p>
          </div>
          {data.recordedDays === 0 ? (
            <div className="mood-chart-empty"><ChartNoAxesCombined size={26} aria-hidden="true" />
              <p>No check-ins for this period.</p></div>
          ) : (
            <>
              <MoodTrendChart data={data.dailyTrend} />
              <details className="mood-trend-details">
                <summary>Daily values</summary>
                <ul>{data.dailyTrend.map(({ date, moodScore }) => (
                  <li key={date}><time dateTime={date}>{formatDate(date, dates)}</time><span>{moodAt(moodScore)?.label ?? 'No check-in'}</span></li>
                ))}</ul>
              </details>
            </>
          )}
          <div className="mood-distribution">
            <h3>Mood distribution</h3>
            <ul>{moods.map(({ score, key, label, Icon }) => {
              const count = data.distribution[key]
              return <li key={key} data-score={score}>
                <span><Icon size={16} aria-hidden="true" />{label}</span>
                <div className="mood-bar" aria-hidden="true"><span style={{ width: (data.recordedDays ? count / data.recordedDays * 100 : 0) + '%' }} /></div>
                <strong>{count}</strong>
              </li>
            })}</ul>
          </div>
        </>
      )}
    </section>
  )
}
