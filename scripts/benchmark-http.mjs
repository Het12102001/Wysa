import { randomUUID } from 'node:crypto'
import { writeFile } from 'node:fs/promises'
import { join } from 'node:path'

const [before, after, output] = process.argv.slice(2)
const origin = 'http://localhost:5176'
for (const address of [before, after]) {
  if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(address)) throw new Error('This benchmark requires isolated loopback backends.')
}
const email = 'synthetic-benchmark-' + randomUUID() + '@example.test'
const password = 'Aa9@' + randomUUID().replaceAll('-', '')
const paths = [
  '/users/me', '/users/me/preferences', '/users/me/consents', '/conversations', '/moods/today',
  '/reports/weekly/availability', '/reports/monthly/availability', '/reports/weekly', '/reports/monthly', '/notifications',
]
async function request(host, path, body, token) {
  const response = await fetch(host + '/api/v1' + path, { method: body ? 'POST' : 'GET', signal: AbortSignal.timeout(15000),
    body: body && JSON.stringify(body), headers: { Origin: origin, 'X-MindReflect-CSRF': '1', 'Content-Type': 'application/json',
      ...(token && { Authorization: 'Bearer ' + token }) } })
  return { status: response.status, data: await response.json() }
}

const registered = await request(after, '/auth/register', { name: 'Synthetic Benchmark', email, password })
if (registered.status !== 201) throw new Error('Could not register the synthetic benchmark account.')
const oldSession = await request(before, '/auth/login', { email, password })
const newSession = await request(after, '/auth/login', { email, password })
if (oldSession.status !== 200 || newSession.status !== 200) throw new Error('Could not sign in to the benchmark environments.')
const consent = await request(after, '/users/me/consents', { consentType: 'PRIVACY_POLICY', policyVersion: '1.0', granted: true }, newSession.data.accessToken)
if (consent.status !== 200) throw new Error('Could not prepare synthetic account consent.')

const results = []
const percentile = (samples, p) => samples[Math.max(0, Math.ceil(samples.length * p) - 1)] ?? null
for (const path of paths) {
  for (const [version, address, token] of [['V6', before, oldSession.data.accessToken], ['V7', after, newSession.data.accessToken]]) {
    for (let warmup = 0; warmup < 3; warmup++) await request(address, path, null, token)
    const elapsed = []
    let errors = 0
    await Promise.all(Array.from({ length: 4 }, async () => {
      for (let call = 0; call < 12; call++) {
        const start = performance.now()
        const response = await request(address, path, null, token).catch(() => ({ status: 0 }))
        if (response.status === 200) elapsed.push(performance.now() - start)
        else errors++
      }
    }))
    elapsed.sort((a, b) => a - b)
    results.push({ version, path, requests: 48, concurrency: 4, errors,
      medianMs: percentile(elapsed, 0.5)?.toFixed(2), p95Ms: percentile(elapsed, 0.95)?.toFixed(2) })
  }
}
await writeFile(join(output, 'http-benchmark.json'), JSON.stringify(results, null, 2))
console.table(results)
if (results.some(result => result.errors > 0)) process.exitCode = 1
