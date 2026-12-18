import axios from 'axios'
import { apiOptions } from '../../services/api.js'

export const csrfHeaders = { 'X-MindReflect-CSRF': '1' }

const sessionApi = axios.create({
  ...apiOptions,
  withCredentials: true,
  headers: csrfHeaders,
  timeout: 10000,
})

export const authRequests = {
  async login(credentials) {
    const { data } = await sessionApi.post('/api/v1/auth/login', credentials)
    return data
  },
  async refresh() {
    const { data } = await sessionApi.post('/api/v1/auth/refresh', {})
    return data
  },
  async logout() {
    await sessionApi.post('/api/v1/auth/logout', {})
  },
}
