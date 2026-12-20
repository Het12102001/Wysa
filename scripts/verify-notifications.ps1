[CmdletBinding()]
param(
    [string]$JavaExecutable = 'C:\Program Files\Java\jdk-21\bin\java.exe',
    [string]$ChromeExecutable = 'C:\Program Files\Google\Chrome\Application\chrome.exe',
    [string]$AxeScript = '',
    [switch]$ProductionBuild
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if ($AxeScript) { $AxeScript = (Resolve-Path -LiteralPath $AxeScript).Path }
Set-Location -LiteralPath $root
$name = 'mindreflect-notification-check-' + [guid]::NewGuid().ToString('N').Substring(0, 12)
$sessionFolder = Join-Path $env:TEMP $name
New-Item -ItemType Directory -Path $sessionFolder | Out-Null
$env:POSTGRES_DB = 'mindreflect_notification_check'
$env:POSTGRES_USER = 'notification_check'
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
$env:DB_NAME = $env:POSTGRES_DB
$env:DB_USER = $env:POSTGRES_USER
$env:DB_PASSWORD = $env:POSTGRES_PASSWORD
$env:DB_HOST = '127.0.0.1'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:NOTIFICATION_SCAN_INTERVAL = 'PT1S'
$env:NOTIFICATION_SCHEDULER_ENABLED = 'true'
$env:NOTIFICATION_EMAIL_MODE = 'mock'
$env:NOTIFICATION_PUBLIC_ORIGIN = 'http://localhost:5175'
$clockFile = Join-Path $sessionFolder 'clock.txt'
$env:NOTIFICATION_BROWSER_CLOCK_FILE = $clockFile
[IO.File]::WriteAllText($clockFile, '2026-05-31T12:00:00Z')
$env:AUTH_COOKIE_SECURE = 'false'
$env:AUTH_COOKIE_SAME_SITE = 'Lax'
$secretBytes = New-Object byte[] 32
$random = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $random.GetBytes($secretBytes); $env:JWT_SECRET = [Convert]::ToBase64String($secretBytes) } finally { $random.Dispose() }
$env:CORS_ALLOWED_ORIGINS = 'http://localhost:5175'
$containerStarted = $false
$backend = $null
$frontend = $null
$backendLog = Join-Path $sessionFolder 'backend.log'
$backendErrors = Join-Path $sessionFolder 'backend-errors.log'
$frontendLog = Join-Path $sessionFolder 'frontend.log'
$frontendErrors = Join-Path $sessionFolder 'frontend-errors.log'
$browserScript = Join-Path $sessionFolder 'check.mjs'
$screens = Join-Path $root ('test-results/' + $name)
New-Item -ItemType Directory -Path $screens | Out-Null
@'

import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { execFileSync, spawn } from 'node:child_process'
import { mkdtemp, readFile, rename, rm, writeFile } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'

async function until(check, label) {
  const end = Date.now() + 16000
  do {
    const result = await check().catch(() => undefined)
    if (result) return result
    await sleep(125)
  } while (Date.now() < end)
  throw new Error('Timed out waiting for ' + label)
}

const frontend = 'http://localhost:5175'
const [chromeExecutable, apiOrigin, dbContainer, screensFolder, clockFile, previewUrl, axePath] = process.argv.slice(2)
const axeSource = axePath ? await readFile(axePath, 'utf8') : null
const accessibility = []
const profile = await mkdtemp(join(tmpdir(), 'mindreflect-session-chrome-'))
const chrome = spawn(chromeExecutable, [
  '--headless=new', '--no-first-run', '--disable-background-networking',
  '--remote-debugging-port=0', '--host-resolver-rules=MAP localhost 127.0.0.1', '--user-data-dir=' + profile, 'about:blank',
], { windowsHide: true, stdio: 'ignore' })
let ws

