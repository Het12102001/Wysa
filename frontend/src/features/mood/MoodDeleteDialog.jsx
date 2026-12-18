import { useEffect, useRef, useState } from 'react'
import { formatDate } from './moodDisplay.js'

export default function MoodDeleteDialog({ entry, close, remove }) {
  const surface = useRef(null)
  const busy = useRef(false)
  const [pending, setPending] = useState(false)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    const dialog = surface.current
    if (dialog.showModal) dialog.showModal()
    else dialog.setAttribute('open', '')
    dialog.querySelector('button')?.focus()
    return () => { if (dialog.open && dialog.close) dialog.close() }
  }, [])

  async function confirm(event) {
    event.preventDefault()
    if (busy.current) return
    busy.current = true
    setPending(true)
    setFailed(false)
    try {
      await remove(entry)
    } catch {
      setFailed(true)
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  return (
    <dialog className="mood-panel mood-dialog" ref={surface} aria-labelledby="mood-delete-heading"
      onCancel={(event) => { event.preventDefault(); if (!busy.current) close() }}>
      <form onSubmit={confirm}>
        <h2 id="mood-delete-heading">Delete this check-in?</h2>
        <p className="mood-muted">Your check-in and note for {formatDate(entry.entryDate)} will be permanently removed.</p>
        {failed && <p role="alert" className="mood-alert">Could not delete this check-in. Try again.</p>}
        <div className="mood-form-actions">
          <button type="button" className="mood-secondary" disabled={pending} onClick={close}>Cancel</button>
          <button type="submit" className="mood-primary mood-danger" disabled={pending}>{pending ? 'Deleting…' : 'Delete check-in'}</button>
        </div>
      </form>
    </dialog>
  )
}
