import { useState } from 'react'
import { Eye, EyeOff } from 'lucide-react'

export default function AuthField({ name, label, value, onChange, error, readOnly, type, autoComplete, passwordHelp }) {
  const [visible, setVisible] = useState(false)
  const passwordField = type === 'password'
  const VisibilityIcon = visible ? EyeOff : Eye
  const description = [(error ? name + '-error' : null), (passwordHelp ? 'password-requirements' : null)]
    .filter(Boolean).join(' ')

  return (
    <div className="registration-field">
      <label htmlFor={name}>{label}</label>
      <div className={passwordField ? 'registration-password-field' : undefined}>
        <input id={name} name={name} type={passwordField && visible ? 'text' : type}
          autoComplete={autoComplete} value={value} onChange={onChange} readOnly={readOnly} required
          aria-invalid={Boolean(error)} aria-describedby={description || undefined} />
        {passwordField && (
          <button type="button" className="registration-visibility"
            aria-label={(visible ? 'Hide ' : 'Show ') + label.toLowerCase()} onClick={() => setVisible(!visible)}>
            <VisibilityIcon size={18} aria-hidden="true" />
          </button>
        )}
      </div>
      {error && <p className="registration-field-error" id={name + '-error'}>{error}</p>}
    </div>
  )
}
