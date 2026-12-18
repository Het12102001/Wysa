import axios, { AxiosError } from 'axios'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'

import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'

const profile = { id: 'account-test', name: 'Test User', email: 'user@example.test', role: 'USER', createdAt: '2026-12-18T10:00:00Z' }
const typeNames = ['PRIVACY_POLICY', 'AI_PROCESSING', 'CONVERSATION_ANALYSIS', 'REPORT_GENERATION']

function open(path, { acknowledged = false, anonymous = false, failPreferences = false } = {}) {
  const decisions = new Map(typeNames.map((type) => [type, type === 'PRIVACY_POLICY' && acknowledged]))
  const server = {
    preferences: { timezone: 'UTC', weeklyReportEnabled: true, monthlyReportEnabled: true, notificationsEnabled: true },
    events: [],
    deletionAttempts: [],
    deleted: false,
  }
  const currentConsent = () => ({
    policyVersion: '1.0',
    consents: Object.fromEntries(typeNames.map((type) => [type, {
      granted: decisions.get(type), currentVersionAccepted: decisions.get(type),
    }])),
  })
  function response(config, data, status = 200) {
    return { config, data, status, headers: {} }
  }

  function failure(config, status, code) {
    return new AxiosError('Synthetic error', 'TEST', config, null, response(config, { code }, status))
  }

  const client = axios.create({
    adapter: async (config) => {
      expect(config.headers.get('Authorization')).toBe('Bearer access-in-memory')
      if (config.url.endsWith('/preferences')) {
        if (failPreferences) {
          failPreferences = false
          throw failure(config, 500, 'SERVER_ERROR')
        }
        if (config.method === 'put') server.preferences = JSON.parse(config.data)
        return response(config, server.preferences)
      }
      if (config.url.endsWith('/consents')) {
        if (config.method === 'post') {
          const event = JSON.parse(config.data)
          server.events.push(event)
          decisions.set(event.consentType, event.granted)
        }
        return response(config, currentConsent())
      }
      if (config.method === 'delete') {
        const input = JSON.parse(config.data)
        expect(config.headers.get('X-MindReflect-CSRF')).toBe('1')
        expect(config.withCredentials).toBe(true)
        server.deletionAttempts.push(input)
        if (input.password !== 'TestPassword@123') throw failure(config, 403, 'INCORRECT_PASSWORD')
        server.deleted = true
        return response(config, null, 204)
      }
      return response(config, profile)
    },
  })
  const requests = {
    refresh: anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'access-in-memory', user: profile }),
    logout: vi.fn().mockResolvedValue(undefined),
  }
  const session = createAuthSession(requests, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={session}><App /></AuthProvider></MemoryRouter>)
  return { server, user: userEvent.setup(), session }
}

async function reachConsentStep(user) {
  await screen.findByRole('heading', { name: 'Welcome to MindReflect AI' })
  await user.click(screen.getByRole('button', { name: 'Continue' }))
  expect(screen.getByRole('heading', { name: 'Privacy and consent' })).toBeVisible()
}

