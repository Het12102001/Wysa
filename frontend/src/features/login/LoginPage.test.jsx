import axios from 'axios'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'

import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'

const profile = { id: 'test-user', name: 'Test User', email: 'test@example.test', role: 'USER' }
const authenticated = { accessToken: 'test-access-token', user: profile }

function open(path = '/login', overrides = {}) {
  const requests = {
    login: vi.fn().mockResolvedValue(authenticated),
    refresh: vi.fn().mockRejectedValue({ response: { status: 401 } }),
    logout: vi.fn().mockResolvedValue(undefined),
    ...overrides,
  }
  const client = axios.create({
    adapter: async (config) => ({
      config,
      data: config.url.endsWith('/consents')
        ? { consents: { PRIVACY_POLICY: { currentVersionAccepted: true } } }
        : profile,
      status: 200,
      headers: {},
    }),
  })
  const session = createAuthSession(requests, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={session}><App /></AuthProvider></MemoryRouter>)
  return { user: userEvent.setup(), requests }
}

async function fill(user, email = 'test@example.test') {
  await user.type(screen.getByLabelText('Email address'), email)
  await user.type(screen.getByLabelText('Password', { exact: true }), 'Test@12345')
}

describe('login and protected dashboard', () => {
  it('renders the accessible login form and registration link', async () => {
    const { user } = open()
    expect(screen.getByRole('heading', { name: 'Welcome back' })).toBeVisible()
    expect(screen.getByRole('link', { name: 'Create an account' })).toHaveAttribute('href', '/register')
    expect(screen.getByLabelText('Email address')).toBeRequired()
    await user.click(screen.getByRole('button', { name: 'Show password' }))
    expect(screen.getByLabelText('Password', { exact: true })).toHaveAttribute('type', 'text')
  })

  it('validates empty or malformed credentials before submission', async () => {
    const { user, requests } = open()
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(screen.getByText('Enter your email address.')).toBeVisible()
    expect(screen.getByText('Enter your password.')).toBeVisible()
    await fill(user, 'invalid')
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(screen.getByText('Enter a valid email address.')).toBeVisible()
    expect(requests.login).not.toHaveBeenCalled()
  })

  it('signs in and logs out through the protected dashboard', async () => {
    const { user, requests } = open()
    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('heading', { name: 'Welcome, Test User' })).toBeVisible()
    expect(requests.login).toHaveBeenCalledWith({ email: 'test@example.test', password: 'Test@12345' })
    await user.click(screen.getByRole('button', { name: 'Sign out' }))
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
    expect(requests.logout).toHaveBeenCalledOnce()
  })

  it('shows invalid credentials without triggering another refresh', async () => {
    const login = vi.fn().mockRejectedValue({ response: { status: 401 } })
    const { user, requests } = open('/login', { login })
    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password.')
    expect(requests.refresh).toHaveBeenCalledOnce()
  })

  it('handles network errors and prevents duplicate submits during loading', async () => {
    let fail
    const login = vi.fn().mockReturnValue(new Promise((resolve, reject) => { fail = reject }))
    const { user } = open('/login', { login })
    await fill(user)
    await user.click(screen.getByRole('button', { name: 'Sign in' }))
    const loading = screen.getByRole('button', { name: 'Signing in…' })
    expect(loading).toBeDisabled()
    fireEvent.submit(loading.closest('form'))
    expect(login).toHaveBeenCalledOnce()
    fail(new Error('Network error'))
    expect(await screen.findByRole('alert')).toHaveTextContent('Check your connection and try again.')
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled()
  })

  it('waits for session restoration before redirecting an unauthenticated visitor', async () => {
    let rejectRefresh
    const restoration = new Promise((resolve, reject) => { rejectRefresh = reject })
    open('/dashboard', { refresh: vi.fn().mockReturnValue(restoration) })
    expect(screen.getByRole('status')).toHaveTextContent('Checking your session')
    expect(screen.queryByRole('heading', { name: 'Welcome, Test User' })).not.toBeInTheDocument()
    rejectRefresh({ response: { status: 401 } })
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
  })

  it('restores a valid session after entering the protected route directly', async () => {
    const { requests } = open('/dashboard', { refresh: vi.fn().mockResolvedValue(authenticated) })
    expect(await screen.findByRole('heading', { name: 'Welcome, Test User' })).toBeVisible()
    expect(requests.login).not.toHaveBeenCalled()
  })
})
