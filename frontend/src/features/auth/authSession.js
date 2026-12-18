import axios from 'axios'
import { apiOptions } from '../../services/api.js'
import { authRequests, csrfHeaders } from './authApi.js'

const channelName = 'mindreflect-auth'

function withCookieLock(operation) {
  return navigator.locks?.request(channelName, operation) ?? operation()
}

export function createAuthSession(requests = authRequests, client = axios.create(apiOptions), lock = withCookieLock) {
  const subscribers = new Set()
  let state = { status: 'checking', user: null }
  let accessToken = null
  let refreshing = null
  let initialized = false
  let generation = 0
  let cookieQueue = Promise.resolve()
  let channel

  function withSessionCookie(operation) {
    const result = cookieQueue.then(() => lock(operation))
    cookieQueue = result.catch(() => {})
    return result
  }

  function publish(status, user = null) {
    state = { status, user }
    for (const notify of subscribers) notify()
  }

  function accept(session) {
    accessToken = session.accessToken
    publish('authenticated', session.user)
  }

  function clear() {
    accessToken = null
    publish('anonymous')
  }

  function refresh() {
    if (refreshing) return refreshing
    const expected = generation
    const operation = withSessionCookie(async () => {
      if (expected !== generation) return false
      try {
        const session = await requests.refresh()
        if (expected !== generation) return false
        accept(session)
        return true
      } catch (error) {
        if (expected !== generation) return false
        if (error.response?.status === 401) {
          clear()
          return false
        }
        publish('unavailable', state.user)
        throw error
      }
    })
    refreshing = operation.finally(() => { refreshing = null })
    return refreshing
  }

  function initialize() {
    if (!initialized) {
      initialized = true
      void refresh().catch(() => {})
    }
  }

  async function login(credentials) {
    const expected = ++generation
    return withSessionCookie(async () => {
      if (expected !== generation) return false
      try {
        const session = await requests.login(credentials)
        if (expected !== generation) return false
        accept(session)
        return true
      } catch (error) {
        if (expected === generation && state.status === 'checking') clear()
        throw error
      }
    })
  }

  async function logout() {
    const expected = ++generation
    return withSessionCookie(async () => {
      if (expected !== generation) return
      await requests.logout()
      if (expected !== generation) return
      clear()
      channel?.postMessage('signed-out')
    })
  }

  async function deleteAccount(credentials) {
    const expected = generation
    function send() {
      return withSessionCookie(() => {
        if (expected !== generation) throw new Error('The session has changed.')
        return client.delete('/api/v1/users/me', {
          data: credentials,
          headers: csrfHeaders,
          withCredentials: true,
          skipAuthRefresh: true,
        })
      })
    }

    try {
      await send()
    } catch (error) {
      if (error.response?.status !== 401 || expected !== generation || !await refresh()) throw error
      await send()
    }
    if (expected === generation) {
      generation += 1
      clear()
      channel?.postMessage('signed-out')
    }
  }

  function connectTabs() {
    if (!globalThis.BroadcastChannel) return () => {}
    const connection = new BroadcastChannel(channelName)
    channel = connection
    connection.onmessage = (event) => {
      if (event.data === 'signed-out') {
        generation += 1
        clear()
      }
    }
    return () => {
      connection.close()
      if (channel === connection) channel = undefined
    }
  }

  client.interceptors.request.use((config) => {
    config.authGeneration ??= generation
    if (config.authGeneration !== generation) throw new Error('The session has changed.')
    if (accessToken) config.headers.set('Authorization', 'Bearer ' + accessToken)
    return config
  })

  client.interceptors.response.use((response) => response, async (error) => {
    const config = error.config
    if (error.response?.status !== 401 || !config || config.signal?.aborted || config.skipAuthRefresh
        || config.authGeneration !== generation || state.status === 'anonymous') {
      throw error
    }
    const sentToken = config.headers.get('Authorization')
    if (config.authRetried) {
      if (sentToken === 'Bearer ' + accessToken) clear()
      throw error
    }
    if (!accessToken || sentToken === 'Bearer ' + accessToken) {
      if (!await refresh()) throw error
    }
    config.authRetried = true
    return client.request(config)
  })

  return {
    subscribe(listener) {
      subscribers.add(listener)
      return () => subscribers.delete(listener)
    },
    getSnapshot: () => state,
    client,
    connectTabs,
    initialize,
    login,
    logout,
    deleteAccount,
    refresh,
  }
}
