import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import App from '../../App.jsx'
import { registerUser } from './registrationApi.js'

vi.mock('./registrationApi.js', () => ({ registerUser: vi.fn() }))

function openRegistration() {
  render(<MemoryRouter initialEntries={['/register']}><App /></MemoryRouter>)
  return userEvent.setup()
}

async function fillForm(user, {
  name = 'Test User', email = 'test@example.test', password = 'Example@123', confirmPassword = password,
} = {}) {
  await user.type(screen.getByLabelText('Full name'), name)
  await user.type(screen.getByLabelText('Email address'), email)
  await user.type(screen.getByLabelText('Password', { exact: true }), password)
  await user.type(screen.getByLabelText('Confirm password', { exact: true }), confirmPassword)
}

function submitButton() {
  return screen.getByRole('button', { name: 'Create account' })
}

describe('registration page', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('renders labeled fields, password rules and keyboard-operable visibility controls', async () => {
    const user = openRegistration()

    expect(screen.getByRole('heading', { name: 'Create your account' })).toBeVisible()
    expect(screen.getByLabelText('Full name')).toBeRequired()
    expect(screen.getByLabelText('Email address')).toHaveAttribute('autocomplete', 'email')
    expect(screen.getByLabelText('Confirm password', { exact: true })).toHaveAttribute('type', 'password')
    expect(within(screen.getByRole('list', { name: 'Password requirements' })).getAllByRole('listitem')).toHaveLength(6)

    screen.getByRole('button', { name: 'Show password' }).focus()
    await user.keyboard('{Enter}')
    expect(screen.getByLabelText('Password', { exact: true })).toHaveAttribute('type', 'text')
    expect(screen.getByLabelText('Confirm password', { exact: true })).toHaveAttribute('type', 'password')
    await user.keyboard(' ')
    expect(screen.getByLabelText('Password', { exact: true })).toHaveAttribute('type', 'password')
  })

  it('requires all fields and focuses the first invalid input', async () => {
    const user = openRegistration()
    await user.click(submitButton())

    expect(screen.getByText('Enter your full name.')).toBeVisible()
    expect(screen.getByText('Enter your email address.')).toBeVisible()
    expect(screen.getByText('Enter a password.')).toBeVisible()
    expect(screen.getByText('Confirm your password.')).toBeVisible()
    expect(screen.getByLabelText('Full name')).toHaveFocus()
    expect(registerUser).not.toHaveBeenCalled()
  })

  it('rejects a malformed email before sending the form', async () => {
    const user = openRegistration()
    await fillForm(user, { email: 'invalid-address' })
    await user.click(submitButton())

    expect(screen.getByText('Enter a valid email address.')).toBeVisible()
    expect(screen.getByLabelText('Email address')).toBeInvalid()
    expect(registerUser).not.toHaveBeenCalled()
  })

  it('indicates the missing password requirements', async () => {
    const user = openRegistration()
    await fillForm(user, { password: 'lowercase123' })
    await user.click(submitButton())

    expect(screen.getByText('Meet each of the password requirements below.')).toBeVisible()
    const list = within(screen.getByRole('list', { name: 'Password requirements' })).getAllByRole('listitem')
    expect(list[1]).toHaveTextContent('An uppercase letter required')
    expect(list[2]).toHaveTextContent('A lowercase letter met')
    expect(registerUser).not.toHaveBeenCalled()
  })

  it('rejects passwords exceeding 72 UTF-8 bytes', async () => {
    const user = openRegistration()
    await fillForm(user, { password: 'A1!' + 'é'.repeat(35) })
    await user.click(submitButton())

    expect(screen.getByText('Meet each of the password requirements below.')).toBeVisible()
    expect(registerUser).not.toHaveBeenCalled()
  })

  it('rejects mismatched password confirmation', async () => {
    const user = openRegistration()
    await fillForm(user, { confirmPassword: 'Another@123' })
    await user.click(submitButton())

    expect(screen.getByText('Passwords do not match.')).toBeVisible()
    expect(registerUser).not.toHaveBeenCalled()
  })

  it('sends the registration fields and shows an accessible confirmation', async () => {
    registerUser.mockResolvedValue({ email: 'test@example.test' })
    const user = openRegistration()
    await fillForm(user, { name: ' Test User ', password: ' Example@123 ' })
    await user.click(submitButton())

    const confirmation = await screen.findByRole('heading', { name: 'Registration request received' })
    expect(confirmation).toHaveFocus()
    expect(screen.getByText('test@example.test')).toBeVisible()
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login')
    expect(screen.getByRole('link', { name: 'Back to home' })).toHaveAttribute('href', '/')
    expect(screen.queryByLabelText('Password', { exact: true })).not.toBeInTheDocument()
    expect(registerUser).toHaveBeenCalledWith({
      name: 'Test User', email: 'test@example.test', password: ' Example@123 ',
    })
  })

  it('shows the same confirmation for a generic registration receipt', async () => {
    registerUser.mockResolvedValue({ message: 'Registration request received.' })
    const user = openRegistration()
    await fillForm(user)
    await user.click(submitButton())

    expect(await screen.findByRole('heading', { name: 'Registration request received' })).toHaveFocus()
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeVisible()
  })

  it('applies backend field validation errors', async () => {
    registerUser.mockRejectedValue({
      response: { status: 400, data: { code: 'VALIDATION_ERROR', fieldErrors: { email: 'Enter a valid email address.' } } },
    })
    const user = openRegistration()
    await fillForm(user)
    await user.click(submitButton())

    expect(await screen.findByText('Enter a valid email address.')).toBeVisible()
    expect(screen.getByLabelText('Email address')).toBeInvalid()
  })

  it('shows loading and allows only one request while submission is pending', async () => {
    let finish
    registerUser.mockReturnValue(new Promise((resolve) => { finish = resolve }))
    const user = openRegistration()
    await fillForm(user)
    await user.click(submitButton())

    const pending = screen.getByRole('button', { name: 'Creating your account…' })
    expect(pending).toBeDisabled()
    expect(screen.getByRole('status')).toHaveTextContent('Creating your account')
    await user.click(pending)
    fireEvent.submit(pending.closest('form'))
    expect(registerUser).toHaveBeenCalledTimes(1)

    finish({ email: 'test@example.test' })
    expect(await screen.findByRole('heading', { name: 'Registration request received' })).toBeVisible()
  })

  it('shows a network failure and allows retry without losing inputs', async () => {
    registerUser.mockRejectedValueOnce(new Error('Network Error')).mockResolvedValueOnce({ email: 'test@example.test' })
    const user = openRegistration()
    await fillForm(user)
    await user.click(submitButton())

    expect(await screen.findByRole('alert')).toHaveTextContent('Check your connection and try again.')
    expect(screen.getByLabelText('Email address')).toHaveValue('test@example.test')
    await user.click(submitButton())
    expect(await screen.findByRole('heading', { name: 'Registration request received' })).toBeVisible()
    expect(registerUser).toHaveBeenCalledTimes(2)
  })
})
