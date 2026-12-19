import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'
import './WeeklyReportsPage.jsx'

const root = '/api/v1/reports/weekly'
const week = { start: '2026-12-14', end: '2026-12-20', timezone: 'Asia/Kolkata' }
const profile = { id: 'owner', name: 'Synthetic User', email: 'example@example.test', role: 'USER' }
const base = { id: 'saved', period: week, generatedAt: '2026-12-21T12:00:00Z' }
const mood = {
  recordedDays: 3, averageMood: 4, distribution: { VERY_LOW: 0, LOW: 0, NEUTRAL: 1, GOOD: 1, VERY_GOOD: 1 },
  dailyTrend: [3, null, 4, null, null, null, 5].map((moodScore, index) => ({ date: '2026-12-' + (14 + index), moodScore })),
}
const statistics = {
  mood, activity: { activeDays: 3, conversations: 2 },
  comparison: { previousMoodDays: 3, previousAverage: 3, averageDifference: 1, minimumMoodDays: 3, previousActiveDays: 3, previousConversations: 1 },
  coverage: { moodDays: 3, availableInsights: 1, conversationsWithoutInsights: 1, incompleteInsights: true, includesConversationActivity: true },
  evidence: [{ ref: 'e1', kind: 'THEME', text: 'Work pressure', observations: 1 }, { ref: 'e2', kind: 'POSITIVE', text: 'Took a quiet break', observations: 1 }],
}
const full = { ...base, status: 'COMPLETED', statistics, reflection: {
  overview: 'You talked about making time for a pause.',
  details: { reflections: [], suggestions: [{ title: 'Try a pause', description: 'If it feels helpful, make time to pause.' }], question: 'What felt helpful this week?' },
} }

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} }))
afterEach(() => vi.unstubAllGlobals())

function open(route, options = {}) {
  const state = { availability: { period: week, status: 'NOT_GENERATED' }, detail: full, writes: [], events: [], history: [], ...options }
  function response(config, data, status = 200) { return { config, data, status, headers: {} } }
  const client = axios.create({
    adapter: async (config) => {
      const { url, method } = config
      if (url.endsWith('/consents')) return response(config, { consents: { PRIVACY_POLICY: { currentVersionAccepted: true } } })
      if (url === '/api/v1/users/me') return response(config, profile)
      if (url.endsWith('/moods/today')) return response(config, { timezone: 'UTC', entryDate: '2026-12-21', entry: null })
      if (url === root + '/availability') return response(config, state.availability)
      if (url === root) return response(config, { items: state.history, hasNext: false })
      if (url === root + '/generate') {
        state.writes.push('generate')
        await state.onGenerate?.()
        return response(config, { ...base, status: 'PROCESSING' }, 202)
      }
      if (url === root + '/saved/retry') {
        state.writes.push('retry')
        state.detail = full
        return response(config, { ...base, status: 'PROCESSING' }, 202)
      }
      if (url === root + '/saved/feedback') {
        const body = JSON.parse(config.data)
        state.writes.push(body)
        return response(config, body)
      }
      if (url === root + '/saved/events') {
        state.events.push(JSON.parse(config.data).type)
        return response(config, null, 204)
      }
      if (url === root + '/saved' && method === 'get' && !state.detailError) return response(config, state.detail)
      throw new AxiosError('Synthetic response', 'TEST', config, null, response(config, {}, state.detailError ?? 404))
    },
  })
  const auth = createAuthSession({
    refresh: state.anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic', user: profile }),
  }, client)
  render(<MemoryRouter initialEntries={[route]}><AuthProvider session={auth}><App /></AuthProvider></MemoryRouter>)
  return { state, user: userEvent.setup() }
}