describe('privacy and preferences', () => {
  it('redirects to onboarding and completes with optional consent off', async () => {
    const { user, server } = open('/dashboard')
    await reachConsentStep(user)
    for (const title of ['AI processing', 'Conversation analysis', 'Report generation']) {
      expect(screen.getByRole('checkbox', { name: title })).not.toBeChecked()
    }
    await user.click(screen.getByRole('button', { name: 'Continue' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Acknowledge the privacy notice')
    await user.click(screen.getByRole('checkbox', { name: 'I acknowledge the privacy notice' }))
    await user.click(screen.getByRole('button', { name: 'Continue' }))
    expect(screen.getByLabelText('Timezone')).toHaveValue('UTC')
    await user.selectOptions(screen.getByLabelText('Timezone'), 'Asia/Kolkata')
    await user.click(screen.getByRole('button', { name: 'Finish setup' }))
    expect(await screen.findByRole('heading', { name: 'Your setup is complete' })).toBeVisible()
    expect(server.events).toEqual([{ consentType: 'PRIVACY_POLICY', granted: true, policyVersion: '1.0' }])
    expect(server.preferences.timezone).toBe('Asia/Kolkata')
    await user.click(screen.getByRole('link', { name: 'Go to dashboard' }))
    expect(await screen.findByRole('heading', { name: 'Welcome, Test User' })).toBeVisible()
  })

  it('records a selected onboarding permission separately from the privacy acknowledgement', async () => {
    const { user, server } = open('/onboarding')
    await reachConsentStep(user)
    await user.click(screen.getByRole('checkbox', { name: 'I acknowledge the privacy notice' }))
    await user.click(screen.getByRole('checkbox', { name: 'AI processing' }))
    await user.click(screen.getByRole('button', { name: 'Continue' }))
    await user.click(screen.getByRole('button', { name: 'Finish setup' }))
    await screen.findByRole('heading', { name: 'Your setup is complete' })
    expect(server.events.map(({ consentType }) => consentType)).toEqual(['AI_PROCESSING', 'PRIVACY_POLICY'])
  })

  it('renders settings and saves preferences without granting consent', async () => {
    const { user, server } = open('/settings')
    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeVisible()
    expect(screen.getByText('user@example.test')).toBeVisible()
    expect(screen.getByRole('checkbox', { name: 'Weekly reports' })).toBeChecked()
    await user.selectOptions(screen.getByLabelText('Timezone'), 'America/New_York')
    await user.click(screen.getByRole('checkbox', { name: 'Weekly reports' }))
    await user.click(screen.getByRole('button', { name: 'Save preferences' }))
    expect(await screen.findByText('Preferences saved.')).toBeVisible()
    expect(server.preferences).toMatchObject({ timezone: 'America/New_York', weeklyReportEnabled: false })
    expect(server.events).toEqual([])
  })

  it('grants and withdraws optional consent from settings', async () => {
    const { user, server } = open('/settings', { acknowledged: true })
    await user.click(await screen.findByRole('button', { name: 'Grant AI processing' }))
    expect(await screen.findByRole('heading', { name: 'AI processing · Granted' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Withdraw AI processing' }))
    expect(await screen.findByRole('heading', { name: 'AI processing · Off' })).toBeVisible()
    expect(screen.getByText('AI chat, conversation analysis, and AI reports stay unavailable.')).toBeVisible()
    expect(server.events.map(({ granted }) => granted)).toEqual([true, false])
  })

  it('shows loading and recovers from a settings request error', async () => {
    const { user } = open('/settings', { failPreferences: true })
    expect(screen.getByRole('status')).toBeVisible()
    expect(await screen.findByRole('alert')).toHaveTextContent('We could not load')
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('heading', { name: 'Settings' })).toBeVisible()
  })

  it('requires explicit confirmation and handles a wrong password before deleting', async () => {
    const { user, server, session } = open('/settings', { acknowledged: true })
    await user.click(await screen.findByRole('button', { name: 'Delete account', exact: true }))
    expect(screen.getByRole('dialog', { name: 'Delete your account?' })).toBeVisible()
    await user.type(screen.getByLabelText('Current password'), 'Incorrect@123')
    await user.type(screen.getByLabelText('Type DELETE to confirm'), 'delete')
    const submit = screen.getByRole('button', { name: 'Permanently delete account' })
    await user.click(submit)
    expect(screen.getByRole('alert')).toHaveTextContent('Type DELETE to confirm.')
    expect(server.deletionAttempts).toHaveLength(0)
    await user.clear(screen.getByLabelText('Type DELETE to confirm'))
    await user.type(screen.getByLabelText('Type DELETE to confirm'), 'DELETE')
    await user.click(submit)
    expect(await screen.findByText('The current password is incorrect.')).toBeVisible()
    await user.clear(screen.getByLabelText('Current password'))
    await user.type(screen.getByLabelText('Current password'), 'TestPassword@123')
    await user.click(submit)
    expect(await screen.findByRole('link', { name: 'Create an account' })).toBeVisible()
    expect(server.deleted).toBe(true)
    expect(session.getSnapshot()).toEqual({ status: 'anonymous', user: null })
  })

  it.each(['/settings', '/onboarding'])('redirects an anonymous visit to %s', async (path) => {
    open(path, { anonymous: true })
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
  })
})
