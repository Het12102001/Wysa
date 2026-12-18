import { useCallback, useState } from 'react'
import { ChevronLeft, ChevronRight } from 'lucide-react'
import { dateValue, formatDate, moodAt, offsetDate, offsetMonth } from './moodDisplay.js'
import useMoodResource from './useMoodResource.js'

const weekdays = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']

export default function MoodCalendar({ api, today, revision, remove, edit }) {
  const [chosenMonth, setChosenMonth] = useState(null)
  const [selectedDate, setSelectedDate] = useState(null)
  const month = chosenMonth ?? today.slice(0, 7) + '-01'
  const end = offsetDate(offsetMonth(month, 1), -1)
  const load = useCallback((signal) => api.history({ from: month, to: end, size: 31 }, signal), [api, month, end, revision])
  const calendar = useMoodResource(load)
  const byDate = new Map(calendar.data?.items.map((item) => [item.entryDate, item]))
  const selected = byDate.get(selectedDate)
  const selectedMood = selected && moodAt(selected.moodScore)
  const firstWeekday = (dateValue(month).getUTCDay() + 6) % 7
  const days = Number(end.slice(-2))
  const monthName = formatDate(month, { month: 'long', year: 'numeric' })

  function move(direction) {
    setSelectedDate(null)
    setChosenMonth(offsetMonth(month, direction))
  }

  return (
    <section className="mood-panel mood-calendar" aria-labelledby="mood-calendar-heading">
      <h2 id="mood-calendar-heading">Mood calendar</h2>
      <div className="mood-month">
        <button type="button" className="mood-icon-button" aria-label="Previous month" onClick={() => move(-1)}><ChevronLeft size={19} /></button>
        <p aria-live="polite">{monthName}</p>
        <button type="button" className="mood-icon-button" aria-label="Next month" onClick={() => move(1)}><ChevronRight size={19} /></button>
      </div>
      {calendar.loading && <p role="status" className="mood-muted mood-placeholder">Loading calendar…</p>}
      {calendar.failed && <p role="alert" className="mood-alert">Could not load this month.{' '}
        <button type="button" className="mood-link" onClick={calendar.reload}>Try again</button></p>}
      {calendar.data && <>
        <div className="mood-weekdays" aria-hidden="true">{weekdays.map((weekday) => <span key={weekday}>{weekday}</span>)}</div>
        <ol className="mood-days" aria-label={monthName + ' mood days'}>
          {Array.from({ length: firstWeekday }, (_, index) => <li aria-hidden="true" key={'offset' + index} />)}
          {Array.from({ length: days }, (_, index) => {
            const date = offsetDate(month, index)
            const entry = byDate.get(date)
            const mood = entry && moodAt(entry.moodScore)
            const future = date > today
            const label = formatDate(date) + (mood ? ' · ' + mood.label : future ? ' · Future' : ' · No check-in')
            const Icon = mood?.Icon
            return <li key={date} data-state={mood ? 'recorded' : future ? 'future' : 'unrecorded'} data-score={mood?.score}>
              {mood ? (
                <button type="button" onClick={() => setSelectedDate(date)} aria-label={label}
                  aria-pressed={selectedDate === date} aria-current={date === today ? 'date' : undefined}>
                  {index + 1}<Icon size={16} aria-hidden="true" />
                </button>
              ) : <span aria-current={date === today ? 'date' : undefined}><span aria-hidden="true">{index + 1}</span>
                <span className="sr-only">{label}</span>{future ? ' ' : <span aria-hidden="true">·</span>}</span>}
            </li>
          })}
        </ol>
        <ul className="mood-calendar-key" aria-label="Calendar legend">
          <li><span className="mood-key-mark mood-key-recorded" />Recorded</li>
          <li><span className="mood-key-mark mood-key-missing" />No check-in</li>
          <li><span className="mood-key-mark mood-key-future" />Future</li>
        </ul>
        {selected && <div className="mood-date-detail" aria-live="polite">
          <h3><time dateTime={selected.entryDate}>{formatDate(selected.entryDate)}</time> · {selectedMood.label}</h3>
          {selected.note && <p className="mood-note-text">{selected.note}</p>}
          <div className="mood-entry-actions">
            {selected.entryDate === today && <button type="button" className="mood-link" onClick={edit}>Edit today</button>}
            <button type="button" className="mood-link mood-delete" onClick={() => remove(selected)}>Delete entry</button>
          </div>
        </div>}
      </>}
    </section>
  )
}
