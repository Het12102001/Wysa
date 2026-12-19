import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'
import './MonthlyReportsPage.jsx'

const root = '/api/v1/reports/monthly'
const route = '/reports/monthly'
const period = { start: '2026-11-01', end: '2026-11-30', timezone: 'Asia/Kolkata' }
const older = { start: '2026-10-01', end: '2026-10-31', timezone: 'UTC' }
const profile = { id: 'synthetic', name: 'Monthly User', email: 'monthly@example.test', role: 'USER' }
const base = { id: 'month-report', period, generatedAt: '2026-12-02T10:00:00Z' }
const statistics = {
  mood: {
    recordedDays: 7, totalDays: 30, averageMood: 4, highestMood: 5, lowestMood: 3,
    distribution: { VERY_LOW: 0, LOW: 0, NEUTRAL: 1, GOOD: 4, VERY_GOOD: 2 },
    dailyTrend: Array.from({ length: 30 }, (_, index) => ({
      date: '2026-11-' + String(index + 1).padStart(2, '0'), moodScore: [3, 4, null, 4, 5, null, 4, 4, 5][index] ?? null,
    })),
  },
  activity: { activeDays: 8, conversations: 3 },
  comparison: { previousMoodDays: 7, previousAverage: 3.5, averageDifference: 0.5, minimumMoodDays: 7, previousConversations: 2 },
  coverage: { moodDays: 7, availableInsights: 2, conversationsWithoutInsights: 1, incompleteInsights: true, includesConversationActivity: true },
  evidence: [
    { ref: 'e1', kind: 'THEME', text: 'Finding time for breaks', observations: 2 },
    { ref: 'e2', kind: 'THEME', text: 'Evening reading', observations: 1 },
    { ref: 'e3', kind: 'POSITIVE', text: 'Finished a creative project', observations: 1 },
  ],
  month: {
    checkInRate: 23.3, mostFrequentMoods: ['GOOD'], highestDays: ['2026-11-05', '2026-11-09'], lowestDays: ['2026-11-01'],
    weeks: [
      { start: '2026-11-01', end: '2026-11-01', partial: true, checkIns: 1, averageMood: 3, activeDays: 1, conversations: 0 },
      { start: '2026-11-02', end: '2026-11-08', partial: false, checkIns: 5, averageMood: 4.2, activeDays: 5, conversations: 1 },
      { start: '2026-11-30', end: '2026-11-30', partial: true, checkIns: 0, averageMood: null, activeDays: 0, conversations: 0 },
    ],
    previousComparison: {
      checkInsThisMonth: 23.3, checkInsPreviousMonth: 22.6, activeThisMonth: 26.7, activePreviousMonth: 25.8,
      conversationsThisMonth: 0.7, conversationsPreviousMonth: 0.5,
    },
    themeComparisonAvailable: true, previousInsightCount: 2,
    themeChanges: [{ theme: 'Finding time for breaks', currentConversations: 2, previousConversations: 0 }],
  },
}
const complete = { ...base, status: 'COMPLETED', statistics, reflection: {
  overview: 'You described making time for quieter breaks.',
  details: { reflections: ['You finished a creative project.'], suggestions: [
    { title: 'Keep a moment for yourself', description: 'If helpful, set aside a quiet break.' },
    { title: 'Notice small changes', description: 'Consider recording how a break felt.' },
  ], question: null },
} }

beforeEach(() => vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} }))
afterEach(() => vi.unstubAllGlobals())

function open(path, overrides = {}) {
  const state = {
    availability: { ...base, id: null, status: 'NOT_GENERATED' },
    detail: complete, history: [], writes: [], requests: [], events: [], ...overrides,
  }
  const client = axios.create({
    adapter: async (config) => {
      const { url, method, params } = config
      const response = (data, status = 200) => ({ config, data, status, headers: {} })
      if (url.endsWith('/consents')) return response({ consents: { PRIVACY_POLICY: { currentVersionAccepted: true } } })
      if (url === '/api/v1/users/me') return response(profile)
      if (url.endsWith('/moods/today')) return response({ entryDate: '2026-12-02', timezone: 'UTC', entry: null })
      if (url === root + '/availability') {
        state.requests.push(params?.month ?? null)
        return response(params?.month === '2026-10' ? { period: older, status: 'INSUFFICIENT_DATA' } : state.availability)
      }
      if (url === root) return response({ items: state.history, hasNext: false })
      if (url === root + '/generate') {
        state.writes.push('generate')
        await state.start?.()
        return response({ ...base, status: 'PROCESSING' }, 202)
      }
      if (url === root + '/month-report/retry') {
        state.writes.push('retry')
        state.detail = complete
        return response({ ...base, status: 'PROCESSING' }, 202)
      }
      if (url === root + '/month-report/feedback') {
        const body = JSON.parse(config.data)
        state.writes.push(body)
        return response(body)
      }
      if (url === root + '/month-report/events') {
        state.events.push(JSON.parse(config.data).type)
        return response(null, 204)
      }
      if (url === root + '/month-report' && method === 'get' && !state.detailError) return response(state.detail)
      throw new AxiosError('Synthetic failure', 'TEST', config, null, response({}, state.detailError ?? 404))
    },
  })
  const auth = createAuthSession({
    refresh: state.anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic', user: profile }),
  }, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={auth}><App /></AuthProvider></MemoryRouter>)
  return { state, user: userEvent.setup() }
}

