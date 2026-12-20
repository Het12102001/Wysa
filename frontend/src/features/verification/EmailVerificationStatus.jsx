import { useCallback, useRef, useState } from 'react'
import useMoodResource from '../mood/useMoodResource.js'

const endpoint = '/api/v1/users/me/email-verification'

export default function EmailVerificationStatus({ client }) {
  const load = useCallback(async signal => (await client.get(endpoint, { signal })).data, [client])
  const status = useMoodResource(load)
  const [sending, setSending] = useState(false)
  const [message, setMessage] = useState(null)
  const pending = useRef(false)

  async function requestLink() {
    if (pending.current) return
    pending.current = true
    setSending(true)
    setMessage(null)
    try {
      await client.post(endpoint, {}, { timeout: 11000 })
      setMessage({ text: 'Check your inbox for a verification link. It expires in 24 hours.' })
    } catch (failure) {
      const code = failure.response?.status
      setMessage({ error: true, text: code === 429 ? 'Please wait before requesting another verification link.'
        : 'Delivery could not be confirmed. Check your inbox or try again in a minute.' })
    } finally {
      pending.current = false
      setSending(false)
    }
  }

  return <div className="workspace-consent-choice" id="email-verification">
    <h3>Email verification</h3>
    {status.loading && <p role="status">Checking email verification…</p>}
    {status.failed && <p role="alert">Could not check email verification.{' '}
      <button type="button" className="workspace-text-button" onClick={status.reload}>Try again</button></p>}
    {status.data?.verified && <p>Email verified. You can choose email reminders under Report notifications.</p>}
    {status.data && !status.data.verified && <>
      <p>Verification is required to enable email reminders. You can still use the rest of MindReflect.</p>
      {status.data.available ? <button type="button" className="workspace-text-button" disabled={sending} onClick={requestLink}>
        {sending ? 'Sending verification link…' : message && !message.error ? 'Resend verification link' : 'Send verification link'}
      </button> : <p className="workspace-hint">The email service is currently unavailable.</p>}
    </>}
    {message && <p role={message.error ? 'alert' : 'status'}>{message.text}</p>}
  </div>
}
