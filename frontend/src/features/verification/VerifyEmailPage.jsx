import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../services/api.js'
import { csrfHeaders } from '../auth/authApi.js'
import WorkspaceLayout from '../privacy/WorkspaceLayout.jsx'

const TOKEN = /^[A-Za-z0-9_-]{43}$/

export default function VerifyEmailPage() {
  const [token, setToken] = useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token'))
  const [state, setState] = useState(() => TOKEN.test(token ?? '') ? 'ready' : 'invalid')
  const pending = useRef(false)
  const heading = useRef(null)

  useEffect(() => {
    if (window.location.hash || window.location.search) {
      window.history.replaceState(window.history.state, '', window.location.pathname)
    }
  }, [])

  useEffect(() => {
    if (state === 'verified' || state === 'invalid') heading.current?.focus()
  }, [state])

  async function verify() {
    if (pending.current) return
    pending.current = true
    setState('pending')
    try {
      await api.post('/api/v1/auth/verify-email', { token }, { headers: csrfHeaders })
      setToken(null)
      setState('verified')
    } catch (failure) {
      if (failure.response?.status === 400) {
        setToken(null)
        setState('invalid')
      } else {
        setState(failure.response?.status === 429 ? 'limited' : 'error')
      }
    } finally {
      pending.current = false
    }
  }

  const finished = state === 'verified' || state === 'invalid'
  return <WorkspaceLayout>
    <section className="workspace-card" aria-busy={state === 'pending'}>
      <h1 ref={heading} tabIndex={-1}>{state === 'verified' ? 'Email verified' : state === 'invalid' ? 'Verification link unavailable' : 'Verify your email'}</h1>
      {state === 'verified' && <p>You can now choose email reminders in Settings.</p>}
      {state === 'invalid' && <p>This link expired or has already been used. Request a new link in Settings.</p>}
      {!finished && <>
        <p>Confirm that you can receive email at the address on your MindReflect account.</p>
        {(state === 'error' || state === 'limited') && <p className="workspace-message" role="alert">
          {state === 'limited' ? 'Too many attempts. Please wait and try again.' : 'We could not verify your email. Check your connection and try again.'}
        </p>}
        <button type="button" className="workspace-action" disabled={state === 'pending'} onClick={verify}>
          {state === 'pending' ? 'Verifying…' : 'Verify email address'}
        </button>
      </>}
      {finished && <Link className="workspace-text-button" to="/settings#email-verification">Go to account settings</Link>}
    </section>
  </WorkspaceLayout>
}