describe('monthly reports', () => {
  it('provides a dashboard entry for the available month', async () => {
    open('/dashboard', { availability: { ...base, status: 'COMPLETED' } })
    expect(await screen.findByRole('heading', { name: 'Monthly reflection' })).toBeVisible()
    expect(await screen.findByText('Your monthly reflection is ready')).toBeVisible()
    expect(screen.getByRole('link', { name: 'Open monthly report' })).toHaveAttribute('href', route + '/month-report')
    expect(screen.queryByText(complete.reflection.overview)).toBeNull()
  })

  it('lets users select completed months and reports insufficient data without generation', async () => {
    const { state, user } = open(route)
    const selector = await screen.findByRole('combobox', { name: 'Report month' })
    expect(within(selector).getAllByRole('option')).toHaveLength(12)
    await user.selectOptions(selector, '2026-10')
    expect(await screen.findByText('This month needs a mood check-in or eligible conversation activity before a reflection can be created.')).toBeVisible()
    expect(state.requests).toContain('2026-10')
    expect(state.writes).toHaveLength(0)
    expect(screen.getByRole('link', { name: 'Weekly' })).toHaveAttribute('href', '/reports/weekly')
  })

  it('starts one generation request and polls to completion', async () => {
    let finish
    const { state } = open(route, { detail: { ...base, status: 'PROCESSING' },
      start: () => new Promise(resolve => { finish = resolve }) })
    const action = await screen.findByRole('button', { name: 'Create monthly reflection' })
    fireEvent.click(action)
    fireEvent.click(action)
    await waitFor(() => expect(finish).toBeTypeOf('function'))
    expect(state.writes).toEqual(['generate'])
    finish()
    expect(await screen.findByText('Preparing your monthly reflection…')).toBeVisible()
    state.detail = complete
    expect(await screen.findByText(complete.reflection.overview, {}, { timeout: 3500 })).toBeVisible()
    expect(state.events.filter(event => event === 'OPENED')).toHaveLength(1)
  })

  it('renders mood gaps, clipped weeks, calibrated comparison, and supported progress', async () => {
    const { state, user } = open(route + '/month-report')
    expect(await screen.findByRole('heading', { name: 'Mood across the month' })).toBeVisible()
    expect(screen.getByRole('group', { name: 'Mood trend from 1 to 5' })).toBeVisible()
    await user.click(screen.getByText('Daily check-ins'))
    expect(screen.getAllByText('No check-in')).toHaveLength(23)
    expect(screen.getAllByText('Partial calendar week')).toHaveLength(2)
    expect(screen.getByText('Finished a creative project')).toBeVisible()
    expect(screen.getAllByText(/Recurring ·/)).toHaveLength(1)
    await user.click(screen.getByText('Compare with the previous month'))
    expect(screen.getByText('22.6%')).toBeVisible()
    expect(screen.getByText('The recorded average changed by +0.5 points.')).toBeVisible()
    await waitFor(() => expect(state.events).toContain('COMPARISON_VIEWED'))
    await user.click(screen.getByText('Compare with the previous month'))
    await user.click(screen.getByText('Compare with the previous month'))
    expect(state.events.filter(event => event === 'COMPARISON_VIEWED')).toHaveLength(1)
  })

  it('displays statistics when the provider fails and retries the narrative', async () => {
    const { user, state } = open(route + '/month-report', {
      detail: { ...base, status: 'PARTIAL', statistics, retryable: true, reason: 'PROVIDER_UNAVAILABLE' },
    })
    expect(await screen.findByText('Your statistics are available. Personalized reflections are temporarily unavailable.')).toBeVisible()
    expect(screen.getByRole('heading', { name: 'Week by week' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Retry reflection' }))
    expect(await screen.findByText(complete.reflection.overview)).toBeVisible()
    expect(state.writes).toEqual(['retry'])
  })

  it('provides history and hides invalidated content', async () => {
    const { user } = open(route, {
      history: [{ ...base, status: 'STALE' }],
      detail: { ...complete, status: 'STALE', retryable: true },
    })
    await user.click(await screen.findByRole('link', { name: 'November 2026' }))
    expect(await screen.findByRole('button', { name: 'Regenerate reflection' })).toBeVisible()
    expect(screen.queryByText(complete.reflection.overview)).toBeNull()
  })

  it('submits and updates helpfulness feedback without asking for private text', async () => {
    const { user, state } = open(route + '/month-report')
    await user.click(await screen.findByRole('radio', { name: 'Helpful', exact: true }))
    await user.click(screen.getByRole('button', { name: 'Send feedback' }))
    expect(await screen.findByText('Your feedback was saved.')).toBeVisible()
    await user.click(screen.getByRole('radio', { name: 'Not helpful' }))
    await user.selectOptions(screen.getByRole('combobox', { name: 'Reason (optional)' }), 'TOO_GENERIC')
    await user.click(screen.getByRole('button', { name: 'Update feedback' }))
    await waitFor(() => expect(state.writes).toEqual([{ helpful: true, reason: null }, { helpful: false, reason: 'TOO_GENERIC' }]))
    expect(screen.queryByRole('textbox')).toBeNull()
  })

  it('shows consent and unavailable states without rendering private report content', async () => {
    open(route, { availability: { period, status: 'CONSENT_REQUIRED' } })
    expect(await screen.findByRole('link', { name: 'Review the privacy notice' })).toHaveAttribute('href', '/onboarding')
    expect(screen.queryByRole('button', { name: 'Create monthly reflection' })).toBeNull()
  })

  it('handles a foreign or removed report', async () => {
    open(route + '/month-report', { detailError: 404 })
    expect(await screen.findByRole('alert')).toHaveTextContent('This report is unavailable.')
    expect(screen.queryByRole('heading', { name: 'Mood across the month' })).toBeNull()
  })
})
