import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'
import '../reports/WeeklyReportsPage.jsx'
import '../reports/MonthlyReportsPage.jsx'

const root = '/api/v1/notifications'
const profile = { id: 'synthetic', name: 'Synthetic User', email: 'synthetic@example.test', role: 'USER', createdAt: '2026-06-01T00:00:00Z' }
const weekly = { id: '00000000-0000-4000-8000-000000000001', cadence: 'WEEKLY', periodStart: '2026-05-25',
  title: 'Your weekly reflection is available', message: 'Take a moment when ready.', createdAt: '2026-06-01T09:00:00Z', readAt: null }
const monthly = { ...weekly, id: '00000000-0000-4000-8000-000000000002', cadence: 'MONTHLY', periodStart: '2026-05-01',
  title: 'Your monthly reflection is available' }
const settings = { timezone: 'UTC', weekly: true, monthly: true, inApp: true, email: false, deliveryTime: '09:00:00',
  quietStart: '22:00:00', quietEnd: '08:00:00', emailVerified: true, emailConfigured: true }
const consents = Object.fromEntries(['PRIVACY_POLICY', 'AI_PROCESSING', 'CONVERSATION_ANALYSIS', 'REPORT_GENERATION']
  .map(key => [key, { granted: key === 'PRIVACY_POLICY', currentVersionAccepted: key === 'PRIVACY_POLICY' }]))

function open(path, overrides = {}) {
  const state = { notifications: [{ ...weekly }, { ...monthly }], settings: { ...settings }, requests: [], actions: [], ...overrides }
  const client = axios.create({
    adapter: async config => {
      const { url, method, params } = config
      const input = config.data && JSON.parse(config.data)
      const response = (data, status = 200) => ({ data, status, config, headers: {} })
      const fail = status => { throw new AxiosError('Synthetic failure', 'TEST', config, null, response({}, status)) }
      const count = () => state.notifications.filter(item => !item.readAt).length
      const row = id => state.notifications.find(item => item.id === id)
      if (url === root + '/unread-count') return response({ count: count() })
      if (url === root) {
        if (state.wait) await state.wait
        if (state.error) fail(503)
        const items = state.paged ? state.notifications.slice(params.page, params.page + 1) : state.notifications
        return response({ items, page: params.page, hasNext: Boolean(state.paged && params.page === 0), unreadCount: count() })
      }
      if (url === root + '/read-all') {
        state.notifications.forEach(item => { item.readAt = item.createdAt })
        return response(null, 204)
      }
      if (url.startsWith(root + '/') && url.endsWith('/read')) {
        row(url.split('/').at(-2)).readAt = weekly.createdAt
        return response(null, 204)
      }
      if (url.startsWith(root + '/') && url.endsWith('/open')) {
        state.actions.push(input.channel)
        if (state.unavailable) fail(409)
        const item = row(url.split('/').at(-2))
        item.readAt = item.createdAt
        return response({ cadence: item.cadence, periodStart: item.periodStart, reportId: null })
      }
      if (url === root + '/preferences') {
        if (method === 'put') {
          state.saved = input
          Object.assign(state.settings, input)
        }
        return response(state.settings)
      }
      if (url.endsWith('/consents')) return response({ policyVersion: '1.0', consents })
      if (url === '/api/v1/users/me') return response(profile)
      if (url === '/api/v1/users/me/preferences' || url === '/api/v1/preferences') {
        return response({ timezone: 'UTC', weeklyReportEnabled: true, monthlyReportEnabled: true, notificationsEnabled: true })
      }
      if (url.endsWith('/moods/today')) return response({ entryDate: '2026-06-01', timezone: 'UTC', entry: null })
      if (url.includes('/reports/') && url.endsWith('/availability')) {
        state.requests.push(params ?? {})
        return response({ period: { start: params?.weekStart ?? '2026-05-01', end: '2026-05-31', timezone: 'UTC' }, status: 'NOT_GENERATED' })
      }
      if (url.match(/\/reports\/(weekly|monthly)$/)) return response({ items: [], hasNext: false })
      fail(404)
    },
  })
  const session = createAuthSession({
    refresh: state.anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic', user: profile }),
    login: vi.fn().mockResolvedValue({ accessToken: 'synthetic', user: profile }),
  }, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={session}><App /></AuthProvider></MemoryRouter>)
  return { state, user: userEvent.setup() }
}

