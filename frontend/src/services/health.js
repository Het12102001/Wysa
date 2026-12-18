import { api } from './api.js'

export async function checkBackendHealth(signal) {
  const { data } = await api.get('/actuator/health', { signal })
  return data?.status === 'UP'
}
