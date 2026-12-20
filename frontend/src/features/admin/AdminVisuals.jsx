import { useState } from 'react'
import {
  Area, AreaChart, Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis,
} from 'recharts'

const number = new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 })
const unavailable = { NOT_TRACKED: 'Unavailable', INSUFFICIENT: 'Insufficient data', SUPPRESSED: 'Suppressed' }

export function formatValue(metric, unit) {
  if (metric?.state !== 'AVAILABLE' || metric.value == null) return unavailable[metric?.state] ?? 'Unavailable'
  const suffix = unit === 'percent' ? '%' : unit === 'hours' ? ' h' : unit === 'ms' ? ' ms' : ''
  return number.format(metric.value) + suffix
}

export function ResourceState({ resource, label }) {
  if (resource.loading) return <section className="admin-panel"><p role="status">Loading {label}…</p></section>
  if (resource.error === 401 || resource.error === 403) {
    return <section className="admin-panel"><p role="alert">Administrator permission is required to view this page.</p></section>
  }
  if (resource.error) return <section className="admin-panel">
    <p role="alert">Could not load {label}. Check your connection and try again.</p>
    <button className="admin-btn" onClick={resource.retry}>Try again</button>
  </section>
  return null
}

export function MetricCards({ metrics }) {
  return metrics.length > 0 && <div className="admin-kpis">
    {metrics.map(({ label, current, previous, unit, definition }) => {
      const available = current?.state === 'AVAILABLE'
      const comparable = available && previous?.state === 'AVAILABLE'
      const change = comparable ? current.value - previous.value : null
      const delta = change == null ? '' : (change > 0 ? '+' : '') + number.format(change) + (unit === 'percent' ? ' pp' : '')
      return <article className="admin-metric" key={label}>
        <h2>{label}</h2>
        <p className={available ? 'admin-value' : 'admin-value admin-value-unavailable'}>{formatValue(current, unit)}</p>
        {current?.denominator != null && <p className="admin-muted">{number.format(current.numerator)} of {number.format(current.denominator)}</p>}
        {previous && <p className="admin-delta">Prior period {formatValue(previous, unit)}{comparable && ' (' + delta + ')'}</p>}
        <details className="admin-definition"><summary>Definition</summary><p>{definition}</p></details>
      </article>
    })}
  </div>
}

function ChartTooltip({ active, payload, label }) {
  if (!active || !payload?.length) return null
  return <div className="admin-chart-tooltip"><strong>{label}</strong>
    {payload.map(point => <div key={point.dataKey}>{point.name} · {number.format(point.value)}</div>)}</div>
}

export function TrendChart({ chart }) {
  const series = chart.points.map(point => ({ label: point.label, first: point.first?.value ?? null, second: point.second?.value ?? null }))
  const visible = series.some(point => point.first != null || point.second != null)
  const Chart = chart.kind === 'bar' ? BarChart : AreaChart
  const Series = chart.kind === 'bar' ? Bar : Area
  return <section className="admin-panel admin-chart-panel">
    <h2>{chart.title}</h2>
    {visible ? <div className="admin-chart" role="group" aria-label={chart.title}>
      <ResponsiveContainer width="100%" height="100%" initialDimension={{ width: 480, height: 235 }}>
        <Chart accessibilityLayer data={series} margin={{ top: 8, bottom: 4, right: 14, left: 2 }}>
          <CartesianGrid vertical={false} stroke="#e1e9e2" />
          <XAxis dataKey="label" tick={{ fontSize: 11, fill: '#4c6358' }} minTickGap={22} />
          <YAxis width={36} allowDecimals={false} tick={{ fontSize: 11, fill: '#4c6358' }} />
          <Tooltip content={<ChartTooltip />} />
          {chart.second && <Legend />}
          <Series dataKey="first" name={chart.first} fill={chart.kind === 'bar' ? '#4a745c' : '#dce9dc'}
            stroke="#46735a" strokeWidth={2} isAnimationActive={false} connectNulls={false} />
          {chart.second && <Series dataKey="second" name={chart.second} fill="#eae2d0" stroke="#886f3d"
            strokeWidth={2} isAnimationActive={false} connectNulls={false} />}
        </Chart>
      </ResponsiveContainer>
    </div> : <p className="admin-empty">No measured values are available for this range.</p>}
    {chart.points.length > 0 && <details className="admin-definition"><summary>View chart data</summary>
      <div className="admin-table-wrap"><table className="admin-table">
        <thead><tr><th scope="col">UTC date</th><th scope="col">{chart.first}</th>{chart.second && <th scope="col">{chart.second}</th>}</tr></thead>
        <tbody>{chart.points.map(point => <tr key={point.label}><th scope="row">{point.label}</th>
          <td>{formatValue(point.first)}</td>{chart.second && <td>{formatValue(point.second)}</td>}</tr>)}</tbody>
      </table></div>
    </details>}
  </section>
}

export function AnalyticsTable({ table }) {
  return <section className="admin-panel">
    <h2>{table.title}</h2>
    {table.rows.length === 0 ? <p className="admin-empty">No measured results are available for this range.</p>
      : <div className="admin-table-wrap" tabIndex={0} aria-label={table.title}>
        <table className={'admin-table' + (table.heatmap ? ' admin-heatmap' : '')}>
          <thead><tr>{table.columns.map(column => <th scope="col" key={column}>{column}</th>)}</tr></thead>
          <tbody>{table.rows.map((row, index) => <tr key={row[0].text ?? index}>
            {row.map((cell, column) => {
              if (column === 0) return <th scope="row" key={column}>{cell.text ?? formatValue(cell.value)}</th>
              const unit = table.heatmap || table.columns[column]?.endsWith('%') ? 'percent' : ''
              const intensity = table.heatmap && cell.value?.state === 'AVAILABLE'
                ? { '--heat': Math.max(0, Math.min(100, cell.value.value)) + '%' } : undefined
              return <td key={column} className={intensity ? 'admin-heat' : undefined} style={intensity}>
                {cell.text ?? formatValue(cell.value, unit)}
                {table.heatmap && cell.value?.denominator != null && <small>{cell.value.numerator} / {cell.value.denominator}</small>}
              </td>
            })}
          </tr>)}</tbody>
        </table>
      </div>}
    {table.heatmap && <p className="admin-muted">Each measured cell shows returning users divided by mature participants.</p>}
  </section>
}

export function FunnelChart({ funnel }) {
  const [selected, setSelected] = useState(0)
  const first = funnel.steps[0]?.count.value
  const active = funnel.steps[selected]
  return <section className="admin-panel">
    <h2>{funnel.title}</h2>
    <p className="admin-muted">{funnel.definition}</p>
    <ol className="admin-funnel" aria-label={funnel.title}>
      {funnel.steps.map((step, index) => (
        <li key={step.label}><button type="button" className="admin-funnel-step" aria-pressed={selected === index}
          aria-label={step.label + ' ' + formatValue(step.count)} onClick={() => setSelected(index)}>
          <span>{step.label}</span><strong>{formatValue(step.count)}</strong>
          <span className="admin-funnel-track" aria-hidden="true">
            {first > 0 && step.count.state === 'AVAILABLE' && <span style={{ width: Math.max(0, Math.min(100, 100 * step.count.value / first)) + '%' }} />}
          </span>
        </button></li>
      ))}
    </ol>
    <p className="admin-funnel-detail" aria-live="polite">
      {active.label}{selected > 0
        ? ' · ' + formatValue(active.conversion, 'percent') + ' converted · ' + formatValue(active.dropOff, 'percent') + ' dropped off from previous stage'
        : ' · cohort entry point'}
    </p>
  </section>
}
