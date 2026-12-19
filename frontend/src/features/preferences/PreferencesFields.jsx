const reportOptions = [
  ['weeklyReportEnabled', 'Weekly reports'],
  ['monthlyReportEnabled', 'Monthly reports'],
  ['notificationsEnabled', 'Notifications'],
]

export default function PreferencesFields({ value, onChange, disabled, showReminders = true }) {
  const suggested = Intl.DateTimeFormat().resolvedOptions().timeZone
  const zones = Array.from(new Set([
    'UTC', 'Asia/Kolkata', 'America/New_York', 'Europe/London',
    value.timezone, suggested,
    ...(Intl.supportedValuesOf?.('timeZone') ?? []),
  ].filter(Boolean))).sort()

  return (
    <fieldset disabled={disabled} className="workspace-fields">
      <label htmlFor="timezone">Timezone</label>
      <select id="timezone" value={value.timezone}
        onChange={(event) => onChange({ ...value, timezone: event.target.value })}>
        {zones.map((zone) => <option key={zone} value={zone}>{zone}</option>)}
      </select>
      {suggested && suggested !== value.timezone && (
        <button type="button" className="workspace-text-button"
          onClick={() => onChange({ ...value, timezone: suggested })}>
          Use browser timezone ({suggested})
        </button>
      )}
      {showReminders && reportOptions.map(([key, label]) => (
        <label key={key} className="workspace-check">
          <input type="checkbox" checked={value[key]}
            onChange={(event) => onChange({ ...value, [key]: event.target.checked })} />
          <span>{label}</span>
        </label>
      ))}
      <p className="workspace-hint">Report reminders follow your local schedule, with email off by default. AI permissions are managed separately.</p>
    </fieldset>
  )
}
