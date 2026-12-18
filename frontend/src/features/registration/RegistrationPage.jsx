import { useEffect, useRef, useState } from 'react'
import { ArrowLeft, ArrowRight, Check, Circle, Eye, EyeOff, Sprout } from 'lucide-react'
import { Link } from 'react-router-dom'

import { registerUser } from './registrationApi.js'
import { passwordRequirements, validationErrors } from './registrationValidation.js'
import './registration.css'

const initialValues = { name: '', email: '', password: '', confirmPassword: '' }

function FormField({ name, label, value, onChange, error, readOnly, type, autoComplete, passwordHelp }) {
  const [visible, setVisible] = useState(false)
  const passwordField = type === 'password'
  const VisibilityIcon = visible ? EyeOff : Eye
  const description = [error ? `${name}-error` : null, passwordHelp ? 'password-requirements' : null]
    .filter(Boolean).join(' ')

  return (
    <div className="registration-field">
      <label htmlFor={name}>{label}</label>
      <div className={passwordField ? 'registration-password-field' : undefined}>
        <input
          id={name}
          name={name}
          type={passwordField && visible ? 'text' : type}
          autoComplete={autoComplete}
          value={value}
          onChange={onChange}
          readOnly={readOnly}
          required
          aria-invalid={Boolean(error)}
          aria-describedby={description || undefined}
        />
        {passwordField && (
          <button
            type="button"
            className="registration-visibility"
            aria-label={`${visible ? 'Hide' : 'Show'} ${label.toLowerCase()}`}
            onClick={() => setVisible(!visible)}
          >
            <VisibilityIcon size={18} aria-hidden="true" />
          </button>
        )}
      </div>
      {error && <p className="registration-field-error" id={`${name}-error`}>{error}</p>}
    </div>
  )
}

function PasswordRequirements({ password }) {
  return (
    <ul id="password-requirements" aria-label="Password requirements" className="registration-requirements">
      {passwordRequirements.map(({ label, test }) => {
        const met = Boolean(password) && test(password)
        const Icon = met ? Check : Circle
        return (
          <li key={label} className={met ? 'requirement-met' : undefined}>
            <Icon size={13} aria-hidden="true" />
            <span>{label}<span className="sr-only">{met ? ' met' : ' required'}</span></span>
          </li>
        )
      })}
    </ul>
  )
}

export default function RegistrationPage() {
  const [values, setValues] = useState(initialValues)
  const [errors, setErrors] = useState({})
  const [notice, setNotice] = useState('')
  const [pending, setPending] = useState(false)
  const [registeredEmail, setRegisteredEmail] = useState(null)
  const form = useRef(null)
  const confirmation = useRef(null)
  const submitting = useRef(false)

  useEffect(() => {
    if (registeredEmail !== null) {
      confirmation.current?.focus()
    }
  }, [registeredEmail])

  function change(event) {
    const { name, value } = event.target
    setValues((previous) => ({ ...previous, [name]: value }))
    setErrors((previous) => ({
      ...previous,
      [name]: undefined,
      ...(name === 'password' ? { confirmPassword: undefined } : {}),
    }))
    setNotice('')
  }

  function showErrors(fieldErrors, message = '') {
    setErrors(fieldErrors)
    setNotice(message)
    const first = Object.keys(initialValues).find((field) => fieldErrors[field])
    if (first) {
      form.current?.elements.namedItem(first)?.focus()
    }
  }

  async function submit(event) {
    event.preventDefault()
    if (submitting.current) return

    const fieldErrors = validationErrors(values)
    if (Object.keys(fieldErrors).length) {
      showErrors(fieldErrors, 'Please correct the highlighted fields.')
      return
    }

    submitting.current = true
    setPending(true)
    setNotice('')
    try {
      const account = await registerUser({
        name: values.name.trim(),
        email: values.email.trim(),
        password: values.password,
      })
      setValues(initialValues)
      setErrors({})
      setRegisteredEmail(account.email)
    } catch (error) {
      const response = error.response
      if (response?.status === 409) {
        showErrors({ email: 'This email address is already registered.' })
      } else if (response?.data?.code === 'VALIDATION_ERROR') {
        showErrors(response.data.fieldErrors ?? {}, 'Please correct the highlighted fields.')
      } else if (!response) {
        setNotice('We could not reach MindReflect AI. Check your connection and try again.')
      } else {
        setNotice('We could not create your account. Please try again.')
      }
    } finally {
      submitting.current = false
      setPending(false)
    }
  }

  function field(name, label, type, autoComplete) {
    return (
      <FormField
        name={name}
        label={label}
        value={values[name]}
        type={type}
        autoComplete={autoComplete}
        onChange={change}
        error={errors[name]}
        readOnly={pending}
        passwordHelp={name === 'password'}
      />
    )
  }

  return (
    <div className="registration-shell mx-auto w-full max-w-[88rem] px-6 sm:px-12 lg:px-16">
      <header className="site-header">
        <Link to="/" aria-label="MindReflect AI home" className="registration-brand">
          <span className="brand-mark"><Sprout size={22} strokeWidth={1.65} aria-hidden="true" /></span>
          <span className="brand-name">MindReflect <span>AI</span></span>
        </Link>
      </header>
      <main className="registration-layout">
        <div className="registration-photo" aria-hidden="true" />
        <div className="registration-panel">
          {registeredEmail !== null ? (
            <section className="registration-confirmation" aria-labelledby="registration-confirmation">
              <span className="registration-check"><Check size={25} aria-hidden="true" /></span>
              <h1 id="registration-confirmation" ref={confirmation} tabIndex={-1}>Your account is ready</h1>
              <p>Your MindReflect AI account was created for <strong>{registeredEmail}</strong>.</p>
              <Link to="/" className="registration-home"><ArrowLeft size={16} aria-hidden="true" /> Back to home</Link>
            </section>
          ) : (
            <>
              <h1>Create your account</h1>
              <p className="registration-intro">Make a little space for everyday reflection.</p>
              <form noValidate ref={form} onSubmit={submit} aria-busy={pending}>
                {notice && <p className="registration-notice" role="alert">{notice}</p>}
                {field('name', 'Full name', 'text', 'name')}
                {field('email', 'Email address', 'email', 'email')}
                {field('password', 'Password', 'password', 'new-password')}
                <PasswordRequirements password={values.password} />
                {field('confirmPassword', 'Confirm password', 'password', 'new-password')}
                <button type="submit" className="registration-submit" disabled={pending}>
                  {pending ? 'Creating your account…' : 'Create account'}
                  {!pending && <ArrowRight size={18} aria-hidden="true" />}
                </button>
                {pending && <p className="sr-only" role="status">Creating your account</p>}
              </form>
            </>
          )}
        </div>
      </main>
    </div>
  )
}
