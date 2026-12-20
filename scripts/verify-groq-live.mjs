import { randomBytes, randomUUID } from 'node:crypto'
import { execFileSync, spawn } from 'node:child_process'
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { once } from 'node:events'
import { parseEnv } from 'node:util'
import { setTimeout as delay } from 'node:timers/promises'

if (process.argv[2] !== '--confirm-live') throw new Error('Explicit confirmation is required for the four-request live Groq check.')
const options = process.argv.slice(3)
const resume = options.includes('--resume-after-chat')
const limit = resume ? 3 : 4
const [jar = 'backend/target/backend-0.1.0-SNAPSHOT.jar', java = 'C:/Program Files/Java/jdk-21/bin/java.exe'] = options.filter(option => option !== '--resume-after-chat')
const config = parseEnv(await readFile('.env', 'utf8'))
const provider = 'https://api.groq.com/openai/v1'
const model = config.GROQ_MODEL || 'openai/gpt-oss-120b'
if (!config.GROQ_API_KEY || !/^[A-Za-z0-9._/-]+$/.test(model)
    || (config.GROQ_BASE_URL && config.GROQ_BASE_URL.replace(/\/$/, '') !== provider)) {
  throw new Error('A key, model identifier and the official Groq API origin are required.')
}

const container = 'mindreflect-live-groq-' + randomUUID().slice(0, 12)
const origin = 'http://localhost:5173'
const database = 'mindreflect_live_smoke'
const password = randomBytes(24).toString('hex')
const docker = (args, input) => execFileSync('docker', args, { input, encoding: 'utf8', windowsHide: true,
  env: { ...process.env, POSTGRES_DB: database, POSTGRES_USER: 'live_smoke', POSTGRES_PASSWORD: password } }).trim()
const sql = text => docker(['exec', '-i', container, 'psql', '-AtqX', '-v', 'ON_ERROR_STOP=1', '-U', 'live_smoke', '-d', database], text)
const assert = (condition, message) => { if (!condition) throw new Error(message) }
async function until(operation, label, seconds = 45) {
  const deadline = Date.now() + seconds * 1000
  while (Date.now() < deadline) {
    if (halt) throw new Error(halt)
    const result = await operation()
    if (result) return result
    await delay(350)
  }
  throw new Error('Timed out waiting for ' + label)
}

let stage
let halt
let requests = 0
const dispatched = new Set()
const relay = createServer(async (request, response) => {
  if (request.url !== '/openai/v1/chat/completions' || request.method !== 'POST' || !stage || halt
      || dispatched.has(stage) || requests >= limit) {
    response.writeHead(503).end()
    return
  }
  try {
    const parts = []
    for await (const chunk of request) parts.push(chunk)
    const body = Buffer.concat(parts)
    const payload = JSON.parse(body)
    if (payload.model !== model || Boolean(payload.response_format) !== (stage !== 'chat')) {
      halt = 'Unexpected local provider request shape.'
      response.writeHead(503).end()
      return
    }
    dispatched.add(stage)
    requests++
    const start = performance.now()
    const reply = await fetch(provider + '/chat/completions', { method: 'POST', body, redirect: 'error', signal: AbortSignal.timeout(40000),
      headers: { Authorization: 'Bearer ' + config.GROQ_API_KEY, 'Content-Type': 'application/json' } })
    const result = Buffer.from(await reply.arrayBuffer())
    const latencyMs = Math.round(performance.now() - start)
    if (!reply.ok) {
      console.log(JSON.stringify({ stage, model, providerStatus: reply.status, latencyMs }))
      halt = `Groq ${stage} returned HTTP ${reply.status}. Live checks stopped.`
      response.writeHead(reply.status).end()
      return
    }
    const data = JSON.parse(result)
    assert(data.model === model, 'Groq returned a different model.')
    console.log(JSON.stringify({ stage, model, providerStatus: reply.status, latencyMs,
      promptTokens: data.usage?.prompt_tokens, completionTokens: data.usage?.completion_tokens, totalTokens: data.usage?.total_tokens }))
    response.writeHead(reply.status, { 'Content-Type': 'application/json' }).end(result)
  } catch {
    halt = 'Groq transport or response validation failed. Live checks stopped.'
    response.writeHead(503).end()
  }
})

