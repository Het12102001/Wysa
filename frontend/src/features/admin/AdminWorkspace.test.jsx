import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'
import './AdminWorkspace.jsx'

const admin = { id: 'actor', name: 'Synthetic administrator', role: 'ADMIN' }
const account = { id: 'target', name: 'Synthetic member', email: 'synthetic@example.test', role: 'USER',
  status: 'ACTIVE', createdAt: '2026-12-01T10:00:00Z' }
const measured = (value, numerator = null, denominator = null) => ({ value, state: 'AVAILABLE', numerator, denominator })
const withheld = state => ({ value: null, state })
const KPI = { label: 'New registrations', current: measured(12), previous: measured(0), unit: 'count', definition: 'Recorded user registrations.' }
const metric = { label: 'Observed adoption', current: withheld('NOT_TRACKED'), unit: 'percent', definition: 'Observed source periods.' }
const trend = { title: 'Daily registrations', first: 'Registrations', kind: 'bar',
  points: [{ label: '2026-12-01', first: measured(12), second: null }] }
const retention = { title: 'Registration cohorts', columns: ['UTC week', 'Day 7', 'Day 30'], heatmap: true,
  rows: [[{ text: '2026-12-01' }, { value: measured(50, 6, 12) }, { value: withheld('INSUFFICIENT') }]] }
const funnel = { title: 'Report conversion', definition: 'A consistent measured cohort.',
  steps: [{ label: 'Eligible period', count: measured(12) }, { label: 'Report opened', count: measured(6), conversion: measured(50), dropOff: measured(50) }] }

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} })
  if (!HTMLDialogElement.prototype.showModal) {
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
      configurable: true, value() { this.setAttribute('open', '') },
    })
  }
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue({ width: 500, height: 235, top: 0, left: 0, right: 500, bottom: 235 })
})
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals() })

function open(path, options = {}) {
  const state = { requests: [], writes: [], account: { ...account }, fail: false, ...options }
  const user = options.standard ? { ...admin, role: 'USER' } : admin
  const client = axios.create({
    adapter: async config => {
      const { url, method, params } = config
      const respond = (data, status = 200) => ({ config, data, status, headers: {} })
      state.requests.push({ url, params })
      if (state.wait && url.endsWith('/overview')) await state.wait
      if (state.fail) throw new AxiosError('Synthetic failure', 'TEST', config, null, respond({}, state.fail))
      if (url === '/api/v1/admin/users') return respond({ items: [state.account], page: params.page, hasNext: params.page === 0 })
      if (url.endsWith('/users/target/status')) {
        const input = JSON.parse(config.data)
        state.writes.push(input)
        state.account = { ...state.account, status: input.active ? 'ACTIVE' : 'SUSPENDED' }
        return respond(state.account)
      }
      if (url.endsWith('/users/target')) return respond(state.account)
      if (url.endsWith('/system-health')) return respond({ checkedAt: '2026-12-19T10:00:00Z',
        checks: [{ component: 'PostgreSQL', state: 'HEALTHY', detail: 'Connectivity succeeded.' }], failures: [] })
      if (url.endsWith('/audit-history')) return respond({ items: [{ id: 'audit', actorId: 'actor', targetId: 'target', reason: 'SECURITY',
        action: 'SUSPEND', outcome: 'CHANGED', occurredAt: '2026-12-19T10:00:00Z' }], page: 0, hasNext: false })
      const section = url.split('/').at(-1)
      return respond({ trackingSince: '2026-11-30T00:00:00Z',
        metrics: state.empty ? [] : section === 'overview' ? [KPI, metric] : section === 'ai-performance'
          ? [{ ...KPI, label: 'P95 latency', unit: 'ms' }] : section === 'notifications'
            ? [{ ...KPI, label: 'In-app read rate', unit: 'percent' }] : [],
        charts: ['overview', 'acquisition', 'engagement'].includes(section) && !state.empty
          ? [{ ...trend, title: section === 'engagement' ? 'Daily active users' : trend.title }] : [],
        tables: section === 'retention' ? [retention] : [], funnels: ['funnels', 'reports'].includes(section) ? [funnel] : [], notes: [] })
    },
  })
  const session = createAuthSession({
    refresh: state.anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic', user }),
    login: vi.fn().mockResolvedValue({ accessToken: 'synthetic', user }),
  }, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={session}><App /></AuthProvider></MemoryRouter>)
  return { state, interaction: userEvent.setup() }
}

