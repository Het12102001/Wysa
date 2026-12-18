const utf8 = new TextEncoder()

export const passwordRequirements = [
  { label: 'At least 8 characters', test: (value) => Array.from(value).length >= 8 },
  { label: 'An uppercase letter', test: (value) => /\p{Lu}/u.test(value) },
  { label: 'A lowercase letter', test: (value) => /\p{Ll}/u.test(value) },
  { label: 'A number', test: (value) => /\p{Nd}/u.test(value) },
  { label: 'A special character', test: (value) => /[\p{P}\p{S}]/u.test(value) },
  { label: 'Up to 72 UTF-8 bytes', test: (value) => utf8.encode(value).length <= 72 },
]

export function validationErrors({ name, email, password, confirmPassword }) {
  const errors = {}
  const nameLength = Array.from(name.trim()).length
  const cleanedEmail = email.trim()

  if (nameLength === 0) {
    errors.name = 'Enter your full name.'
  } else if (nameLength < 2 || nameLength > 100) {
    errors.name = 'Use 2 to 100 characters for your name.'
  } else if (/[\p{Cc}\p{Cs}]/u.test(name.trim())) {
    errors.name = 'Enter a name without control characters.'
  }

  if (!cleanedEmail) {
    errors.email = 'Enter your email address.'
  } else if (Array.from(cleanedEmail).length > 255) {
    errors.email = 'Use no more than 255 characters for your email.'
  } else if (!/^[^\s@]+@[^\s@]+$/.test(cleanedEmail)) {
    errors.email = 'Enter a valid email address.'
  }

  if (!password.trim()) {
    errors.password = 'Enter a password.'
  } else if (!passwordRequirements.every(({ test }) => test(password))) {
    errors.password = 'Meet each of the password requirements below.'
  }

  if (!confirmPassword) {
    errors.confirmPassword = 'Confirm your password.'
  } else if (password !== confirmPassword) {
    errors.confirmPassword = 'Passwords do not match.'
  }

  return errors
}
