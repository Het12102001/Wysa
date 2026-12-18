import axios, { AxiosError } from 'axios'
import { describe, expect, it, vi } from 'vitest'

import { createAuthSession } from './authSession.js'

const user = { id: 'test-user', name: 'Test User' }
const initial = { accessToken: 'initial-access', user }
const refreshed = { accessToken: 'refreshed-access', user }

function unauthorized(config) {
  return new AxiosError('Unauthorized', 'TEST_UNAUTHORIZED', config, null, { config, status: 401 })
}

describe('authentication session', () => {
  it('restores a session in memory without writing browser storage', async () => {
    const requests = { refresh: vi.fn().mockResolvedValue(refreshed) }
    const storage = vi.spyOn(Storage.prototype, 'setItem')
    try {
      const session = createAuthSession(requests)
      session.initialize()
      session.initialize()
      await session.refresh()
      expect(requests.refresh).toHaveBeenCalledTimes(1)
      expect(session.getSnapshot()).toEqual({ status: 'authenticated', user })
      expect(storage).not.toHaveBeenCalled()
    } finally {
      storage.mockRestore()
    }
  })

  it('shares one refresh across concurrent 401 responses and retries with the new token', async () => {
    const requests = { login: vi.fn().mockResolvedValue(initial), refresh: vi.fn().mockResolvedValue(refreshed) }
    const adapter = vi.fn(async (config) => {
      if (config.headers.get('Authorization') === 'Bearer initial-access') throw unauthorized(config)
      expect(config.headers.get('Authorization')).toBe('Bearer refreshed-access')
      return { config, data: user, status: 200, headers: {} }
    })
    const session = createAuthSession(requests, axios.create({ adapter }))
    await session.login({})
    const results = await Promise.all([session.client.get('/api/v1/users/me'), session.client.get('/api/v1/users/me')])
    expect(results.map(({ data }) => data)).toEqual([user, user])
    expect(requests.refresh).toHaveBeenCalledTimes(1)
    expect(adapter).toHaveBeenCalledTimes(4)
  })

  it('clears state on definitive refresh rejection and sends no further refresh for anonymous requests', async () => {
    const requests = { login: vi.fn().mockResolvedValue(initial), refresh: vi.fn().mockRejectedValue({ response: { status: 401 } }) }
    const session = createAuthSession(requests, axios.create({ adapter: async (config) => { throw unauthorized(config) } }))
    await session.login({})
    await expect(session.client.get('/api/v1/users/me')).rejects.toMatchObject({ response: { status: 401 } })
    expect(session.getSnapshot().status).toBe('anonymous')
    await expect(session.client.get('/api/v1/users/me')).rejects.toMatchObject({ response: { status: 401 } })
    expect(requests.refresh).toHaveBeenCalledTimes(1)
  })

  it('retries a protected request at most once', async () => {
    const requests = { login: vi.fn().mockResolvedValue(initial), refresh: vi.fn().mockResolvedValue(refreshed) }
    const adapter = vi.fn(async (config) => { throw unauthorized(config) })
    const session = createAuthSession(requests, axios.create({ adapter }))
    await session.login({})
    await expect(session.client.get('/api/v1/users/me')).rejects.toMatchObject({ response: { status: 401 } })
    expect(requests.refresh).toHaveBeenCalledTimes(1)
    expect(adapter).toHaveBeenCalledTimes(2)
  })

  it('treats a network failure as recoverable and clears state after logout', async () => {
    const requests = {
      refresh: vi.fn().mockRejectedValueOnce(new Error('Network error')).mockResolvedValueOnce(refreshed),
      logout: vi.fn().mockResolvedValue(undefined),
    }
    const session = createAuthSession(requests)
    await expect(session.refresh()).rejects.toThrow('Network error')
    expect(session.getSnapshot().status).toBe('unavailable')
    await expect(session.refresh()).resolves.toBe(true)
    await session.logout()
    expect(session.getSnapshot()).toEqual({ status: 'anonymous', user: null })
    expect(requests.logout).toHaveBeenCalledOnce()
  })
})
