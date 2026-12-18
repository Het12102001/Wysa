import { api } from '../../services/api.js'

export async function registerUser({ name, email, password }) {
  const response = await api.post('/api/v1/auth/register', { name, email, password }, { timeout: 10000 })
  if (response.status !== 201) {
    throw new Error('Unexpected registration response')
  }
  return response.data
}