describe('administrator workspace', () => {
  it('blocks regular users before querying admin data', async () => {
    const { state } = open('/admin/users', { standard: true })
    expect(await screen.findByRole('heading', { name: 'Administrator access required' })).toBeVisible()
    expect(state.requests).toHaveLength(0)
  })

  it('resumes the administrator overview after sign in', async () => {
    const { interaction } = open('/admin', { anonymous: true })
    await screen.findByRole('heading', { name: 'Welcome back' })
    await interaction.type(screen.getByLabelText('Email address'), 'synthetic@example.test')
    await interaction.type(screen.getByLabelText('Password'), 'Synthetic@123')
    await interaction.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('heading', { name: 'Overview' })).toBeVisible()
  })

  it('explains unavailable data and uses an absolute change from a prior zero', async () => {
    open('/admin')
    expect(await screen.findByText('Prior period 0 (+12)')).toBeVisible()
    expect(screen.getByText('Unavailable')).toBeVisible()
    expect(screen.getByRole('group', { name: 'Daily registrations' })).toBeVisible()
  })

  it('changes presets, applies date ranges, and keeps filters when navigating', async () => {
    const { state, interaction } = open('/admin')
    const select = await screen.findByLabelText('Date range')
    await interaction.selectOptions(select, '7')
    await waitFor(() => expect(state.requests.filter(item => item.url.endsWith('/overview')).length).toBe(2))
    await interaction.selectOptions(select, 'custom')
    fireEvent.change(screen.getByLabelText('Start date'), { target: { value: '2026-11-01' } })
    fireEvent.change(screen.getByLabelText('Ends before'), { target: { value: '2026-12-01' } })
    await interaction.click(screen.getByRole('button', { name: 'Apply dates' }))
    await interaction.click(screen.getByRole('link', { name: 'Acquisition' }))
    await screen.findByRole('heading', { name: 'Acquisition' })
    await waitFor(() => expect(state.requests).toContainEqual({ url: '/api/v1/admin/analytics/acquisition',
      params: { start: '2026-11-01', end: '2026-12-01', cadence: 'ALL', channel: 'ALL' } }))
  })

  it('searches, paginates, and confirms suspension and reactivation with reasons', async () => {
    const { state, interaction } = open('/admin/users')
    await interaction.type(await screen.findByLabelText('Search accounts'), 'member')
    await interaction.click(screen.getByRole('button', { name: 'Search' }))
    await interaction.click(await screen.findByRole('button', { name: 'Next' }))
    await waitFor(() => expect(state.requests).toContainEqual({ url: '/api/v1/admin/users', params: { search: 'member', status: 'ALL', page: 1, size: 20 } }))
    await interaction.click(await screen.findByRole('button', { name: 'View details for Synthetic member' }))
    await interaction.click(await screen.findByRole('button', { name: 'Suspend account' }))
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByRole('button', { name: 'Suspend account' })).toBeDisabled()
    await interaction.selectOptions(within(dialog).getByLabelText('Administrative reason'), 'SECURITY')
    await interaction.click(within(dialog).getByRole('button', { name: 'Suspend account' }))
    await screen.findByText('Synthetic member was suspended.')
    await interaction.click(await screen.findByRole('button', { name: 'Reactivate account' }))
    await interaction.selectOptions(screen.getByLabelText('Administrative reason'), 'ACCOUNT_RESTORED')
    await interaction.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reactivate account' }))
    await screen.findByText('Synthetic member was reactivated.')
    expect(state.writes).toEqual([{ active: false, reason: 'SECURITY' }, { active: true, reason: 'ACCOUNT_RESTORED' }])
  })

  it('shows cohort denominators and unavailable observations', async () => {
    open('/admin/retention')
    expect(await screen.findByText('6 / 12')).toBeVisible()
    expect(screen.getByText('Insufficient data')).toBeVisible()
    expect(screen.getByRole('columnheader', { name: 'Day 30' })).toBeVisible()
  })

  it('switches cadence and shows stage conversion after a keyboard action', async () => {
    const { state, interaction } = open('/admin/funnels')
    await interaction.selectOptions(await screen.findByLabelText('Report cadence'), 'MONTHLY')
    const stage = await screen.findByRole('button', { name: 'Report opened 6' })
    stage.focus()
    await interaction.keyboard('{Enter}')
    expect(screen.getByText(/50% converted/)).toBeVisible()
    expect(state.requests.at(-1).params.cadence).toBe('MONTHLY')
  })

  it('shows notification and AI metrics plus health and audit records', async () => {
    const { interaction } = open('/admin/notifications')
    expect(await screen.findByText('In-app read rate')).toBeVisible()
    await interaction.click(screen.getByRole('link', { name: 'AI performance' }))
    expect(await screen.findByText('P95 latency')).toBeVisible()
    await interaction.click(screen.getByRole('link', { name: 'System health' }))
    expect(await screen.findByText('PostgreSQL')).toBeVisible()
    await interaction.click(screen.getByRole('link', { name: 'Audit history' }))
    expect(await screen.findByText('Suspension')).toBeVisible()
  })

  it('provides loading, failure, retry, and recovery states', async () => {
    let finish
    const { state, interaction } = open('/admin', { fail: 503, wait: new Promise(resolve => { finish = resolve }) })
    expect(await screen.findByText('Loading analytics…')).toBeVisible()
    finish()
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load analytics')
    state.fail = false
    await interaction.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('New registrations')).toBeVisible()
  })
})
