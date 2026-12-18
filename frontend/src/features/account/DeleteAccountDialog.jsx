import { useEffect, useRef, useState } from 'react'

export default function DeleteAccountDialog({ onCancel, onDelete }) {
  const dialog = useRef(null)
  const inFlight = useRef(false)
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    const panel = dialog.current
    if (panel.showModal) panel.showModal()
    else panel.setAttribute('open', '')
    panel.querySelector('input')?.focus()
    return () => {
      if (panel.open && panel.close) panel.close()
    }
  }, [])

  async function remove(event) {
    event.preventDefault()
    if (inFlight.current) return
    if (!password || confirmation !== 'DELETE') {
      setError(!password ? 'Enter your current password.' : 'Type DELETE to confirm.')
      return
    }

    inFlight.current = true
    setBusy(true)
    setError('')
    try {
      await onDelete({ password, confirmation })
      setPassword('')
      setConfirmation('')
    } catch (failure) {
      const response = failure.response
      if (response?.data?.code === 'INCORRECT_PASSWORD') setError('The current password is incorrect.')
      else if (response?.status === 429) setError('Too many attempts. Please wait and try again.')
      else setError('We could not delete your account. Check your connection and try again.')
    } finally {
      inFlight.current = false
      setBusy(false)
    }
  }

  return (
    <dialog ref={dialog} className="workspace-card workspace-dialog" aria-labelledby="delete-title"
      onCancel={(event) => { event.preventDefault(); if (!inFlight.current) onCancel() }}>
      <h2 id="delete-title">Delete your account?</h2>
      <p>This permanently removes your account and associated records from the active database.</p>
      <form noValidate onSubmit={remove} aria-busy={busy}>
        <div className="workspace-fields">
          <label htmlFor="delete-password">Current password</label>
          <input id="delete-password" type="password" autoComplete="current-password" required
            value={password} onChange={(event) => setPassword(event.target.value)} readOnly={busy} />
          <label htmlFor="delete-confirmation">Type DELETE to confirm</label>
          <input id="delete-confirmation" type="text" autoComplete="off" required
            value={confirmation} onChange={(event) => setConfirmation(event.target.value)} readOnly={busy} />
        </div>
        {error && <p role="alert" className="workspace-message">{error}</p>}
        <div className="workspace-actions">
          <button type="button" className="workspace-text-button" disabled={busy} onClick={onCancel}>Cancel</button>
          <button type="submit" className="workspace-action workspace-danger" disabled={busy}>
            {busy ? 'Deleting…' : 'Permanently delete account'}
          </button>
        </div>
      </form>
    </dialog>
  )
}
