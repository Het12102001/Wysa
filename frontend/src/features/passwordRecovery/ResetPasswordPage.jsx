import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { api } from '../../services/api.js'
import AuthField from '../auth/AuthField.jsx'
import AuthLayout from '../auth/AuthLayout.jsx'
import { csrfHeaders } from '../auth/authApi.js'
import PasswordRequirements from '../registration/PasswordRequirements.jsx'
import { passwordRequirements } from '../registration/registrationValidation.js'

export default function ResetPasswordPage() {
  const [token] = useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token'))
  const [result, setResult] = useState(() => /^[A-Za-z0-9_-]{43}$/.test(token ?? '') ? 'ready' : 'invalid')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [errors, setErrors] = useState({})
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)
  const busy = useRef(false)
  const heading = useRef(null)

  useEffect(() => {
    if (window.location.hash || window.location.search) {
      window.history.replaceState(window.history.state, '', window.location.pathname)
    }
  }, [])

  useEffect(() => {
    if (result !== 'ready') heading.current?.focus()
  }, [result])

  async function submit(event) {
    event.preventDefault()
    if (busy.current) return
    const issues = {}
    if (!passwordRequirements.every(({ test }) => test(password))) {
      issues.password = 'Meet each of the password requirements below.'
    }
    if (confirmation !== password) issues.confirmPassword = 'Passwords do not match.'
    setErrors(issues)
    const first = Object.keys(issues)[0]
    if (first) {
      event.currentTarget.elements.namedItem(first)?.focus()
      return
    }

    busy.current = true
    setPending(true)
    setNotice('')
    try {
      await api.post('/api/v1/auth/reset-password', { token, password }, { headers: csrfHeaders })
      setPassword('')
      setConfirmation('')
      setResult('complete')
    } catch (failure) {
      const response = failure.response
      if (response?.data?.code === 'INVALID_PASSWORD_RESET_LINK') setResult('invalid')
      else if (response?.data?.code === 'VALIDATION_ERROR') setErrors(response.data.fieldErrors ?? {})
      else setNotice(response?.status === 429 ? 'Too many attempts. Wait a moment and try again.'
        : 'We could not reset your password. Try again later.')
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  return <AuthLayout>
    {result === 'complete' ? <>
      <h1 ref={heading} tabIndex={-1}>Password updated</h1>
      <p className="registration-intro">Your previous sessions ended. Sign in with your new password.</p>
      <a href="/login" className="registration-home">Sign in</a>
    </> : result === 'invalid' ? <>
      <h1 ref={heading} tabIndex={-1}>Reset link unavailable</h1>
      <p className="registration-intro">This link may have expired or already been used.</p>
      <Link to="/forgot-password" className="registration-home">Request a new link</Link>
    </> : <>
      <h1>Choose a new password</h1>
      <form noValidate onSubmit={submit} aria-busy={pending}>
        {notice && <p role="alert" className="registration-notice">{notice}</p>}
        <AuthField name="password" label="New password" type="password" autoComplete="new-password"
          value={password} onChange={event => setPassword(event.target.value)} error={errors.password}
          readOnly={pending} passwordHelp />
        <PasswordRequirements password={password} />
        <AuthField name="confirmPassword" label="Confirm new password" type="password" autoComplete="new-password"
          value={confirmation} onChange={event => setConfirmation(event.target.value)} error={errors.confirmPassword} readOnly={pending} />
        <button className="registration-submit" type="submit" disabled={pending}>
          {pending ? 'Updating password…' : 'Update password'}
        </button>
      </form>
    </>}
  </AuthLayout>
}