try {
  const port = await until(async () => (await readFile(join(profile, 'DevToolsActivePort'), 'utf8')).split(/\r?\n/)[0], 'Chrome port')
  const tab = await until(async () =>
    (await (await fetch('http://127.0.0.1:' + port + '/json/list')).json()).find((target) => target.type === 'page'), 'Chrome tab')
  ws = new WebSocket(tab.webSocketDebuggerUrl)
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true })
    ws.addEventListener('error', reject, { once: true })
  })

  const pending = new Map()
  const methodByRequest = new Map()
  const responses = []
  let id = 0
  ws.addEventListener('message', ({ data }) => {
    const event = JSON.parse(data)
    if (event.method === 'Network.requestWillBeSent') {
      methodByRequest.set(event.params.requestId, event.params.request.method)
    }
    if (event.method === 'Network.responseReceived') {
      const { url, status } = event.params.response
      if (url.startsWith(apiOrigin + '/api/')) responses.push([new URL(url).pathname, methodByRequest.get(event.params.requestId), status])
    }
    const request = pending.get(event.id)
    if (!request) return
    pending.delete(event.id)
    clearTimeout(request.timer)
    if (event.error) request.reject(new Error(event.error.message))
    else request.resolve(event.result)
  })

  function call(method, params = {}) {
    const key = ++id
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        pending.delete(key)
        reject(new Error('Chrome command timed out: ' + method))
      }, 14000)
      pending.set(key, { resolve, reject, timer })
      ws.send(JSON.stringify({ id: key, method, params }))
    })
  }

  async function evaluate(expression) {
    const result = await call('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
    if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description ?? result.exceptionDetails.text)
    return result.result.value
  }

  function waitHeading(heading) {
    return until(() => evaluate('document.querySelector("main h1")?.textContent === ' + JSON.stringify(heading)), heading)
  }

  async function fill(fields) {
    for (const [field, value] of Object.entries(fields)) {
      await evaluate('(() => { const input = document.getElementById(' + JSON.stringify(field) + '); input.focus(); input.select(); })()')
      await call('Input.insertText', { text: value })
    }
  }

  async function refreshCookie() {
    const { cookies } = await call('Network.getCookies', { urls: [apiOrigin + '/api/v1/auth/refresh'] })
    return cookies.find((item) => item.name === 'mindreflect_refresh')
  }

  async function clickText(label, parent = 'document') {
    return evaluate('(() => { const node = Array.from(' + parent
      + '.querySelectorAll("button,a")).find((item) => item.textContent.trim() === ' + JSON.stringify(label)
      + '); if (!node) throw new Error("Control unavailable"); node.click(); })()')
  }

  async function check(label) {
    return evaluate('(() => { const label = Array.from(document.querySelectorAll("label")).find((item) => item.textContent.trim() === '
      + JSON.stringify(label) + '); const field = label?.querySelector("input"); if (!field) throw new Error("Checkbox unavailable"); field.click(); })()')
  }

  function sql(query) {
    return execFileSync('docker', ['exec', dbContainer, 'psql', '-U', 'notification_check', '-d',
      'mindreflect_notification_check', '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', query], { encoding: 'utf8', windowsHide: true }).trim()
  }

  const email = 'insight-' + randomUUID() + '@example.test'
  const password = 'Aa9@' + randomUUID().replaceAll('-', '')
  await call('Network.enable')
  await call('Emulation.setDeviceMetricsOverride', { width: 1420, height: 960, deviceScaleFactor: 1, mobile: false })
  await call('Page.navigate', { url: frontend })
  await until(() => evaluate('document.querySelector("[role=status]")?.textContent.includes("Backend connected")'), 'healthy landing')
  await audit('Landing')
  await evaluate('document.querySelector("a[href=\\"/register\\"]").click()')
  await waitHeading('Create your account')
  await audit('Registration')
  await fill({ name: 'Browser Notifications', email, password, confirmPassword: password })
  await evaluate('document.querySelector("button[type=submit]").click()')
  await waitHeading('Registration request received')
  assert.ok(responses.some(([path, method, status]) => path.endsWith('/register') && method === 'POST' && status === 201))
  await clickText('Sign in')
  await waitHeading('Welcome back')
  await audit('Login')
  await fill({ email, password })
  await evaluate('document.querySelector("button[type=submit]").click()')
  await waitHeading('Welcome to MindReflect AI')
  assert.equal(await evaluate('location.pathname'), '/onboarding')
  await clickText('Continue')
  await waitHeading('Privacy and consent')
  await audit('Onboarding privacy')
  assert.equal(await evaluate('Array.from(document.querySelectorAll("input[type=checkbox]")).filter((box) => box.checked).length'), 0)
  await evaluate('document.querySelector("summary").click()')
  assert.equal(await evaluate('document.querySelector("details").open'), true)
  await check('I acknowledge the privacy notice')
  await clickText('Continue')
  await waitHeading('Personalise your experience')
  await clickText('Finish setup')
  await waitHeading('Your setup is complete')
  await clickText('Go to dashboard')
  await waitHeading('Welcome, Browser Notifications')
  function waitText(value) {
    return until(() => evaluate('document.body.textContent.includes(' + JSON.stringify(value) + ')'), value)
  }
  async function clickReady(label) {
    await until(() => evaluate('Array.from(document.querySelectorAll("button,a")).some(node => node.textContent.trim() === ' +
      JSON.stringify(label) + ' && !node.disabled)'), label + ' available')
    await clickText(label)
  }
  function addDays(iso, days) {
    const parsed = new Date(iso + 'T00:00:00Z')
    parsed.setUTCDate(parsed.getUTCDate() + days)
    return parsed.toISOString().slice(0, 10)
  }
  async function capture(name, heightLimit) {
    const { cssContentSize } = await call('Page.getLayoutMetrics')
    const { data } = await call('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: true,
      clip: { x: 0, y: 0, width: cssContentSize.width, height: Math.min(heightLimit, cssContentSize.height), scale: 1 },
    })
    await writeFile(join(screensFolder, name), Buffer.from(data, 'base64'))
  }
  async function audit(page) {
    if (!axeSource) return
    if (!await evaluate('Boolean(window.axe)')) await evaluate(axeSource + '\n;true')
    accessibility.push({ page, ...await evaluate(`axe.run({runOnly:{type:'tag',values:['wcag2a','wcag2aa','wcag21aa','wcag22aa']}})
      .then(result => ({violations:result.violations.map(item => ({id:item.id,impact:item.impact,targets:item.nodes.map(node=>node.target)}))}))`) })
    await writeFile(join(screensFolder, 'accessibility.json'), JSON.stringify(accessibility, null, 2))
  }
  async function fit(label, widths) {
    for (const width of widths) {
      await call('Emulation.setDeviceMetricsOverride',{width,height:900,deviceScaleFactor:1,mobile:width<500})
      await until(() => evaluate(`innerWidth===${width} && document.documentElement.scrollWidth===document.documentElement.clientWidth`),
        label + ' fits at ' + width + 'px')
    }
  }

  const owner = sql("SELECT id::text FROM users WHERE email='" + email + "';")
  assert.match(owner,/^[0-9a-f-]{36}$/)
  const count = () => sql("SELECT count(*) FROM notifications WHERE user_id='"+owner+"' AND period_start IS NOT NULL;")
  const reportId = (type) => sql("SELECT id::text FROM reports WHERE user_id='"+owner+"' AND report_type='"+type+"';")
  const unread = () => sql("SELECT count(*) FROM notifications WHERE user_id='"+owner+"' AND NOT is_read;")
  const emailState = () => sql("SELECT email_state || ':' || email_attempts FROM notifications WHERE user_id='"+owner+"' AND email_state <> 'NONE';")
  const setClock = async (time) => {
    const next = clockFile + '.next'
    await writeFile(next,time,'utf8')
    await rename(next,clockFile)
  }
  const navigate = url => call('Page.navigate',{ url:frontend+url })
  async function waitProtected(heading) {
    const title = await until(() => evaluate('(() => { const title = document.querySelector("main h1")?.textContent; return ["Welcome back",' +
      JSON.stringify(heading) + '].includes(title) ? title : null })()'), heading + ' or sign-in')
    if (title === 'Welcome back') {
      await fill({ email, password })
      await evaluate('document.querySelector("button[type=submit]").click()')
      await waitHeading(heading)
    }
  }
  async function verifyMoodLayout() {
    await until(() => evaluate(`(() => {
      const choices = document.querySelector('.mood-choices')
      const note = document.querySelector('.mood-note')
      if (!choices || !note || getComputedStyle(choices).display !== 'grid') return false
      const cards = [...choices.querySelectorAll('.mood-option-card')].map(card => card.getBoundingClientRect())
      return cards.length === 5 && cards.every((card, index) =>
        card.top === cards[0].top && (!index || card.left >= cards[index - 1].right)) &&
        getComputedStyle(note).display === 'block' && note.getBoundingClientRect().width > cards[0].width
    })()`), 'styled mood choices and reflection field')
  }
  await verifyMoodLayout()
  await until(() => evaluate('!!document.querySelector(".mood-option[data-score=\\"4\\"] input")'), 'initial mood choices')
  await evaluate('document.querySelector(".mood-option[data-score=\\"4\\"] input").click()')
  await clickReady('Save check-in')
  await waitText('Saved today')
  await capture('dashboard.png',1800)
  await audit('Dashboard')
  await fit('Dashboard',[360,390,768,1024,1440,390])
  await capture('dashboard-mobile.png',2800)
  await fit('Dashboard',[1420])
  await evaluate('document.querySelector(".app-nav a[href=\\"/mood\\"]").click()')
  await waitHeading('Mood tracker')
  await verifyMoodLayout()
  await navigate('/mood')
  await waitProtected('Mood tracker')
  await verifyMoodLayout()
  await until(() => evaluate('!!document.querySelector(".mood-chart svg.recharts-surface") && !!document.querySelector(".mood-history-list li")'), 'saved trend and mood history')
  await fit('Mood tracker',[360,390,768,1024,1440,390])
  await capture('mood-tracking-mobile.png',2200)
  await audit('Mood tracking mobile')
  await fit('Mood tracker',[1420])
  await capture('mood-tracking.png',1450)
  await audit('Mood tracking')
  console.log('Chrome: dashboard and mood styles loaded after sidebar navigation and a direct load.')
  assert.equal(sql("SELECT entry_date::text FROM mood_entries WHERE user_id='"+owner+"';"),'2026-05-31')
  assert.equal(count(),'0')
  await navigate('/settings')
  await waitProtected('Settings')
  for (const label of ['AI processing', 'Conversation analysis', 'Report generation']) {
    await clickReady('Grant ' + label)
    await waitText(label + ' \u00b7 Granted')
  }
  await until(() => evaluate('[...document.querySelectorAll("label")].some(n=>n.textContent.trim()==="Email delivery" && n.querySelector("input")?.disabled)'), 'unverified email opt-in disabled')
  await clickReady('Send verification link')
  await waitText('Check your inbox for a verification link.')
  const mail = await fetch(new URL('/verification-link',previewUrl))
  assert.equal(mail.status,200)
  const link = await mail.text()
  assert.ok(link.startsWith(frontend+'/verify-email#token='))
  await call('Network.clearBrowserCookies')
  await call('Page.navigate',{url:link})
  await waitHeading('Verify your email')
  await until(() => evaluate('location.hash === ""'), 'verification fragment removed')
  assert.equal(sql("SELECT email_verified_at IS NULL FROM users WHERE id='"+owner+"';"),'t')
  await clickReady('Verify email address')
  await waitHeading('Email verified')
  await audit('Email verification')
  await capture('email-verification.png',1100)
  assert.equal(sql("SELECT email_verified_at IS NOT NULL FROM users WHERE id='"+owner+"';"),'t')
  assert.equal(sql("SELECT email_reminders FROM user_preferences WHERE user_id='"+owner+"';"),'f')
  await clickReady('Go to account settings')
  await waitProtected('Settings')
  await until(() => evaluate('location.hash === "#email-verification"'), 'return to verification settings after sign-in')
  await until(() => evaluate('[...document.querySelectorAll("label")].some(n=>n.textContent.trim()==="Email delivery" && n.querySelector("input") && !n.querySelector("input").disabled)'), 'verified synthetic email controls')
  await check('Email delivery')
  await clickReady('Save notification preferences')
  await waitText('Notification preferences saved.')
  assert.equal(sql("SELECT email_reminders::text FROM user_preferences WHERE user_id='"+owner+"';"),'true')
  await clickReady('Enable product measurement')
  await until(async()=>sql("SELECT analytics_enabled_at IS NOT NULL FROM user_preferences WHERE user_id='"+owner+"';")==='t','analytics opt-in')

  await navigate('/chat')
  await waitProtected('Make space to reflect')
  await clickReady('New conversation')
  await until(()=>evaluate('Boolean(document.querySelector("#chat-draft"))'),'chat composer')
  await evaluate('document.getElementById("chat-draft").focus()')
  await call('Input.insertText',{text:'I finished a colorful puzzle, organized my notebooks, watered several plants, walked around the park, and enjoyed reading an interesting novel.'})
  await clickReady('Send')
  await waitText('Take a moment to notice what felt enjoyable about finishing the puzzle.')
  await evaluate('document.querySelector(".chat-insight summary").click()')
  await clickReady('Analyze conversation')
  await waitText('You enjoyed finishing a colorful puzzle.')
  await audit('Chat and conversation analysis')
  await capture('chat-and-insights.png',1700)

  await navigate('/settings')
  await waitProtected('Settings')
  await clickReady('Disable product measurement')
  await until(async()=>sql("SELECT count(*) FROM analytics_activity WHERE subject=(SELECT analytics_subject FROM users WHERE id='"+owner+"');")==='0','analytics withdrawal cleanup')
  console.log('Chrome: email verification, chat, conversation analysis, and analytics opt-out used the actual application.')
  function addInsight(day, theme, crossPeriod = false) {
    const conversationId = sql("INSERT INTO conversations(user_id) VALUES ('" + owner + "') RETURNING id;")
    assert.match(conversationId, /^[0-9a-f-]{36}$/)
    if (crossPeriod) sql("INSERT INTO messages(conversation_id,sender,content,created_at) VALUES ('" + conversationId +
        "','USER','An older private synthetic message', TIMESTAMPTZ '" + addDays(day, -7) + " 10:00:00+00');")
    const sourceId = sql("INSERT INTO messages(conversation_id,sender,content,created_at) VALUES ('" + conversationId +
        "','USER','A private synthetic message', TIMESTAMPTZ '" + day + " 10:00:00+00') RETURNING id;")
    sql("INSERT INTO chat_insights(conversation_id,source_message_id,themes,positive_moments,summary,model_version,prompt_version," +
        "analysis_state,schema_version,source_at,input_complete,evidence_quality) VALUES ('" + conversationId + "','" + sourceId +
        "','" + JSON.stringify([theme]) + "'::jsonb,'[\"Taking a quiet break\"]'::jsonb,'Synthetic insight'," +
        "'openai/gpt-oss-120b','wellness-analysis-v1','COMPLETED',1,TIMESTAMPTZ '" + day + " 10:00:00+00',TRUE,'LIMITED');")
  }

  addInsight('2026-05-30','Work pressure')
  addInsight('2026-05-31','Work pressure')
  await setClock('2026-06-01T09:00:00Z')
  await until(async () => count() === '2', 'both scheduled notifications')
  assert.equal(unread(),'2')
  assert.equal(reportId('WEEKLY'),'')
  assert.equal(reportId('MONTHLY'),'')
  await until(async () => emailState() === 'RETRYABLE:1', 'bounded local mock failure')
  await setClock('2026-06-01T09:02:01Z')
  await until(async () => emailState() === 'ACCEPTED:2', 'idempotent consolidated email retry')
  assert.equal(count(),'2')
  console.log('Chrome and PostgreSQL: a real check-in crossed both controlled calendar boundaries; two reminders and one consolidated mock email were created without generating a report.')

  await navigate('/dashboard')
  await waitHeading('Welcome, Browser Notifications')
  const bell = 'document.querySelector(".notification-bell > summary")'
  await until(() => evaluate(bell + '?.getAttribute("aria-label") === "Notifications, 2 unread"'), 'dashboard unread count')
  await capture('dashboard-notification-bell.png',1200)
  await call('Page.bringToFront')
  await call('Emulation.setFocusEmulationEnabled',{enabled:true})
  await evaluate(bell + '.focus()')
  const enter = { key:'Enter',code:'Enter',windowsVirtualKeyCode:13,nativeVirtualKeyCode:13 }
  await call('Input.dispatchKeyEvent',{type:'keyDown',text:'\r',unmodifiedText:'\r',...enter})
  await call('Input.dispatchKeyEvent',{type:'keyUp',...enter})
  await until(() => evaluate('document.querySelector(".notification-preview")?.textContent.includes("View weekly reflection")'), 'keyboard-opened preview')
  await capture('notification-preview.png',1200)
  await clickReady('View all notifications')
  await waitHeading('Notifications')
  await waitText('Your monthly reflection is available')
  await audit('Notification center')
  await capture('notification-center.png',1100)

  await setClock('2026-06-08T09:00:00Z')
  await navigate('/notifications')
  await waitProtected('Notifications')
  await clickReady('View weekly reflection')
  await waitProtected('Weekly reflections')
  await until(() => evaluate('location.search === "?weekStart=2026-05-25"'), 'exact historical weekly destination')
  await until(async () => unread() === '1', 'weekly read timestamp and count')
  assert.equal(reportId('WEEKLY'),'')
  await clickReady('Create weekly reflection')
  await waitHeading('Your weekly reflection')
  await waitText('Work and its demands came up in your reflections.')
  const week = reportId('WEEKLY')
  assert.match(week,/^[0-9a-f-]{36}$/)
  await until(async () => sql("SELECT count(*) FROM notifications WHERE user_id='"+owner+"' AND attributed_at IS NOT NULL;")==='1','weekly attribution')
  await check('Helpful')
  await clickReady('Send feedback')
  await waitText('Your feedback was saved.')
  await audit('Weekly report')
  await capture('weekly-reflection-from-notification.png',2300)
  const monthlyReminder = sql("SELECT id::text FROM notifications WHERE user_id='"+owner+"' AND type='MONTHLY_REPORT_AVAILABLE';")
  await navigate('/notifications?open='+monthlyReminder+'&channel=email')
  await waitProtected('Monthly reflections')
  await until(() => evaluate('location.search === "?month=2026-05"'), 'exact monthly destination')
  assert.equal(reportId('MONTHLY'),'')
  await clickReady('Create monthly reflection')
  await waitHeading('Your monthly reflection')
  await waitText('Work and its demands came up in your reflections.')
  await until(async () => sql("SELECT count(*) FROM notifications WHERE user_id='"+owner+"' AND attributed_at IS NOT NULL;")==='2','monthly attribution')
  await capture('monthly-reflection-from-notification.png',2300)
  await audit('Monthly report')
  await fit('Monthly report',[360,390,768,1024,1440,390])
  await capture('monthly-report-mobile.png',3300)
  await fit('Monthly report',[1420])
  assert.equal(unread(),'0')
  console.log('Chrome: both exact periods opened, and only explicit generation called the local AI mock. Read status, attribution, and feedback persisted.')

  await clickReady('Settings')
  await waitHeading('Settings')
  await until(() => evaluate('!!document.querySelector("#notification-preferences input[type=time]")'), 'notification preferences')
  await evaluate('document.getElementById("notification-preferences").scrollIntoView()')
  await audit('Settings and notification preferences')
  await capture('notification-preferences.png',2600)
  await fit('Settings',[360,390,768,1024,1440])
  await call('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true})
  await until(() => evaluate('innerWidth===390 && document.documentElement.scrollWidth===document.documentElement.clientWidth'),'mobile preferences fit')
  await capture('notification-preferences-mobile.png',4400)
  await check('Weekly reflection reminders')
  await check('Email delivery')
  await clickReady('Save notification preferences')
  await waitText('Notification preferences saved.')
  assert.equal(sql("SELECT weekly_report_enabled || ':' || email_reminders FROM user_preferences WHERE user_id='"+owner+"';"),'false:false')
  await navigate('/notifications')
  await waitHeading('Notifications')
  await waitText('Your weekly reflection is available')
  await until(() => evaluate('innerWidth===390 && document.documentElement.scrollWidth===document.documentElement.clientWidth'),'mobile center fits')
  await capture('notification-center-mobile.png',1600)

  sql("INSERT INTO mood_entries(user_id,entry_date,mood_score,mood_label) VALUES ('"+owner+"','2026-06-09',4,'GOOD');")
  await setClock('2026-06-15T09:00:00Z')
  await until(async () => sql("SELECT next_reminder_check_at >= TIMESTAMPTZ '2026-07-01T09:00:00Z' FROM user_preferences WHERE user_id='"+owner+"';")==='t','updated future schedule')
  assert.equal(count(),'2')
  sql("DELETE FROM mood_entries WHERE user_id='"+owner+"'; DELETE FROM conversations WHERE user_id='"+owner+"';")
  await navigate('/notifications?source=changed')
  await waitProtected('Notifications')
  await waitText('No notifications to show.')
  const accessAddress=apiOrigin.replace('localhost','127.0.0.1')
  const login=await fetch(accessAddress+'/api/v1/auth/login',{ method:'POST',
    headers:{Origin:frontend,'X-MindReflect-CSRF':'1','Content-Type':'application/json'}, body:JSON.stringify({email,password}) })
  assert.equal(login.status,200)
  const auth=await login.json()
  const withdrawal=await fetch(accessAddress+'/api/v1/users/me/consents',{ method:'POST',
    headers:{Origin:frontend,Authorization:'Bearer '+auth.accessToken,'Content-Type':'application/json'},
    body:JSON.stringify({policyVersion:'1.0',consentType:'PRIVACY_POLICY',granted:false}) })
  assert.equal(withdrawal.status,200)
  assert.equal(count(),'0')
  await navigate('/settings')
  await waitProtected('Settings')
  await clickReady('Delete account')
  await until(() => evaluate('!!document.querySelector("dialog[open] #delete-password")'), 'delete account password control')
  await fill({'delete-password':password,'delete-confirmation':'DELETE'})
  await clickText('Permanently delete account','document.querySelector("dialog[open]")')
  await until(async()=>sql("SELECT count(*) FROM users WHERE id='"+owner+"';")==='0','account cascade')
  assert.equal(count(),'0')
  console.log('Chrome and PostgreSQL: mobile layouts fit, future delivery honored opt-out, source deletion hid reminders, and privacy withdrawal and account deletion removed managed notification data.')

  await call('Emulation.setDeviceMetricsOverride',{width:1050,height:850,deviceScaleFactor:1,mobile:false})
  await call('Page.navigate',{url:previewUrl})
  await waitText('Your wellness reflections are available')
  await capture('synthetic-email-preview.png',1100)
  ws.send(JSON.stringify({ id: ++id, method: 'Browser.close' }))
  await sleep(350)
} finally {
  ws?.close()
  chrome.kill()
  await sleep(350)
  if (resolve(dirname(profile)) === resolve(tmpdir())) {
    await rm(profile, { recursive: true, force: true, maxRetries: 3 }).catch(() => {})
  }
}

