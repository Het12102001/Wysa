import { useEffect, useRef, useState } from 'react'

export default function ConversationDialog({ action, title, onClose, onConfirm }) {
  const panel = useRef(null)
  const inFlight = useRef(false)
  const [value, setValue] = useState(title)
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)
  const rename = action === 'rename'

  useEffect(() => {
    const dialog = panel.current
    if (dialog.showModal) dialog.showModal()
    else dialog.setAttribute('open', '')
    dialog.querySelector(rename ? 'input' : 'button')?.focus()
    return () => {
      if (dialog.open && dialog.close) dialog.close()
    }
  }, [rename])

  async function submit(event) {
    event.preventDefault()
    if (inFlight.current) return
    if (rename && (!value.trim() || Array.from(value.trim()).length > 200)) {
      setNotice('Enter a title between 1 and 200 characters.')
      return
    }
    inFlight.current = true
    setPending(true)
    setNotice('')
    try {
      await onConfirm(value.trim())
    } catch {
      setNotice(rename ? 'The conversation could not be renamed. Try again.' : 'The conversation could not be deleted. Try again.')
    } finally {
      inFlight.current = false
      setPending(false)
    }
  }

  return (
    <dialog ref={panel} className="chat-dialog" aria-labelledby="chat-dialog-title"
      onCancel={(event) => { event.preventDefault(); if (!inFlight.current) onClose() }}>
      <form onSubmit={submit} noValidate>
        <h2 id="chat-dialog-title">{rename ? 'Rename conversation' : 'Delete this conversation?'}</h2>
        {rename ? (
          <label className="chat-title-field">Conversation title
            <input value={value} onChange={(event) => setValue(event.target.value)} readOnly={pending} />
          </label>
        ) : <p>The conversation and its messages will be permanently removed.</p>}
        {notice && <p role="alert" className="chat-error">{notice}</p>}
        <div className="chat-controls">
          <button type="button" disabled={pending} className="chat-outline" onClick={onClose}>Cancel</button>
          <button type="submit" disabled={pending} className={rename ? 'chat-primary' : 'chat-danger'}>
            {pending ? 'Saving…' : rename ? 'Save title' : 'Delete conversation'}
          </button>
        </div>
      </form>
    </dialog>
  )
}
