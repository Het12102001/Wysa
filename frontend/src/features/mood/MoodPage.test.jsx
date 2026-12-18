import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'
import { moodAt, moods, offsetDate } from './moodDisplay.js'
import './MoodPage.jsx'

const today = '2026-12-18'
const route = '/api/v1/moods'
const profile = { id: 'test-mood-user', name: 'Test User', email: 'user@example.test', role: 'USER' }
const entry = (id, entryDate, moodScore, note = null) => ({ id, entryDate, moodScore, moodLabel: moodAt(moodScore).key, note })

beforeEach(() => vi.stubGlobal('ResizeObserver', class {
  observe() {}
  unobserve() {}
  disconnect() {}
}))
afterEach(() => vi.unstubAllGlobals())

function open(path = '/mood', options = {}) {
  const server = { entries: options.entries ?? [], writes: [], summaries: [], history: [], deletes: [], failToday: options.failToday ?? false }
  function response(config, data, status = 200) {
    return { config, data, status, headers: {} }
  }
  function reject(config, status, code) {
    throw new AxiosError('Synthetic error', 'TEST', config, null, response(config, { code }, status))
  }
  function snapshot() {
    return { entryDate: today, timezone: 'Asia/Kolkata', entry: server.entries.find((item) => item.entryDate === today) ?? null }
  }

  const client = axios.create({
    adapter: async (config) => {
      const { method, url, params } = config
      if (url.endsWith('/consents')) return response(config, { consents: { PRIVACY_POLICY: { currentVersionAccepted: true } } })
      if (url === '/api/v1/users/me') return response(config, profile)
      if (url === route + '/today') {
        if (method === 'get') {
          if (server.failToday) reject(config, 503, 'UNAVAILABLE')
          return response(config, snapshot())
        }
        const body = JSON.parse(config.data)
        server.writes.push(body)
        const decision = await options.save?.()
        if (decision) reject(config, 503, 'UNAVAILABLE')
        const old = snapshot().entry
        server.entries = [...server.entries.filter((item) => item.entryDate !== today), entry(old?.id ?? 'new', today, body.moodScore, body.note)]
        return response(config, snapshot(), old ? 200 : 201)
      }
      if (url === route + '/summary') {
        server.summaries.push(params)
        const period = server.entries.filter((item) => item.entryDate >= params.from && item.entryDate <= params.to)
        const distribution = Object.fromEntries(moods.map(({ key }) => [key, period.filter((item) => item.moodLabel === key).length]))
        const dailyTrend = []
        for (let date = params.from; date <= params.to; date = offsetDate(date, 1)) {
          dailyTrend.push({ date, moodScore: period.find((item) => item.entryDate === date)?.moodScore ?? null })
        }
        return response(config, { recordedDays: period.length, distribution, dailyTrend,
          averageMood: period.length ? period.reduce((sum, item) => sum + item.moodScore, 0) / period.length : null })
      }
      if (url === route) {
        server.history.push(params)
        const items = server.entries.filter((item) => item.entryDate >= params.from && item.entryDate <= params.to)
          .sort((first, second) => second.entryDate.localeCompare(first.entryDate))
        const page = params.page ?? 0
        const start = page * params.size
        return response(config, { page, items: items.slice(start, start + params.size), hasNext: start + params.size < items.length })
      }
      if (method === 'delete' && url.startsWith(route + '/')) {
        const id = url.split('/').at(-1)
        server.deletes.push(id)
        server.entries = server.entries.filter((item) => item.id !== id)
        return response(config, null, 204)
      }
      return reject(config, 404, 'NOT_FOUND')
    },
  })
  const auth = createAuthSession({
    refresh: options.anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic-access', user: profile }),
  }, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={auth}><App /></AuthProvider></MemoryRouter>)
  return { server, user: userEvent.setup() }
}

