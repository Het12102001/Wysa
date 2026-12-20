import axios, { AxiosError } from 'axios'
import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'

import App from '../../App.jsx'
import { AuthProvider } from '../auth/AuthProvider.jsx'
import { createAuthSession } from '../auth/authSession.js'

const profile = { id: 'test-user', name: 'Test User', email: 'user@example.test', role: 'USER' }

function open(path, { allowed = true, anonymous = false, initial = [], send } = {}) {
  const server = {
    conversations: [
      { id: 'first', title: 'First reflection', status: 'ACTIVE' },
      { id: 'second', title: 'Second reflection', status: 'ACTIVE' },
    ],
    requests: [],
  }

  function result(config, data, status = 200) {
    return { config, data, status, headers: {} }
  }

  function reject(config, status, code) {
    return new AxiosError('Synthetic request failure', 'TEST', config, null, result(config, { code }, status))
  }

  const client = axios.create({
    adapter: async (config) => {
      const parts = config.url.split('/')
      const method = config.method
      if (config.url.endsWith('/consents')) {
        return result(config, { consents: { PRIVACY_POLICY: { currentVersionAccepted: true }, AI_PROCESSING: { granted: allowed } } })
      }
      if (config.url.endsWith('/conversations')) {
        if (method === 'post') {
          const created = { id: 'new', title: 'New conversation', status: 'ACTIVE' }
          server.conversations.push(created)
          return result(config, created, 201)
        }
        return result(config, { items: server.conversations.filter((item) => item.status === config.params.status), hasNext: false })
      }
      const id = config.url.endsWith('/messages') ? parts.at(-2) : parts.at(-1)
      const conversation = server.conversations.find((item) => item.id === id)
      if (!conversation) throw reject(config, 404, 'CONVERSATION_NOT_FOUND')
      if (parts.at(-1) === 'messages') {
        if (method === 'get') {
          return result(config, config.params.cursor
            ? { items: [{ id: 'old', sender: 'USER', content: 'Older reflection' }], nextCursor: null }
            : { items: initial, nextCursor: initial.length ? 'older-page' : null })
        }
        const payload = JSON.parse(config.data)
        server.requests.push({ payload, key: config.headers.get('Idempotency-Key') })
        if (send) {
          const outcome = await send()
          if (outcome) throw reject(config, outcome.status, outcome.code)
        }
        return result(config, {
          conversationId: id,
          userMessage: { id: 'fresh-user', sender: 'USER', content: payload.content },
          assistantMessage: { id: 'fresh-ai', sender: 'ASSISTANT', content: 'Take a moment to reflect.' },
        }, 201)
      }
      if (method === 'patch') Object.assign(conversation, JSON.parse(config.data))
      if (method === 'delete') server.conversations = server.conversations.filter((item) => item.id !== id)
      return result(config, conversation)
    },
  })
  const auth = createAuthSession({
    refresh: anonymous ? vi.fn().mockRejectedValue({ response: { status: 401 } })
      : vi.fn().mockResolvedValue({ accessToken: 'synthetic-access', user: profile }),
  }, client)
  render(<MemoryRouter initialEntries={[path]}><AuthProvider session={auth}><App /></AuthProvider></MemoryRouter>)
  return { server, user: userEvent.setup() }
}

