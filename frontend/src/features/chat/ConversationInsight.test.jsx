import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import ConversationInsight from './ConversationInsight.jsx'

const complete = {
  status: 'COMPLETED',
  inputComplete: false,
  insight: {
    summary: 'The user described a quiet walk.',
    emotionalSignals: [{ emotion: 'CALM', intensity: 'LOW' }],
    themes: ['Daily routines'],
    positiveMoments: [],
    challenges: [],
    copingStrategies: ['A short walk'],
    goals: [],
    evidenceQuality: 'LIMITED',
  },
}

async function open(state, request) {
  const api = {
    analysis: vi.fn(typeof state === 'function' ? state : async () => state),
    requestAnalysis: vi.fn(request ?? (async () => ({ status: 'PROCESSING' }))),
  }
  const view = render(<MemoryRouter><ConversationInsight id="reflection" api={api} version={0} /></MemoryRouter>)
  expect(api.analysis).not.toHaveBeenCalled()
  const user = userEvent.setup()
  await user.click(screen.getByText('Reflection insights'))
  await waitFor(() => expect(api.analysis).toHaveBeenCalled())
  return { api, user, view }
}

describe('conversation insights', () => {
  it('shows the analysis action, submits once, and polls until the completed insight appears', async () => {
    let finish
    let submitted = false
    let polls = 0
    const { api } = await open(async () => {
      if (!submitted) return { status: 'READY' }
      return ++polls === 1 ? { status: 'PROCESSING' } : complete
    }, () => new Promise((resolve) => { finish = () => { submitted = true; resolve({ status: 'PROCESSING' }) } }))
    const button = await screen.findByRole('button', { name: 'Analyze conversation' })
    fireEvent.click(button)
    fireEvent.click(button)
    expect(api.requestAnalysis).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('Preparing your insight…')).toBeVisible()
    finish()
    expect(await screen.findByText(complete.insight.summary, {}, { timeout: 4000 })).toBeVisible()
    expect(screen.getByText('This insight covers a limited selection of your messages.')).toBeVisible()
    expect(screen.getByText('A short walk')).toBeVisible()
    expect(screen.getByText('Possible emotions')).toBeVisible()
    expect(api.analysis.mock.calls.length).toBeGreaterThanOrEqual(3)
  })

  it('shows a Settings link when analysis consent is disabled and offers no action', async () => {
    const { api } = await open({ status: 'SKIPPED', reason: 'CONSENT_REQUIRED' })
    expect(await screen.findByRole('link', { name: 'Settings' })).toHaveAttribute('href', '/settings')
    expect(screen.queryByRole('button', { name: 'Analyze conversation' })).toBeNull()
    expect(api.requestAnalysis).not.toHaveBeenCalled()
  })

  it('explains insufficient content with no provider action', async () => {
    const { api } = await open({ status: 'SKIPPED', reason: 'INSUFFICIENT_CONTENT' })
    expect(await screen.findByText('A little more detail in your own messages is needed for an insight.')).toBeVisible()
    expect(screen.queryByRole('button', { name: 'Analyze conversation' })).toBeNull()
    expect(api.requestAnalysis).not.toHaveBeenCalled()
  })

  it('shows provider failure and permits an explicit retry', async () => {
    let retried = false
    const { api, user } = await open(async () => retried ? complete : { status: 'FAILED', reason: 'PROVIDER_TIMEOUT' },
      async () => { retried = true; return { status: 'PROCESSING' } })
    expect(await screen.findByRole('alert')).toHaveTextContent('The analysis took too long.')
    await user.click(screen.getByRole('button', { name: 'Try analysis again' }))
    expect(await screen.findByText(complete.insight.summary)).toBeVisible()
    expect(api.requestAnalysis).toHaveBeenCalledTimes(1)
  })

  it('hides insights when the status check reports access denied', async () => {
    const { api } = await open(async () => { throw { response: { status: 404 } } })
    expect(await screen.findByRole('alert')).toHaveTextContent('Analysis is unavailable for this conversation.')
    expect(screen.queryByRole('button', { name: 'Analyze conversation' })).toBeNull()
    expect(api.requestAnalysis).not.toHaveBeenCalled()
  })

  it('reloads the status when the conversation changes and removes the previous insight', async () => {
    let state = complete
    const { api, view } = await open(async () => state)
    expect(await screen.findByText(complete.insight.summary)).toBeVisible()
    state = { status: 'READY' }
    view.rerender(<MemoryRouter><ConversationInsight id="reflection" api={api} version={1} /></MemoryRouter>)
    expect(await screen.findByRole('button', { name: 'Analyze conversation' })).toBeVisible()
    expect(screen.queryByText(complete.insight.summary)).toBeNull()
  })
})