describe('mood workspace', () => {
  it('offers five unselected moods and saves then updates today with an optional note', async () => {
    const { server, user } = open()
    expect(await screen.findByRole('heading', { name: 'Mood tracker' })).toBeVisible()
    await screen.findByRole('radio', { name: 'Good', exact: true })
    const radios = screen.getAllByRole('radio')
    expect(radios).toHaveLength(5)
    radios.forEach((radio) => expect(radio).not.toBeChecked())
    expect(screen.getByRole('button', { name: 'Save check-in' })).toBeDisabled()
    expect(await screen.findByText('No check-ins for this period.')).toBeVisible()
    await user.click(screen.getByRole('radio', { name: 'Good', exact: true }))
    await user.click(screen.getByRole('button', { name: 'Save check-in' }))
    await screen.findByText('Your check-in was saved.')
    expect(server.writes[0]).toEqual({ moodScore: 4, note: null })
    const firstId = server.entries[0].id
    await user.click(screen.getByRole('radio', { name: 'Neutral' }))
    await user.type(screen.getByRole('textbox', { name: /Reflection/ }), 'Took a quiet break.')
    await user.click(screen.getByRole('button', { name: 'Update check-in' }))
    await screen.findByText('Saved today · Neutral')
    expect(server.writes[1]).toEqual({ moodScore: 3, note: 'Took a quiet break.' })
    expect(server.entries.map((item) => item.id)).toEqual([firstId])
  })

  it('restores an entry and preserves a draft if the update fails while suppressing duplicate submits', async () => {
    let finish
    const save = vi.fn().mockReturnValue(new Promise((resolve) => { finish = resolve }))
    const { user, server } = open('/mood', { entries: [entry('existing', today, 2, 'Existing note')], save })
    const note = await screen.findByRole('textbox', { name: /Reflection/ })
    expect(note).toHaveValue('Existing note')
    expect(screen.getByRole('radio', { name: 'Low', exact: true })).toBeChecked()
    await user.clear(note)
    await user.type(note, 'New draft')
    await user.click(screen.getByRole('radio', { name: 'Very good' }))
    const button = screen.getByRole('button', { name: 'Update check-in' })
    fireEvent.submit(button.closest('form'))
    fireEvent.submit(button.closest('form'))
    await waitFor(() => expect(save).toHaveBeenCalledTimes(1))
    expect(screen.getByRole('button', { name: 'Saving…' })).toBeDisabled()
    finish(true)
    expect(await screen.findByRole('alert')).toHaveTextContent('Your selections are still here.')
    expect(note).toHaveValue('New draft')
    expect(screen.getByRole('radio', { name: 'Very good' })).toBeChecked()
    expect(server.writes).toHaveLength(1)
  })

  it('recovers from a loading error for today', async () => {
    const { user, server } = open('/mood', { failToday: true })
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not load today’s check-in.')
    server.failToday = false
    await user.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('radio', { name: 'Very low' })).not.toBeChecked()
  })

  it('switches between seven and thirty days and represents dates without check-ins', async () => {
    const { user, server } = open('/mood', { entries: [entry('first', '2026-12-14', 2), entry('today', today, 4)] })
    expect(await screen.findByText('Recorded check-ins')).toBeVisible()
    expect(screen.getByText('3.0')).toBeVisible()
    await user.click(screen.getByText('Daily values'))
    expect(within(screen.getByRole('region', { name: 'Mood over time' })).getAllByText('No check-in')).toHaveLength(5)
    await user.click(screen.getByRole('button', { name: '30 days' }))
    await waitFor(() => expect(server.summaries.at(-1)).toEqual({ from: '2026-11-19', to: today }))
    expect(await screen.findByText('Recorded check-ins')).toBeVisible()
    expect(screen.getByRole('button', { name: '30 days' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('navigates the calendar, reads a historical note as text, and deletes with confirmation', async () => {
    const old = entry('old', '2026-11-02', 5, '<img src=x onerror=alert(1)>')
    const { user, server } = open('/mood', { entries: [old, entry('recent', today, 2, 'Recorded today')] })
    const calendar = await screen.findByRole('region', { name: 'Mood calendar' })
    expect(await screen.findByText('December 2026')).toBeVisible()
    await user.click(within(calendar).getByRole('button', { name: 'Next month' }))
    expect(await screen.findByText('January 2027')).toBeVisible()
    await user.click(within(calendar).getByRole('button', { name: 'Previous month' }))
    await user.click(within(calendar).getByRole('button', { name: 'Previous month' }))
    await user.click(await within(calendar).findByRole('button', { name: 'Nov 2, 2026 · Very good' }))
    expect(within(calendar).getByText(old.note)).toBeVisible()
    expect(calendar.querySelector('img')).toBeNull()
    expect(within(calendar).queryByRole('button', { name: 'Edit today' })).toBeNull()
    const history = screen.getByRole('region', { name: 'Recent check-ins' })
    expect(within(history).getByText('Recorded today')).toBeVisible()
    await user.click(within(calendar).getByRole('button', { name: 'Delete entry' }))
    let dialog = screen.getByRole('dialog', { name: 'Delete this check-in?' })
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(server.deletes).toEqual([])
    await user.click(within(calendar).getByRole('button', { name: 'Delete entry' }))
    dialog = screen.getByRole('dialog', { name: 'Delete this check-in?' })
    await user.click(within(dialog).getByRole('button', { name: 'Delete check-in' }))
    expect(await screen.findByText('The check-in was deleted.')).toBeVisible()
    expect(server.deletes).toEqual(['old'])
  })

  it('loads older entries into recent history', async () => {
    const { user, server } = open('/mood', { entries: Array.from({ length: 12 }, (_, index) => entry('history-' + index,
      offsetDate(today, -index), 4, 'Check-in ' + index)) })
    const history = await screen.findByRole('region', { name: 'Recent check-ins' })
    await user.click(await within(history).findByRole('button', { name: 'Load older check-ins' }))
    expect(await within(history).findByText('Check-in 11')).toBeVisible()
    expect(server.history.some(({ page }) => page === 1)).toBe(true)
  })

  it('exposes the shared check-in and mood navigation on the dashboard', async () => {
    const { user, server } = open('/dashboard')
    expect(await screen.findByRole('heading', { name: 'Welcome, Test User' })).toBeVisible()
    const card = await screen.findByRole('region', { name: 'How are you feeling today?' })
    await user.click(await within(card).findByRole('radio', { name: 'Very low' }))
    await user.click(within(card).getByRole('button', { name: 'Save check-in' }))
    expect(await within(card).findByText('Saved today · Very low')).toBeVisible()
    expect(server.entries).toHaveLength(1)
    expect(screen.getByRole('link', { name: 'Mood' })).toHaveAttribute('href', '/mood')
    expect(within(card).getByRole('link', { name: 'Mood history' })).toHaveAttribute('href', '/mood#history')
  })

  it('redirects an unauthenticated visitor to sign in', async () => {
    open('/mood', { anonymous: true })
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
    expect(screen.queryByRole('heading', { name: 'Mood tracker' })).toBeNull()
  })
})