'@ | Set-Content -LiteralPath $browserScript -Encoding utf8
$mock = $null
$mockLog = Join-Path $sessionFolder 'provider.log'
$mockErrors = Join-Path $sessionFolder 'provider-errors.log'
$mockScript = Join-Path $sessionFolder 'provider.mjs'
@'
import { createServer } from 'node:http'
let mailAttempts = 0
let first
let accepted
let verificationLink
const escapes = { '&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;' }
const escape = text => text.replace(/[&<>"]/g, character=>escapes[character])
const server = createServer(async (req,res) => {
  if (req.url === '/verification-link') {
    if (!verificationLink) { res.writeHead(404).end(); return }
    res.writeHead(200,{'Cache-Control':'no-store'}).end(verificationLink)
    return
  }
  if (req.url === '/preview') {
    if (!accepted) { res.writeHead(404).end(); return }
    res.writeHead(200,{'Content-Type':'text/html; charset=utf-8'})
    res.end('<!doctype html><html lang="en"><meta name="viewport" content="width=device-width"><title>Synthetic email preview</title><body style="background:#f1f2e8;color:#294638;margin:0;padding:3rem;font:16px system-ui"><main style="max-width:42rem;margin:auto;border:1px solid #d9e2d1;border-radius:1rem;background:#fffdf5;padding:2rem"><p style="font-weight:650">MindReflect AI</p><h1 style="font:2.25rem Georgia">'+escape(accepted.subject)+'</h1><pre style="white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.7;font:inherit">'+escape(accepted.text.split('\n').slice(2).join('\n'))+'</pre></main></body></html>')
    return
  }
  const pieces=[]
  for await (const piece of req) pieces.push(piece)
  const raw=Buffer.concat(pieces).toString()
  const body=JSON.parse(raw)
  if (req.url === '/emails') {
    if (req.headers['idempotency-key']?.startsWith('verify-email/') && body.to?.[0]?.endsWith('.test') && !req.headers.authorization) {
      verificationLink = body.text.split('\n').find(line=>line.startsWith('http://localhost:5175/verify-email#token='))
      res.writeHead(verificationLink ? 202 : 400).end()
      return
    }
    if (!body.to?.[0]?.endsWith('.test') || req.headers.authorization || !body.text.includes('View weekly reflection')
        || !body.text.includes('View monthly reflection') || !body.text.includes('/settings#notification-preferences')
        || !req.headers['idempotency-key']) { res.writeHead(400).end(); return }
    mailAttempts++
    console.log('notification email attempt')
    const key=req.headers['idempotency-key']
    if (mailAttempts===1) { first={key,raw}; res.writeHead(503).end(); return }
    if (mailAttempts!==2 || first.key!==key || first.raw!==raw) { res.writeHead(400).end(); return }
    accepted=body
    res.writeHead(202).end()
    return
  }
  if (req.url !== '/openai/v1/chat/completions' || req.headers.authorization !== 'Bearer synthetic-loopback-key') { res.writeHead(400).end(); return }
  const completion = content => res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify({choices:[{message:{role:'assistant',content},finish_reason:'stop'}]}))
  if (!body.response_format) {
    completion('Take a moment to notice what felt enjoyable about finishing the puzzle.')
    return
  }
  if (body.messages[0].content.startsWith('wellness-analysis-v1')) {
    const evidence = 'finished a colorful puzzle'
    completion(JSON.stringify({schemaVersion:1,emotionalSignals:[],themes:[{text:'Puzzle completion',evidence}],positiveMoments:[],
      challenges:[],copingStrategies:[],goals:[],summary:'You enjoyed finishing a colorful puzzle.',summaryEvidence:[evidence],evidenceQuality:'LIMITED'}))
    return
  }
  const topic=JSON.parse(body.messages[1].content).find(item=>item.text==='Work pressure')
  if (!topic) { res.writeHead(400).end(); return }
  console.log('notification explicit narrative')
  const observation = text=>({text,evidenceRefs:[topic.ref]})
  const answer = JSON.stringify({schemaVersion:1,overview:observation('Work and its demands came up in your reflections.'),
    reflections:[observation('You talked about taking a quiet break.')],
    suggestions:[{title:'Make space for a pause',description:'If helpful, set aside a short pause.',evidenceRefs:[topic.ref]},
       {title:'Reflect on a quiet moment',description:'If you like, note what made room for a pause.',evidenceRefs:[topic.ref]}],
    reflectionQuestion:null})
  res.writeHead(200,{'Content-Type':'application/json'}).end(JSON.stringify({choices:[{message:{role:'assistant',content:answer},finish_reason:'stop'}]}))
})
server.listen(0,'127.0.0.1',()=>console.log(server.address().port))
'@ | Set-Content -LiteralPath $mockScript -Encoding utf8
try {
    node.exe --check $browserScript
    if ($LASTEXITCODE) { throw 'Chrome verification script syntax check failed' }
    $jarDeadline = (Get-Date).AddSeconds(540)
    while (-not (Test-Path -LiteralPath 'backend/target/backend-0.1.0-SNAPSHOT.jar.original')) {
        if ((Get-Date) -gt $jarDeadline) { throw 'Packaged backend was not ready for browser verification' }
        Start-Sleep -Milliseconds 500
    }
    Start-Sleep -Milliseconds 600
    docker run -d --rm --name $name -p '127.0.0.1::5432' --env POSTGRES_DB --env POSTGRES_USER --env POSTGRES_PASSWORD --health-cmd 'pg_isready -h 127.0.0.1 -U notification_check -d mindreflect_notification_check' --health-interval 1s --health-timeout 3s --health-retries 40 postgres:17 | Out-Null
    if ($LASTEXITCODE) { throw 'Temporary PostgreSQL did not start' }
    $containerStarted = $true
    $deadline = (Get-Date).AddSeconds(50)
    do {
        $state = docker inspect --format '{{.State.Health.Status}}' $name
        if ($LASTEXITCODE) { throw 'Docker health status failed' }
        if ($state -eq 'healthy') { break }
        if ((Get-Date) -gt $deadline) { throw 'PostgreSQL did not become healthy' }
        Start-Sleep -Milliseconds 500
    } while ($true)
    $binding = docker port $name 5432/tcp
    if ($LASTEXITCODE -or $binding -notmatch '^127\.0\.0\.1:(\d+)$') { throw 'PostgreSQL has no loopback binding' }
    $env:DB_PORT = $Matches[1]
    [xml]$testReport = Get-Content -Raw -LiteralPath 'backend/target/surefire-reports/TEST-com.mindreflect.notifications.NotificationIntegrationTest.xml'
    $testClasspath = ($testReport.testsuite.properties.property | Where-Object name -eq 'java.class.path').value
    if (-not $testClasspath) { throw 'Test runtime classpath is unavailable' }
    $mock = Start-Process -PassThru -WindowStyle Hidden -FilePath (Get-Command node.exe).Source -ArgumentList @(('"{0}"' -f $mockScript)) -RedirectStandardOutput $mockLog -RedirectStandardError $mockErrors
    $mockDeadline = (Get-Date).AddSeconds(15)
    do {
        $mockPort = Get-Content -LiteralPath $mockLog -TotalCount 1
        if ($mockPort -match '^\d+$') { break }
        if ((Get-Date) -gt $mockDeadline) { throw 'Groq mock did not become ready' }
        Start-Sleep -Milliseconds 200
    } while ($true)
    $env:GROQ_API_KEY = 'synthetic-loopback-key'
    $env:GROQ_BASE_URL = "http://127.0.0.1:$mockPort/openai/v1"
    $env:GROQ_MODEL = 'openai/gpt-oss-120b'
    $env:NOTIFICATION_MOCK_ENDPOINT = "http://127.0.0.1:$mockPort/emails"
    $backend = Start-Process -FilePath $JavaExecutable -ArgumentList @('-cp', ('"{0}"' -f $testClasspath), 'com.mindreflect.browser.NotificationBrowserFixture', '--server.port=0', '--server.address=127.0.0.1') -WindowStyle Hidden -PassThru -RedirectStandardOutput $backendLog -RedirectStandardError $backendErrors
    $deadline = (Get-Date).AddSeconds(65)
    do {
        $backend.Refresh()
        if ($backend.HasExited) { throw 'Backend exited before becoming healthy' }
        $started = Select-String -LiteralPath $backendLog -Pattern 'Tomcat started on port (\d+)' | Select-Object -Last 1
        if ($started) {
            $port = $started.Matches[0].Groups[1].Value
            $env:VITE_API_BASE_URL = "http://localhost:$port"
            try {
                $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/actuator/health" -Headers @{Accept='application/json'} -TimeoutSec 2
                if ($health.status -eq 'UP') { break }
            } catch {}
        }
        if ((Get-Date) -gt $deadline) { throw 'Backend health timed out' }
        Start-Sleep -Milliseconds 400
    } while ($true)
    $frontendFolder = Join-Path $root 'frontend'
    $viteArguments = @('node_modules/vite/bin/vite.js','--host','127.0.0.1','--port','5175','--strictPort')
    if ($ProductionBuild) {
        $bundle = Join-Path $screens 'browser-build'
        Push-Location -LiteralPath $frontendFolder
        try { node.exe node_modules/vite/bin/vite.js build --outDir $bundle }
        finally { Pop-Location }
        if ($LASTEXITCODE) { throw 'Production browser fixture build failed' }
        $viteArguments = @('node_modules/vite/bin/vite.js','preview','--outDir',('"{0}"' -f $bundle),'--host','127.0.0.1','--port','5175','--strictPort')
    }
    $frontend = Start-Process -PassThru -WindowStyle Hidden -FilePath (Get-Command node.exe).Source -ArgumentList $viteArguments -WorkingDirectory $frontendFolder -RedirectStandardOutput $frontendLog -RedirectStandardError $frontendErrors
    $deadline = (Get-Date).AddSeconds(40)
    do {
        $frontend.Refresh()
        if ($frontend.HasExited) { throw 'Vite exited before becoming ready' }
        try {
            $page = Invoke-WebRequest -Uri 'http://127.0.0.1:5175/' -TimeoutSec 2 -UseBasicParsing
            if ($page.StatusCode -eq 200) { break }
        } catch {}
        if ((Get-Date) -gt $deadline) { throw 'Vite startup timed out' }
        Start-Sleep -Milliseconds 400
    } while ($true)

    node.exe $browserScript $ChromeExecutable $env:VITE_API_BASE_URL $name $screens $clockFile "http://127.0.0.1:$mockPort/preview" $AxeScript
    if ($LASTEXITCODE) { throw 'Chrome notification smoke test failed' }
    if (@(Select-String -LiteralPath $mockLog -Pattern '^notification email attempt$').Count -ne 2) {
        throw 'Expected exactly two local email attempts'
    }
    if (@(Select-String -LiteralPath $mockLog -Pattern '^notification explicit narrative$').Count -ne 2) {
        throw 'Expected exactly two explicitly requested local narratives'
    }
    $eventNames = 'eligible','created','available','read','action_clicked','report_opened','email_attempted','email_accepted','email_failed','preference_updated','email_opt_in','email_opt_out'
    foreach ($event in $eventNames) {
        if (-not (Select-String -LiteralPath $backendLog -SimpleMatch "product_event=notification_$event ")) {
            throw "Missing notification analytics event: $event"
        }
    }
    'Local mock saw one failed and one accepted email attempt using the same key. The application emitted the expected privacy-safe event types.'
    "Screenshots: $screens"
} catch {
    foreach ($log in @($backendLog,$backendErrors,$frontendLog,$frontendErrors,$mockErrors)) {
        if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 12 }
    }
    throw
} finally {
    foreach ($process in @($frontend,$backend,$mock)) {
        if ($null -ne $process -and -not $process.HasExited) {
            Stop-Process -Id $process.Id
            $process.WaitForExit(5000) | Out-Null
        }
    }
    if ($containerStarted) { docker stop --time 8 $name | Out-Null }
    foreach ($file in @($backendLog,$backendErrors,$frontendLog,$frontendErrors,$browserScript,$mockLog,$mockErrors,$mockScript,$clockFile,($clockFile + '.next'))) {
        if (Test-Path -LiteralPath $file) { Remove-Item -LiteralPath $file }
    }
    if (-not (Get-ChildItem -LiteralPath $sessionFolder)) { Remove-Item -LiteralPath $sessionFolder }
}
