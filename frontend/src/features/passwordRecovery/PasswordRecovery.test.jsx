import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, expect, it, vi } from 'vitest'
import { api } from '../../services/api.js'
import ForgotPasswordPage from './ForgotPasswordPage.jsx'
import ResetPasswordPage from './ResetPasswordPage.jsx'

vi.mock('../../services/api.js', () => ({ api: { post: vi.fn() }, apiOptions: {} }))

afterEach(() => {
  vi.resetAllMocks()
  window.history.replaceState(null, '', '/')
})

it('shows the same acknowledgement for any accepted reset request', async () => {
  api.post.mockResolvedValueOnce({ status: 202 })
  render(<MemoryRouter><ForgotPasswordPage /></MemoryRouter>)
  fireEvent.change(screen.getByLabelText('Email address'), { target: { value: 'synthetic@example.test' } })
  fireEvent.click(screen.getByRole('button', { name: 'Send reset link' }))
  expect(await screen.findByRole('status')).toHaveTextContent('If an account matches that email address')
  expect(api.post).toHaveBeenCalledWith('/api/v1/auth/forgot-password', { email: 'synthetic@example.test' },
    { headers: { 'X-MindReflect-CSRF': '1' } })
})

it('clears the link fragment and submits only matching passwords', async () => {
  const token = 'a'.repeat(43)
  window.history.replaceState(null, '', '/reset-password#token=' + token)
  api.post.mockRejectedValueOnce({ response: { status: 400, data: { code: 'INVALID_PASSWORD_RESET_LINK' } } })
  render(<MemoryRouter><ResetPasswordPage /></MemoryRouter>)
  expect(window.location.hash).toBe('')
  const password = 'Synthetic@12345'
  fireEvent.change(screen.getByLabelText('New password', { exact: true }), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Update password' }))
  expect(screen.getByText('Passwords do not match.')).toBeVisible()
  expect(api.post).not.toHaveBeenCalled()
  fireEvent.change(screen.getByLabelText('Confirm new password', { exact: true }), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Update password' }))
  await waitFor(() => expect(screen.getByRole('heading', { name: 'Reset link unavailable' })).toHaveFocus())
  expect(screen.getByRole('link', { name: 'Request a new link' })).toHaveAttribute('href', '/forgot-password')
  expect(api.post).toHaveBeenCalledWith('/api/v1/auth/reset-password', { token, password },
    { headers: { 'X-MindReflect-CSRF': '1' } })
})