describe('chat workspace', () => {
  it('opens a new conversation with a selected prompt ready to edit', async () => {
    const { user, server } = open('/chat')
    await user.click(await screen.findByRole('button', { name: 'Something good happened today.' }))
    const message = await screen.findByRole('textbox', { name: 'Message' })
    expect(message).toHaveValue('Something good happened today.')
    expect(server.requests).toHaveLength(0)
  })

  it('creates and selects conversations and uses a starter as an unsent draft', async () => {
    const { user, server } = open('/chat')
    expect(await screen.findByRole('heading', { name: 'Make space to reflect' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Start a conversation' }))
    expect(await screen.findByRole('heading', { name: 'What’s on your mind today?' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'I want to reflect on my day.' }))
    expect(screen.getByRole('textbox', { name: 'Message' })).toHaveValue('I want to reflect on my day.')
    expect(server.requests).toHaveLength(0)
    await user.click(screen.getByRole('link', { name: 'Second reflection' }))
    expect(await screen.findByRole('heading', { name: 'Second reflection' })).toBeVisible()
    await user.click(screen.getByRole('link', { name: 'New conversation' }))
    expect(await screen.findByRole('textbox', { name: 'Message' })).toHaveValue('I want to reflect on my day.')
  })

  it('shows loading, prevents duplicate sends, and displays both persisted messages', async () => {
    let finish
    const send = vi.fn().mockReturnValue(new Promise((resolve) => { finish = resolve }))
    const { user, server } = open('/chat/first', { send })
    const input = await screen.findByRole('textbox', { name: 'Message' })
    await user.type(input, 'My reflection')
    await user.keyboard('{Shift>}{Enter}{/Shift}continued')
    expect(input).toHaveValue('My reflection\ncontinued')
    await user.keyboard('{Enter}')
    expect(await screen.findByText('MindReflect AI is preparing a reply…')).toBeVisible()
    fireEvent.submit(input.closest('form'))
    expect(send).toHaveBeenCalledOnce()
    finish()
    expect(await screen.findByText('Take a moment to reflect.')).toBeVisible()
    expect(input).toHaveValue('')
    expect(server.requests[0].payload).toEqual({ content: 'My reflection\ncontinued' })
  })

  it('keeps a failed message and reuses its key for retry', async () => {
    const send = vi.fn().mockResolvedValueOnce({ status: 503, code: 'AI_SERVICE_UNAVAILABLE' }).mockResolvedValueOnce(undefined)
    const { user, server } = open('/chat/first', { send })
    const input = await screen.findByRole('textbox', { name: 'Message' })
    await user.type(input, 'Retry me')
    await user.click(screen.getByRole('button', { name: 'Send' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('temporarily unavailable')
    expect(input).toHaveValue('Retry me')
    await user.click(screen.getByRole('button', { name: 'Retry message' }))
    await screen.findByText('Take a moment to reflect.')
    expect(server.requests).toHaveLength(2)
    expect(server.requests[1].key).toBe(server.requests[0].key)
  })

  it('renders existing content as text and prepends older pages', async () => {
    const dangerous = '<img src=x onerror="alert(1)">'
    const { user } = open('/chat/first', { initial: [{ id: 'safe', sender: 'ASSISTANT', content: dangerous }] })
    expect(await screen.findByText(dangerous)).toBeVisible()
    expect(screen.queryByRole('img')).toBeNull()
    await user.click(screen.getByRole('button', { name: 'Load older messages' }))
    const list = screen.getByRole('list', { name: 'Messages' })
    expect(await within(list).findByText('Older reflection')).toBeVisible()
    expect(within(list).getAllByRole('listitem')[0]).toHaveTextContent('Older reflection')
  })

  it('renames, archives, restores, and confirms deletion', async () => {
    const { user, server } = open('/chat/first')
    await user.click(await screen.findByRole('button', { name: 'Rename' }))
    const dialog = screen.getByRole('dialog', { name: 'Rename conversation' })
    const input = within(dialog).getByLabelText('Conversation title')
    await user.clear(input)
    await user.type(input, 'Renamed reflection')
    await user.click(within(dialog).getByRole('button', { name: 'Save title' }))
    await screen.findByRole('heading', { name: 'Renamed reflection' })
    await user.click(screen.getByRole('button', { name: 'Archive', exact: true }))
    await screen.findByText('This conversation is archived. Restore it to send a message.')
    await user.click(screen.getByRole('button', { name: 'Restore' }))
    await screen.findByRole('button', { name: 'Archive', exact: true })
    await user.click(screen.getByRole('button', { name: 'Delete', exact: true }))
    expect(screen.getByRole('dialog', { name: 'Delete this conversation?' })).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Delete conversation' }))
    await screen.findByRole('heading', { name: 'Make space to reflect' })
    expect(server.conversations.some((item) => item.id === 'first')).toBe(false)
  })

  it('allows reading while consent is missing and handles a stale consent rejection', async () => {
    open('/chat/first', { allowed: false, initial: [{ id: 'message', sender: 'USER', content: 'Saved reflection' }] })
    expect(await screen.findByText('Saved reflection')).toBeVisible()
    expect(await screen.findByRole('link', { name: 'Manage consent in Settings' })).toHaveAttribute('href', '/settings')
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled()
  })

  it('disables sending if the server detects withdrawn consent', async () => {
    const { user } = open('/chat/first', { send: vi.fn().mockResolvedValue({ status: 403, code: 'CONSENT_REQUIRED' }) })
    await user.type(await screen.findByRole('textbox', { name: 'Message' }), 'Consent changed')
    await user.click(screen.getByRole('button', { name: 'Send' }))
    expect(await screen.findByText('AI processing consent is required to send messages. Your draft is still here.')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Retry message' })).toBeDisabled()
  })

  it('redirects anonymous visitors to sign-in', async () => {
    open('/chat/first', { anonymous: true })
    expect(await screen.findByRole('heading', { name: 'Welcome back' })).toBeVisible()
  })
})
