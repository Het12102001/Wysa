import { useRef, useState } from 'react'

const reasons = {
  RELEVANT: 'Felt relevant to my week',
  NOTICED_PATTERN: 'Helped me notice a pattern',
  USEFUL_SUGGESTIONS: 'Suggestions were useful',
  TOO_GENERIC: 'Felt too generic',
  DID_NOT_REFLECT_EXPERIENCE: 'Did not reflect my experience',
  UNCOMFORTABLE: 'Felt uncomfortable',
  OTHER: 'Other',
}

export default function WeeklyFeedback({ api, report, relevantLabel = reasons.RELEVANT }) {
  const [helpful, setHelpful] = useState(report.feedback?.helpful ?? null)
  const [reason, setReason] = useState(report.feedback?.reason ?? '')
  const [saved, setSaved] = useState(Boolean(report.feedback))
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState(null)
  const pending = useRef(false)

  async function submit(event) {
    event.preventDefault()
    if (pending.current || helpful == null) return
    pending.current = true
    setSaving(true)
    setNotice(null)
    try {
      await api.feedback(report.id, { helpful, reason: reason || null })
      setSaved(true)
      setNotice({ text: 'Your feedback was saved.' })
    } catch {
      setNotice({ text: 'Could not save your feedback. Try again.', error: true })
    } finally {
      pending.current = false
      setSaving(false)
    }
  }

  return (
    <section className="weekly-card weekly-feedback" aria-labelledby="weekly-feedback-heading">
      <h2 id="weekly-feedback-heading">Was this reflection helpful?</h2>
      <form onSubmit={submit}>
        <fieldset disabled={saving}>
          <legend className="sr-only">How helpful was the report?</legend>
          <label><input type="radio" name="weekly-helpful" checked={helpful === true} onChange={() => setHelpful(true)} /> Helpful</label>
          <label><input type="radio" name="weekly-helpful" checked={helpful === false} onChange={() => setHelpful(false)} /> Not helpful</label>
        </fieldset>
        <label className="block mt-3" htmlFor="weekly-reason">Reason (optional)</label>
        <select id="weekly-reason" value={reason} disabled={saving} onChange={(event) => setReason(event.target.value)}>
          <option value="">Choose a reason</option>
          {Object.entries(reasons).map(([value, text]) => <option key={value} value={value}>{value === 'RELEVANT' ? relevantLabel : text}</option>)}
        </select>
        <button className="weekly-btn mt-3" type="submit" disabled={saving || helpful == null}>
          {saved ? 'Update feedback' : 'Send feedback'}
        </button>
        {notice && <p className={notice.error ? 'weekly-alert mt-2' : 'weekly-note mt-2'} role={notice.error ? 'alert' : 'status'}>{notice.text}</p>}
      </form>
    </section>
  )
}
