import axios from 'axios'

export const apiOptions = {
  baseURL: import.meta.env.VITE_API_BASE_URL || (import.meta.env.DEV ? 'http://localhost:8080' : ''),
  timeout: 5000,
}

export const api = axios.create(apiOptions)