let backend
let databaseStarted = false
let token
let apiOrigin
async function api(method, path, body, expected, extra = {}) {
  const response = await fetch(apiOrigin + '/api/v1' + path, { method, signal: AbortSignal.timeout(50000),
    headers: { Origin: origin, 'X-MindReflect-CSRF': '1', 'Content-Type': 'application/json',
      ...(token ? { Authorization: 'Bearer ' + token } : {}), ...extra }, body: body == null ? undefined : JSON.stringify(body) })
  if (halt) throw new Error(halt)
  assert(expected.includes(response.status), `${method} ${path.split('?')[0]} returned HTTP ${response.status}.`)
  return response.status === 204 ? null : response.json()
}

try {
  relay.listen(0, '127.0.0.1')
  await once(relay, 'listening')
  docker(['run', '-d', '--rm', '--name', container, '-p', '127.0.0.1::5432', '--env', 'POSTGRES_DB', '--env', 'POSTGRES_USER',
    '--env', 'POSTGRES_PASSWORD', '--health-cmd', 'pg_isready -h 127.0.0.1 -U live_smoke -d mindreflect_live_smoke',
    '--health-interval', '1s', '--health-retries', '30', 'postgres:17'])
  databaseStarted = true
  await until(() => docker(['inspect', '--format', '{{.State.Health.Status}}', container]) === 'healthy', 'disposable PostgreSQL')
  const port = /^127\.0\.0\.1:(\d+)$/.exec(docker(['port', container, '5432/tcp']))?.[1]
  assert(port, 'PostgreSQL must be bound to loopback.')
  const env = { ...process.env, SPRING_PROFILES_ACTIVE: 'dev', DB_HOST: '127.0.0.1', DB_PORT: port, DB_NAME: database,
    DB_USER: 'live_smoke', DB_PASSWORD: password, JWT_SECRET: randomBytes(32).toString('base64'), AUTH_COOKIE_SECURE: 'false',
    AUTH_COOKIE_SAME_SITE: 'Lax', CORS_ALLOWED_ORIGINS: origin, NOTIFICATION_EMAIL_MODE: 'disabled', NOTIFICATION_SCHEDULER_ENABLED: 'false',
    GROQ_API_KEY: 'synthetic-relay-credential', GROQ_BASE_URL: `http://127.0.0.1:${relay.address().port}/openai/v1`, GROQ_MODEL: model,
    GROQ_READ_TIMEOUT_SECONDS: '45' }
  backend = spawn(java, ['-jar', jar, '--server.port=0', '--server.address=127.0.0.1'], { env, windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] })
  backend.stdout.on('data', chunk => {
    const port = chunk.toString().match(/Tomcat started on port (\d+)/)?.[1]
    if (port) apiOrigin = 'http://127.0.0.1:' + port
  })
  await until(async () => {
    assert(backend.exitCode == null, 'The local backend exited before startup.')
    return apiOrigin && (await fetch(apiOrigin + '/actuator/health').catch(() => null))?.ok
  }, 'local backend', 90)

  const credentials = { email: 'synthetic-groq-' + randomUUID() + '@example.test', password: 'Aa9@' + randomBytes(12).toString('hex') }
  await api('POST', '/auth/register', { ...credentials, name: 'Synthetic Groq Member' }, [201])
  const login = await api('POST', '/auth/login', credentials, [200])
  token = login.accessToken
  const owner = login.user.id
  assert(/^[a-f0-9-]{36}$/.test(owner), 'Invalid synthetic owner ID.')
  for (const type of ['PRIVACY_POLICY', 'AI_PROCESSING', 'CONVERSATION_ANALYSIS', 'REPORT_GENERATION']) {
    await api('POST', '/users/me/consents', { consentType: type, policyVersion: '1.0', granted: true }, [200])
  }
  const conversation = await api('POST', '/conversations', { title: 'Synthetic reflection' }, [201])
  assert(/^[a-f0-9-]{36}$/.test(conversation.id), 'Invalid synthetic conversation ID.')
  const story = 'I finished a colorful puzzle, organized my notebooks, watered several plants, walked around the park, and enjoyed a quiet evening reading an interesting novel.'
  if (resume) {
    sql(`INSERT INTO messages(conversation_id, sender, content) VALUES ('${conversation.id}', 'USER', '${story}');`)
  } else {
    stage = 'chat'
    await api('POST', `/conversations/${conversation.id}/messages`, { content: story }, [201], { 'Idempotency-Key': randomUUID() })
    const messages = await api('GET', `/conversations/${conversation.id}/messages`, null, [200])
    assert(messages.items?.length === 2, 'The synthetic chat turn did not persist both messages.')
    console.log('Application chat persisted a complete turn.')
  }

  const analysisPath = `/conversations/${conversation.id}/analysis`
  stage = 'analysis'
  const ready = await api('GET', analysisPath, null, [200])
  assert(ready.status === 'READY', 'Synthetic input did not meet analysis eligibility.')
  await api('POST', analysisPath, null, [202])
  const analysis = await until(async () => {
    const data = await api('GET', analysisPath, null, [200])
    return data.status !== 'PROCESSING' && data
  }, 'conversation analysis')
  assert(analysis.status === 'COMPLETED' && analysis.insight?.schemaVersion === 1, 'Application rejected the live analysis or its evidence.')
  console.log('Application accepted structured conversation analysis.')

  for (const [scope, periodKey, cadence, dateSql] of [
    ['weekly', 'weekStart', 'WEEKLY', "date_trunc('week', current_date)::date - 7"],
    ['monthly', 'month', 'MONTHLY', "(date_trunc('month', current_date) - interval '1 month')::date"],
  ]) {
    const day = sql(`SELECT ${dateSql};`)
    assert(/^\d{4}-\d{2}-\d{2}$/.test(day), 'Invalid synthetic report date.')
    sql(`WITH conversation AS (INSERT INTO conversations(user_id) VALUES ('${owner}') RETURNING id),
      message AS (INSERT INTO messages(conversation_id, sender, content, created_at)
        SELECT id, 'USER', 'I finished a puzzle and enjoyed taking a short walk.', '${day}'::date + time '12:00' FROM conversation
        RETURNING id, conversation_id, created_at)
      INSERT INTO chat_insights(conversation_id, source_message_id, themes, positive_moments, summary, model_version, prompt_version,
          analysis_state, schema_version, source_at, input_complete, evidence_quality)
      SELECT conversation_id,id,'["Finishing a puzzle"]','["Taking a short walk"]','Synthetic only',
          'synthetic','wellness-analysis-v1','COMPLETED',1,created_at,true,'LIMITED' FROM message;
      INSERT INTO mood_entries(user_id,entry_date,mood_score,mood_label) VALUES
        ('${owner}','${day}',4,'GOOD') ON CONFLICT (user_id,entry_date) DO NOTHING;`)
    stage = scope
    const path = '/reports/' + scope
    const accepted = await api('POST', path + '/generate', { [periodKey]: scope === 'weekly' ? day : day.slice(0, 7) }, [200, 202])
    assert(accepted.id, `${cadence} report job was not accepted.`)
    const completed = await until(async () => {
      const result = await api('GET', path + '/' + accepted.id, null, [200])
      return result.status !== 'PROCESSING' && result
    }, scope + ' report')
    assert(completed.reflection?.overview && dispatched.has(scope), `Application did not accept the live ${scope} reflection.`)
    console.log(`Application accepted the structured ${scope} reflection.`)
  }
  console.log(`Verified ${requests} Groq requests against the local application.`)
} catch (failure) {
  console.error(`${failure.message} Live requests attempted: ${requests}.`)
  process.exitCode = 1
} finally {
  if (backend && backend.exitCode == null) backend.kill()
  relay.closeAllConnections()
  relay.close()
  if (databaseStarted) docker(['stop', '--time', '5', container])
}
