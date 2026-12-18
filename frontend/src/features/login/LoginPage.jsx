import { useRef, useState } from 'react'
import { ArrowRight } from 'lucide-react'
import { Link, Navigate, useNavigate } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import AuthField from '../auth/AuthField.jsx'
import AuthLayout from '../auth/AuthLayout.jsx'

export default function LoginPage() {
  const { login, status } = useAuth()
  const navigate = useNavigate()
  const [values, setValues] = useState({ email: '', password: '' })
  const [errors, setErrors] = useState({})
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)
  const busy = useRef(false)

  if (status === 'authenticated') return <Navigate to="/dashboard" replace />

  function change(event) {
    const { name, value } = event.target
    setValues((previous) => ({ ...previous, [name]: value }))
    setErrors((previous) => ({ ...previous, [name]: undefined }))
    setNotice('')
  }

  async function submit(event) {
    event.preventDefault()
    if (busy.current) return

    const email = values.email.trim()
    const fieldErrors = {}
    if (!email) fieldErrors.email = 'Enter your email address.'
    else if (Array.from(email).length > 255 || !/^[^\s@]+@[^\s@]+$/.test(email)) {
      fieldErrors.email = 'Enter a valid email address.'
    }
    if (!values.password.trim()) fieldErrors.password = 'Enter your password.'
    else if (new TextEncoder().encode(values.password).length > 72) {
      fieldErrors.password = 'Use no more than 72 UTF-8 bytes.'
    }
    setErrors(fieldErrors)
    const first = Object.keys(fieldErrors)[0]
    if (first) {
      event.currentTarget.elements.namedItem(first)?.focus()
      return
    }

    busy.current = true
    setPending(true)
    setNotice('')
    try {
      if (await login({ email, password: values.password })) {
        setValues({ email: '', password: '' })
        navigate('/dashboard', { replace: true })
      }
    } catch (error) {
      const response = error.response
      if (response?.status === 401) setNotice('Invalid email or password.')
      else if (response?.status === 429) setNotice('Too many attempts. Please wait and try again.')
      else if (response?.data?.code === 'VALIDATION_ERROR') {
        setErrors(response.data.fieldErrors ?? {})
        setNotice('Please correct the highlighted fields.')
      } else if (!response) setNotice('We could not reach MindReflect AI. Check your connection and try again.')
      else setNotice('We could not sign you in. Please try again.')
    } finally {
      busy.current = false
      setPending(false)
    }
  }

  return (
    <AuthLayout>
      <h1>Welcome back</h1>
      <p className="registration-intro">Sign in to your MindReflect AI account.</p>
      <form noValidate onSubmit={submit} aria-busy={pending}>
        {notice && <p className="registration-notice" role="alert">{notice}</p>}
        <AuthField name="email" label="Email address" type="email" autoComplete="email"
          value={values.email} onChange={change} error={errors.email} readOnly={pending} />
        <AuthField name="password" label="Password" type="password" autoComplete="current-password"
          value={values.password} onChange={change} error={errors.password} readOnly={pending} />
        <button type="submit" className="registration-submit" disabled={pending}>
          {pending ? 'Signing in…' : 'Sign in'} {!pending && <ArrowRight size={18} aria-hidden="true" />}
        </button>
        {pending && <span role="status" className="sr-only">Signing in</span>}
      </form>
      <p className="registration-intro">New to MindReflect AI?{' '}
        <Link to="/register" className="font-semibold underline underline-offset-4">Create an account</Link>
      </p>
    </AuthLayout>
  )
}
