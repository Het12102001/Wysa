import { useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import AuthField from '../auth/AuthField.jsx'
import AuthLayout from '../auth/AuthLayout.jsx'
import { csrfHeaders } from '../auth/authApi.js'
import { api } from '../../services/api.js'

export default function ForgotPasswordPage() {
  const [email, setEmail] = useState('')
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  const [sent, setSent] = useState(false)
  const busy = useRef(false)

  async function submit(event) {
    event.preventDefault()
    if (busy.current) return
    const address = email.trim()
    if (!/^[^\s@]+@[^\s@]+$/.test(address) || Array.from(address).length > 255) {
      setError('Enter a valid email address.')
      event.currentTarget.elements.namedItem('email')?.focus()
      return
    }
    busy.current = true
    setPending(true)
    setError('')
    try {
      await api.post('/api/v1/auth/forgot-password', { email: address }, { headers: csrfHeaders })
      setSent(true)
    } catch (failure) {
      setError(failure.response?.status === 429 ? 'Too many requests. Wait a moment and try again.'
        : 'We could not request a reset link. Try again later.')
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  return <AuthLayout>
    <h1>Forgot password?</h1>
    {sent ? <p role="status" className="registration-intro">
      If an account matches that email address, you’ll receive a link to reset your password.
    </p> : <>
      <p className="registration-intro">Enter your account email to request a password reset link.</p>
      <form noValidate onSubmit={submit} aria-busy={pending}>
        {error && <p className="registration-notice" role="alert">{error}</p>}
        <AuthField name="email" label="Email address" type="email" autoComplete="email" value={email}
          onChange={event => { setEmail(event.target.value); setError('') }} readOnly={pending} />
        <button className="registration-submit" type="submit" disabled={pending}>
          {pending ? 'Requesting link…' : 'Send reset link'}
        </button>
      </form>
    </>}
    <Link to="/login" className="registration-home">Back to sign in</Link>
  </AuthLayout>
}
