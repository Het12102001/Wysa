import { Check, Circle } from 'lucide-react'
import { passwordRequirements } from './registrationValidation.js'

export default function PasswordRequirements({ password }) {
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