describe('report notifications', () => {
  it('opens the bell preview and shows the number of unread reminders', async () => {
    const { user } = open('/dashboard')
    const bell = await screen.findByLabelText('Notifications, 2 unread')
    await user.click(bell)
    const preview = await screen.findByRole('region', { name: 'Recent notifications' })
    expect(await within(preview).findByText(weekly.title)).toBeVisible()
    expect(within(preview).getByRole('link', { name: 'View all notifications' })).toHaveAttribute('href', '/notifications')
    await user.keyboard('{Escape}')
    expect(bell).toHaveFocus()
    expect(preview).not.toBeInTheDocument()
  })

  it('marks individual notifications and all remaining reminders as read', async () => {
    const { user } = open('/notifications')
    await screen.findByText(weekly.title)
    const [first] = screen.getAllByRole('button', { name: 'Mark as read' })
    await user.click(first)
    expect(await screen.findByLabelText('Notifications, 1 unread')).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Mark all as read' }))
    expect(await screen.findByLabelText('Notifications')).toBeVisible()
    expect(screen.queryByRole('button', { name: 'Mark as read' })).toBeNull()
  })

  it('passes the exact historical weekly period and does not generate on open', async () => {
    const { state, user } = open('/notifications', { paged: true })
    await user.click(await screen.findByRole('button', { name: 'View weekly reflection' }))
    await screen.findByRole('heading', { name: 'Weekly reflections' }, { timeout: 5000 })
    await screen.findByRole('button', { name: 'Create weekly reflection' })
    expect(state.requests).toContainEqual({ weekStart: '2026-05-25' })
    expect(state.actions).toEqual(['IN_APP'])
  })

  it('paginates and opens the selected monthly period', async () => {
    const { state, user } = open('/notifications', { paged: true })
    await user.click(await screen.findByRole('button', { name: 'Older notifications' }))
    expect(await screen.findByText(monthly.title)).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'View monthly reflection' }))
    await screen.findByRole('heading', { name: 'Monthly reflections' })
    await waitFor(() => expect(state.requests).toContainEqual({ month: '2026-05' }))
  })

  it('provides a safe alternative when the destination no longer exists', async () => {
    const { user } = open('/notifications', { unavailable: true })
    await user.click(await screen.findByRole('button', { name: 'View weekly reflection' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('This reflection is no longer available.')
    expect(screen.getByRole('link', { name: 'Browse reflections' })).toHaveAttribute('href', '/reports/weekly')
  })

  it('gives loading, failure, retry, and empty feedback', async () => {
    let continueLoading
    const { state, user } = open('/notifications', { notifications: [], error: true,
      wait: new Promise(resolve => { continueLoading = resolve }) })
    expect(await screen.findByText('Loading notifications…')).toBeVisible()
    continueLoading()
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load notifications.')
    state.error = false
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText(/No notifications to show/)).toBeVisible()
  })

  it('saves email opt-in and overnight quiet hours', async () => {
    const { state, user } = open('/settings')
    const box = await screen.findByRole('checkbox', { name: 'Email delivery' })
    expect(box).toBeEnabled()
    await user.click(box)
    fireEvent.change(screen.getByLabelText('Quiet hours start'), { target: { value: '21:30' } })
    fireEvent.change(screen.getByLabelText('Quiet hours end'), { target: { value: '07:30' } })
    await user.click(screen.getByRole('button', { name: 'Save notification preferences' }))
    expect(await screen.findByText('Notification preferences saved.')).toBeVisible()
    expect(state.saved).toMatchObject({ email: true, quietStart: '21:30', quietEnd: '07:30' })
  })

  it('blocks email opt-in without verification', async () => {
    open('/settings', { settings: { ...settings, emailVerified: false } })
    expect(await screen.findByRole('checkbox', { name: 'Email delivery' })).toBeDisabled()
  })
})
