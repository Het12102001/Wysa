import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../services/api.js'
import { notificationReturn } from '../notifications/notificationApi.js'
import EmailVerificationStatus from './EmailVerificationStatus.jsx'
import VerifyEmailPage from './VerifyEmailPage.jsx'

vi.mock('../../services/api.js', () => ({ api: { post: vi.fn() }, apiOptions: {} }))

afterEach(() => {
  vi.resetAllMocks()
  window.history.replaceState(null, '', '/')
})

describe('email verification', () => {
  it('scrubs the fragment and consumes the token only after confirmation', async () => {
    const token = 'a'.repeat(43)
    window.history.replaceState(null, '', '/verify-email#token=' + token)
    api.post.mockResolvedValueOnce({ status: 204 })
    render(<MemoryRouter><VerifyEmailPage /></MemoryRouter>)
    expect(window.location.hash).toBe('')
    expect(api.post).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Verify email address' }))
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Email verified' })).toHaveFocus())
    expect(notificationReturn('/settings', '', '#email-verification')).toBe('/settings#email-verification')
    expect(api.post).toHaveBeenCalledOnce()
    expect(api.post).toHaveBeenCalledWith('/api/v1/auth/verify-email', { token }, { headers: { 'X-MindReflect-CSRF': '1' } })
  })

  it('gives a safe way back to settings when the token has expired', async () => {
    window.history.replaceState(null, '', '/verify-email#token=' + 'a'.repeat(43))
    api.post.mockRejectedValueOnce({ response: { status: 400 } })
    render(<MemoryRouter><VerifyEmailPage /></MemoryRouter>)
    fireEvent.click(screen.getByRole('button', { name: 'Verify email address' }))
    await waitFor(() => expect(screen.getByRole('heading', { name: 'Verification link unavailable' })).toHaveFocus())
    expect(screen.getByRole('link', { name: 'Go to account settings' })).toHaveAttribute('href', '/settings#email-verification')
  })

  it('shows resend and explains a cooldown without leaking provider data', async () => {
    const client = {
      get: vi.fn().mockResolvedValue({ data: { verified: false, available: true } }),
      post: vi.fn().mockResolvedValueOnce({ status: 202 }).mockRejectedValueOnce({ response: { status: 429 } }),
    }
    render(<EmailVerificationStatus client={client} />)
    fireEvent.click(await screen.findByRole('button', { name: 'Send verification link' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Check your inbox')
    fireEvent.click(screen.getByRole('button', { name: 'Resend verification link' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Please wait')
  })
})
