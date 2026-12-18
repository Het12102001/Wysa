import axios from 'axios'

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080',
  timeout: 5000,
})

export async function checkBackendHealth(signal) {
  const { data } = await api.get('/actuator/health', { signal })
  return data?.status === 'UP'
}
