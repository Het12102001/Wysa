import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

function browserPolicy(mode) {
  const value = loadEnv(mode, process.cwd()).VITE_API_BASE_URL?.trim()
  const endpoint = value ? new URL(value) : null
  const localSmoke = !process.env.VERCEL && endpoint?.protocol === 'http:'
    && ['localhost', '127.0.0.1', '[::1]'].includes(endpoint.hostname)
  if (endpoint && ((!localSmoke && endpoint.protocol !== 'https:') || endpoint.username || endpoint.password
      || endpoint.search || endpoint.hash || endpoint.pathname !== '/')) {
    throw new Error('VITE_API_BASE_URL must be an HTTPS origin or a loopback HTTP origin for local builds.')
  }
  const policy = [
    "default-src 'none'", "script-src 'self'", "style-src 'self'", "style-src-attr 'unsafe-inline'",
    "img-src 'self'", "font-src 'self'", "base-uri 'none'", "form-action 'self'",
    `connect-src 'self'${endpoint ? ` ${endpoint.origin}` : ''}`,
  ].join('; ')
  return {
    name: 'mindreflect-browser-policy',
    apply: 'build',
    transformIndexHtml(html) {
      return html.replace('<meta charset="UTF-8" />', `<meta charset="UTF-8" />\n    <meta http-equiv="Content-Security-Policy" content="${policy}" />`)
    },
  }
}

export default defineConfig(({ command, mode }) => ({
  plugins: [react(), tailwindcss(), ...(command === 'build' ? [browserPolicy(mode)] : [])],
  server: {
    port: 5173,
    strictPort: true,
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.js'],
  },
}))
