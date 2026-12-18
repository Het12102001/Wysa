import { api } from '../../services/api.js'
import { csrfHeaders } from '../auth/authApi.js'

export async function registerUser({ name, email, password }) {
  const response = await api.post('/api/v1/auth/register', { name, email, password }, { timeout: 10000, headers: csrfHeaders })
  if (response.status !== 201) {
    throw new Error('Unexpected registration response')
  }
  return response.data
}
