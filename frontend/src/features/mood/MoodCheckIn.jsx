import { useId, useRef, useState } from 'react'
import { ArrowUpRight, CalendarDays, Check } from 'lucide-react'
import { Link } from 'react-router-dom'
import { formatDate, moodAt, moods } from './moodDisplay.js'

export default function MoodCheckIn({ resource, api, onSaved, compact = false }) {
  const radioName = useId()
  const [draft, setDraft] = useState(null)
  const [pending, setPending] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState(null)
  const saving = useRef(false)
  const today = resource.data
  const entry = today?.entry
  const day = today?.entryDate
  const original = entry?.id
  const currentDraft = draft?.day === day && draft?.original === original ? draft : null
  const score = currentDraft?.score ?? entry?.moodScore ?? null
  const note = currentDraft?.note ?? entry?.note ?? ''
  const length = Array.from(note).length
  const savedMood = entry && moodAt(entry.moodScore)
  const heading = radioName + '-heading'
  const noteId = radioName + '-note'

  function change(values) {
    setDraft({ day, original, score, note, ...values })
    setNotice('')
    setError(null)
  }

  async function save(event) {
    event.preventDefault()
    if (!score || length > 1000 || !today || saving.current) return
    saving.current = true
    setPending(true)
    setError(null)
    setNotice('')
    try {
      const saved = await api.save(score, note || null)
      setDraft(null)
      resource.replace(saved)
      onSaved?.()
      setNotice('Your check-in was saved.')
    } catch (failure) {
      const code = failure.response?.data?.code
      if (code === 'PRIVACY_ACKNOWLEDGEMENT_REQUIRED') {
        setError({ text: 'Review the current privacy notice before saving your check-in.', privacy: true })
      } else if (code === 'MOOD_RATE_LIMITED') {
        setError({ text: 'Too many changes. Wait a moment and try again.' })
      } else {
        setError({ text: 'Your check-in could not be saved. Your selections are still here.' })
      }
    } finally {
      saving.current = false
      setPending(false)
    }
  }

  return (
    <section className={'mood-panel mood-check-in' + (compact ? ' mood-compact' : '')}
      id="mood-check-in" aria-labelledby={heading} tabIndex={-1}>
      <header>
        {today && <p className="mood-local-date"><CalendarDays size={16} aria-hidden="true" />
          <time dateTime={day}>{formatDate(day, { weekday: 'long', month: 'long', day: 'numeric' })}</time>
          <span title="Check-in timezone">{today.timezone}</span>
        </p>}
        <h2 id={heading}>How are you feeling today?</h2>
      </header>
      {resource.loading && <p role="status" className="mood-muted">Loading today’s check-in…</p>}
      {resource.failed && <p role="alert" className="mood-alert">Could not load today’s check-in.{' '}
        <button type="button" className="mood-link" onClick={resource.reload}>Try again</button></p>}
      {today && (
        <form onSubmit={save} aria-busy={pending}>
          <fieldset className="mood-choices" disabled={pending}>
            <legend className="sr-only">Choose your mood</legend>
            {moods.map(({ score: value, label, Icon }) => (
              <label className="mood-option" data-score={value} key={value}>
                <input type="radio" className="sr-only" name={radioName} value={value} checked={score === value}
                  onChange={() => change({ score: value })} />
                <span className="mood-option-card">
                  <span className="mood-option-icon"><Icon size={23} aria-hidden="true" /></span>
                  <span>{label}</span>
                  <Check className="mood-choice-check" size={13} aria-hidden="true" />
                </span>
              </label>
            ))}
          </fieldset>
          <label className="mood-note-label" htmlFor={noteId}>Reflection <span>Optional</span></label>
          <textarea id={noteId} className="mood-note" rows={compact ? 2 : 3} value={note} readOnly={pending}
            placeholder="What shaped how you feel today?" onChange={(event) => change({ note: event.target.value })}
            aria-describedby={length >= 850 ? noteId + '-count' : undefined} aria-invalid={length > 1000} />
          {length >= 850 && <p id={noteId + '-count'} className={length > 1000 ? 'mood-alert' : 'mood-muted'}>{length} / 1000 characters</p>}
          <div className="mood-form-actions">
            <button className="mood-primary" type="submit" disabled={pending || !score || length > 1000}>
              {pending ? 'Saving…' : entry ? 'Update check-in' : 'Save check-in'}
            </button>
            {savedMood && <span className="mood-saved"><Check size={15} aria-hidden="true" /> Saved today · {savedMood.label}</span>}
            {compact && <Link to="/mood#history" className="mood-link">Mood history <ArrowUpRight size={14} aria-hidden="true" /></Link>}
          </div>
          {error && <p role="alert" className="mood-alert">{error.text}{error.privacy && <> <Link className="mood-link" to="/onboarding">Review privacy notice</Link></>}</p>}
          {notice && <p role="status" className="mood-feedback">{notice}</p>}
        </form>
      )}
    </section>
  )
}
