
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { execFileSync, spawn } from 'node:child_process'
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises'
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

const frontend = 'http://localhost:5176'
const [chromeExecutable, apiOrigin, dbContainer, screensFolder, axePath] = process.argv.slice(2)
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
  const completed = new Set()
  let id = 0
  ws.addEventListener('message', ({ data }) => {
    const event = JSON.parse(data)
    if (event.method === 'Network.requestWillBeSent') {
      methodByRequest.set(event.params.requestId, event.params.request.method)
    }
    if (event.method === 'Network.responseReceived') {
      const { url, status } = event.params.response
      if (url.startsWith(apiOrigin + '/api/')) {
        responses.push([new URL(url).pathname, methodByRequest.get(event.params.requestId), status, event.params.requestId])
      }
    }
    if (event.method === 'Network.loadingFinished') completed.add(event.params.requestId)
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

  async function clickText(label, parent = 'document') {
    return evaluate('(() => { const node = Array.from(' + parent
      + '.querySelectorAll("button,a")).find((item) => item.textContent.trim() === ' + JSON.stringify(label)
      + '); if (!node) throw new Error("Control unavailable"); node.click(); })()')
  }

  function sql(query) {
    return execFileSync('docker', ['exec', dbContainer, 'psql', '-U', 'admin_demo_runner', '-d',
      'mindreflect_admin_demo', '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', query], { encoding: 'utf8', windowsHide: true }).trim()
  }

  const email = 'browser-admin-' + randomUUID() + '@example.test'
  const password = 'Aa9@' + randomUUID().replaceAll('-', '')
  await call('Network.enable')
  await call('Emulation.setDeviceMetricsOverride', { width: 1420, height: 960, deviceScaleFactor: 1, mobile: false })
  await call('Page.navigate', { url: frontend })
  await until(() => evaluate('document.querySelector("[role=status]")?.textContent.includes("Backend connected")'), 'healthy landing')
  await evaluate('document.querySelector("a[href=\\"/register\\"]").click()')
  await waitHeading('Create your account')
  await fill({ name: 'Synthetic Admin', email, password, confirmPassword: password })
  await evaluate('document.querySelector("button[type=submit]").click()')
  await waitHeading('Registration request received')
  assert.ok(responses.some(([path, method, status]) => path.endsWith('/register') && method === 'POST' && status === 201))
  function waitText(value) {
    return until(() => evaluate('document.body.textContent.includes(' + JSON.stringify(value) + ')'), value)
  }
  async function clickReady(label) {
    await until(() => evaluate('Array.from(document.querySelectorAll("button,a")).some(node => node.textContent.trim() === ' +
      JSON.stringify(label) + ' && !node.disabled)'), label + ' available')
    await clickText(label)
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

  const apiAddress = apiOrigin.replace('localhost', '127.0.0.1')
  const navigate = (path) => call('Page.navigate', { url: frontend + path })
  async function signIn() {
    await waitHeading('Welcome back')
    await fill({ email, password })
    await evaluate('document.querySelector("button[type=submit]").click()')
  }
  async function open(section, title) {
    await clickText(section, 'document.querySelector(".admin-sidebar")')
    await waitHeading(title ?? section)
  }
  async function select(selector, value) {
    await evaluate('(() => {const select=document.querySelector(' + JSON.stringify(selector) + '); select.value='
      + JSON.stringify(value) + ';select.dispatchEvent(new Event("change",{bubbles:true}));})()')
  }
  async function kpi(label, value) {
    const readValue = () => evaluate('Array.from(document.querySelectorAll(".admin-metric")).find(node=>node.querySelector("h2").textContent === '
      + JSON.stringify(label) + ')?.querySelector(".admin-value").textContent')
    try {
      await until(async () => await readValue() === value, label + ' = ' + value)
    } catch (failure) {
      assert.equal(await readValue(), value, label)
      throw failure
    }
  }
  async function apiToken() {
    const login = await fetch(apiAddress + '/api/v1/auth/login', { method:'POST',
      headers:{Origin:frontend,'X-MindReflect-CSRF':'1','Content-Type':'application/json'},
      body:JSON.stringify({email,password}) })
    assert.equal(login.status,200)
    return (await login.json()).accessToken
  }
  async function privateGet(path,token,status) {
    const result=await fetch(apiAddress+path,{headers:{Origin:frontend,Authorization:'Bearer '+token}})
    assert.equal(result.status,status)
    return result.json()
  }
  async function browserResponse(path) {
    const [, , , requestId] = await until(async () => responses.find(([pathname, method, status, id]) =>
      pathname === path && method === 'GET' && status === 200 && completed.has(id)), path + ' response')
    const { body, base64Encoded } = await call('Network.getResponseBody', { requestId })
    return base64Encoded ? Buffer.from(body, 'base64').toString('utf8') : body
  }

  await navigate('/admin')
  await signIn()
  await waitHeading('Administrator access required')
  await privateGet('/api/v1/admin/overview',await apiToken(),403)
  const owner=sql("UPDATE users SET role='ADMIN' WHERE email='"+email+"' AND role='USER' AND name='Synthetic Admin' RETURNING id;")
  assert.match(owner,/^[0-9a-f-]{36}$/)
  await call('Network.clearBrowserCookies')
  await navigate('/admin')
  await signIn()
  await waitHeading('Overview')
  await waitText('Synthetic demo data')
  await kpi('Total registered users','72')
  await kpi('New registrations','36')
  const daily = sql("SELECT count(DISTINCT subject) FROM analytics_activity WHERE day = (now() AT TIME ZONE 'UTC')::date - 1;")
  assert.equal(daily, '28')
  await kpi('Daily active users',daily)
  await audit('Admin overview')
  await capture('admin-overview.png',1550)

  await select('.admin-filters select','7')
  await kpi('New registrations','0')
  await select('.admin-filters select','30')
  await kpi('New registrations','36')

  await open('User management')
  await clickReady('Next')
  await waitText('Page 2')
  await until(() => evaluate('!!document.querySelector(".admin-search input")'), 'account search')
  await evaluate('document.querySelector(".admin-search input").focus()')
  await call('Input.insertText',{text:'Synthetic Participant 007'})
  await clickReady('Search')
  await waitText('Synthetic Participant 007')
  await clickReady('View details')
  await clickReady('Suspend account')
  await until(() => evaluate('!!document.querySelector("dialog[open] select")'), 'confirmation dialog')
  await select('dialog select','SECURITY')
  await clickText('Suspend account','document.querySelector("dialog[open]")')
  await waitText('Synthetic Participant 007 was suspended.')
  await clickReady('Reactivate account')
  await until(() => evaluate('!!document.querySelector("dialog[open] select")'), 'reactivation confirmation')
  await select('dialog select','ACCOUNT_RESTORED')
  await clickText('Reactivate account','document.querySelector("dialog[open]")')
  await waitText('Synthetic Participant 007 was reactivated.')
  const target=sql("SELECT id::text FROM users WHERE email='synthetic-admin-demo-007@example.test';")
  assert.equal(sql("SELECT string_agg(action,',' ORDER BY occurred_at) FROM admin_audit WHERE target_id='"+target+"';"),'SUSPEND,REACTIVATE')
  await audit('Admin account management')
  await capture('admin-user-management.png',1250)

  await open('Acquisition')
  await waitText('Daily registrations')
  await kpi('New registrations','36')
  await capture('admin-acquisition.png',1650)
  await open('Activation')
  await kpi('Activation rate','55.6%')
  await open('Engagement')
  await kpi('DAU',daily)
  for (const [label, days] of [['WAU', 7], ['MAU', 30]]) {
    const measured = sql(`SELECT count(DISTINCT subject) FROM analytics_activity WHERE day >= (now() AT TIME ZONE 'UTC')::date - ${days} AND day < (now() AT TIME ZONE 'UTC')::date;`)
    await kpi(label, measured)
  }
  await capture('admin-engagement.png',1500)
  await open('Retention')
  await waitText('Registration cohorts')
  assert.equal(await evaluate('Boolean(document.querySelector(".admin-heatmap"))'),true)
  assert.equal(await evaluate('document.querySelector(".admin-heatmap").textContent.includes("50%")'),true)
  await audit('Admin retention')
  await capture('admin-retention.png',1450)
  await open('Feature adoption')
  await browserResponse('/api/v1/admin/analytics/features')

  await open('Report analytics')
  await select('.admin-scopes select','WEEKLY')
  await kpi('Observed adoption','50%')
  await capture('admin-weekly-reports.png',2200)
  await select('.admin-scopes select','MONTHLY')
  await kpi('Observed adoption','50%')
  await capture('admin-monthly-reports.png',2200)
  await open('Report conversion')
  await waitText('Eligible period')
  await call('Page.bringToFront')
  await call('Emulation.setFocusEmulationEnabled',{enabled:true})
  await evaluate('document.querySelectorAll(".admin-funnel button")[1].focus()')
  const enter={key:'Enter',code:'Enter',windowsVirtualKeyCode:13,nativeVirtualKeyCode:13}
  await call('Input.dispatchKeyEvent',{type:'keyDown',text:'\r',unmodifiedText:'\r',...enter})
  await call('Input.dispatchKeyEvent',{type:'keyUp',...enter})
  await waitText('50% converted')
  await audit('Admin report conversion')
  await capture('admin-report-conversion.png',1600)

  await open('Notification analytics')
  await select('.admin-scopes select','ALL')
  await kpi('In-app notifications created','72')
  await kpi('In-app read rate','66.7%')
  await capture('admin-notification-analytics.png',1900)
  await open('AI performance')
  await kpi('Measured AI requests','128')
  await waitText('AI performance by feature')
  await capture('admin-ai-performance.png',1500)
  await open('System health')
  await waitText('PostgreSQL')
  await waitText('Service status')
  await audit('Admin system health')
  await capture('admin-system-health.png',1450)
  await open('Audit history')
  await waitText('Suspension')
  await waitText('Reactivation')
  await capture('admin-audit-history.png',1450)

  const targetAccount=JSON.parse(await browserResponse('/api/v1/admin/users/'+target))
  assert.deepEqual(Object.keys(targetAccount).sort(),['createdAt','email','id','name','role','status'])
  const sections=['acquisition','activation','engagement','retention','features','reports','funnels','notifications','ai-performance']
  const paths=['overview','system-health','audit-history','users',...sections.map(section => 'analytics/'+section)]
  for(const path of paths){
    const payload=await browserResponse('/api/v1/admin/'+path)
    assert.doesNotMatch(payload,/analytics_subject|Synthetic demo placeholder|"moodScore"|"conversationId"|"passwordHash"/)
  }
  console.log('Chrome and PostgreSQL: admin access, session sign-in, search, paging, suspension, reactivation, audit, dated metrics, retention, report funnels, notification counts, and AI performance matched the isolated fixtures.')

  await open('Overview')
  await kpi('New registrations','36')
  await call('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:true})
  await until(()=>evaluate('innerWidth===390 && document.documentElement.scrollWidth===document.documentElement.clientWidth'),'390px admin overview without horizontal overflow')
  await audit('Mobile admin overview')
  await capture('admin-mobile.png',3500)
  console.log('Chrome: native keyboard activation and a 390px mobile admin viewport passed.')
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