describe('weekly reports', () => {
  it('shows a private dashboard entry point and the server date range', async () => {
    open('/dashboard', { availability: { ...base, status: 'COMPLETED' } })
    expect(await screen.findByText('Your weekly reflection is ready')).toBeVisible()
    expect(screen.getByText('Dec 14 – Dec 20, 2026')).toBeVisible()
    expect(screen.getByRole('link', { name: 'Open weekly report' })).toHaveAttribute('href', '/reports/weekly/saved')
    expect(screen.queryByText(full.reflection.overview)).toBeNull()
  })

  it('shows an empty completed week without generating a report', async () => {
    const { state } = open('/reports/weekly', { availability: { period: week, status: 'INSUFFICIENT_DATA' } })
    expect(await screen.findByRole('heading', { name: 'A little more information is needed' })).toBeVisible()
    expect(screen.queryByRole('button', { name: 'Create weekly reflection' })).toBeNull()
    expect(state.writes).toHaveLength(0)
  })

  it('prevents duplicate generation and polls an active report to completion', async () => {
    let finish
    const { state } = open('/reports/weekly', {
      detail: { ...base, status: 'PROCESSING' }, onGenerate: () => new Promise((resolve) => { finish = resolve }),
    })
    const button = await screen.findByRole('button', { name: 'Create weekly reflection' })
    fireEvent.click(button)
    fireEvent.click(button)
    await waitFor(() => expect(finish).toBeTypeOf('function'))
    expect(state.writes).toEqual(['generate'])
    finish()
    expect(await screen.findByText('Preparing your weekly reflection…')).toBeVisible()
    state.detail = full
    expect(await screen.findByText(full.reflection.overview, {}, { timeout: 3500 })).toBeVisible()
    expect(state.events.filter((event) => event === 'OPENED')).toHaveLength(1)
  })

  it('shows actual mood days, themes and comparison and submits and updates feedback', async () => {
    const { user, state } = open('/reports/weekly/saved')
    expect(await screen.findByText('Took a quiet break')).toBeVisible()
    await user.click(screen.getByText('Daily check-ins'))
    expect(screen.getAllByText('No check-in')).toHaveLength(4)
    expect(screen.getByText(/changed by \+1\.0 points/)).toBeVisible()
    expect(screen.getByText('Work pressure')).toBeVisible()
    expect(screen.queryByText(/Recurring/)).toBeNull()
    await user.click(screen.getByRole('radio', { name: 'Helpful', exact: true }))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Reason (optional)' }), 'RELEVANT')
    await user.click(screen.getByRole('button', { name: 'Send feedback' }))
    expect(await screen.findByText('Your feedback was saved.')).toBeVisible()
    await user.click(screen.getByRole('radio', { name: 'Not helpful' }))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Reason (optional)' }), 'TOO_GENERIC')
    await user.click(screen.getByRole('button', { name: 'Update feedback' }))
    await waitFor(() => expect(state.writes).toEqual([{ helpful: true, reason: 'RELEVANT' }, { helpful: false, reason: 'TOO_GENERIC' }]))
  })

  it('shows a partial report and supports retry after provider failure', async () => {
    const { user, state } = open('/reports/weekly/saved', {
      detail: { ...base, status: 'PARTIAL', statistics, retryable: true, reason: 'PROVIDER_UNAVAILABLE' },
    })
    expect(await screen.findByText('Your statistics are available. Personalized reflections are temporarily unavailable.')).toBeVisible()
    expect(screen.getByRole('heading', { name: 'Mood journey' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Retry reflection' }))
    expect(await screen.findByText(full.reflection.overview)).toBeVisible()
    expect(state.writes).toEqual(['retry'])
  })

  it('shows a history link, blocks stale content and handles unavailable access', async () => {
    const { user } = open('/reports/weekly', { history: [{ ...base, status: 'STALE' }],
      detail: { ...base, statistics, reflection: full.reflection, status: 'STALE', retryable: true } })
    await user.click(await screen.findByRole('link', { name: 'Dec 14 – Dec 20, 2026' }))
    expect(await screen.findByRole('button', { name: 'Regenerate reflection' })).toBeVisible()
    expect(screen.queryByText(full.reflection.overview)).toBeNull()
    expect(screen.queryByText('Took a quiet break')).toBeNull()
  })

  it('shows consent review and handles forbidden report details', async () => {
    open('/reports/weekly', { availability: { period: week, status: 'CONSENT_REQUIRED' } })
    expect(await screen.findByRole('link', { name: 'Review the privacy notice' })).toHaveAttribute('href', '/onboarding')
    expect(screen.queryByRole('button', { name: 'Create weekly reflection' })).toBeNull()
  })

  it('shows an unavailable state for a missing or foreign report', async () => {
    open('/reports/weekly/saved', { detailError: 404 })
    expect(await screen.findByRole('alert')).toHaveTextContent('This report is unavailable.')
    expect(screen.queryByRole('heading', { name: 'Mood journey' })).toBeNull()
  })

  it('redirects an unauthenticated visitor to sign in', async () => {
    open('/reports/weekly/saved', { anonymous: true })
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
  })
})
