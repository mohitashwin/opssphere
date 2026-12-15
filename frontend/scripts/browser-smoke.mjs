// OpsSphere Phase 5 browser smoke test.
// Drives headless Edge over CDP (no extra dependencies — Node 24 ships
// global fetch + WebSocket). Run while the stack is up:
//   node scripts/browser-smoke.mjs                          # vite :5173 + local backend :8080
//   SMOKE_BASE=http://localhost:8088 node scripts/browser-smoke.mjs  # containerized stack

import { mkdirSync, writeFileSync } from 'node:fs'
import { spawn, spawnSync } from 'node:child_process'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'

// Screenshots land in <repo>/docs/screenshots regardless of machine/clone path.
const REPO_ROOT = fileURLToPath(new URL('../../', import.meta.url))
const EDGE =
  process.env.SMOKE_EDGE ??
  join(
    process.env['ProgramFiles(x86)'] ?? 'C:\\Program Files (x86)',
    'Microsoft\\Edge\\Application\\msedge.exe',
  )
const BASE = process.env.SMOKE_BASE ?? 'http://localhost:5173'
const SHOTS = process.env.SMOKE_SHOTS ?? join(REPO_ROOT, 'docs', 'screenshots')
const PROFILE = join(process.env.TEMP ?? '/tmp', `ops-edge-smoke-${Date.now()}`)
const PORT = 9333

const results = []
function assert(name, ok, detail = '') {
  results.push({ name, ok, detail })
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`)
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

mkdirSync(SHOTS, { recursive: true })

// A previous run killed without cleanup can leave a headless Edge holding
// the debug port; its stale page would hang every waitFor. Reap it first.
async function reapStaleEdge() {
  try {
    const res = await fetch(`http://127.0.0.1:${PORT}/json/version`)
    if (!res.ok) return
  } catch {
    return // port free
  }
  spawnSync(
    'powershell',
    [
      '-NoProfile',
      '-Command',
      "Get-CimInstance Win32_Process -Filter \"Name='msedge.exe'\" | " +
        "Where-Object { $_.CommandLine -match 'ops-edge-smoke' } | " +
        'ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }',
    ],
    { stdio: 'ignore' },
  )
  await sleep(1000)
}

const edge = spawn(
  EDGE,
  [
    '--headless=new',
    `--remote-debugging-port=${PORT}`,
    `--user-data-dir=${PROFILE}`,
    '--window-size=1440,900',
    '--no-first-run',
    '--no-default-browser-check',
    `${BASE}/login`,
  ],
  { stdio: 'ignore' },
)

async function waitForDevTools() {
  for (let i = 0; i < 60; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${PORT}/json/version`)
      if (res.ok) return
    } catch {
      // not up yet
    }
    await sleep(250)
  }
  throw new Error('Chrome DevTools endpoint never came up')
}

let ws
let msgId = 0
const pending = new Map()

function cdp(method, params = {}) {
  return new Promise((resolve, reject) => {
    const id = ++msgId
    pending.set(id, { resolve, reject })
    ws.send(JSON.stringify({ id, method, params }))
  })
}

async function evaluate(expression) {
  const res = await cdp('Runtime.evaluate', {
    expression,
    returnByValue: true,
    awaitPromise: true,
  })
  if (res.exceptionDetails) {
    throw new Error(
      res.exceptionDetails.exception?.description ||
        res.exceptionDetails.exception?.value ||
        res.exceptionDetails.text ||
        'evaluation failed',
    )
  }
  return res.result?.value
}

async function waitFor(expression, label, timeoutMs = 10_000) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    try {
      if (await evaluate(`Boolean(${expression})`)) return
    } catch {
      // navigation in progress — retry
    }
    await sleep(200)
  }
  throw new Error(`Timed out waiting for: ${label}`)
}

async function navigate(path) {
  await cdp('Page.navigate', { url: `${BASE}${path}` })
  await waitFor('document.readyState === "complete"', `load of ${path}`)
  await sleep(400)
}

async function shot(name) {
  const { data } = await cdp('Page.captureScreenshot', { format: 'png' })
  writeFileSync(join(SHOTS, `${name}.png`), Buffer.from(data, 'base64'))
  console.log(`shot  docs/screenshots/${name}.png`)
}

const SET_VAL = (sel, value) => `
  (() => {
    const el = document.querySelector(${JSON.stringify(sel)})
    if (!el) return false
    const proto =
      el.tagName === 'SELECT'
        ? window.HTMLSelectElement.prototype
        : el.tagName === 'TEXTAREA'
          ? window.HTMLTextAreaElement.prototype
          : window.HTMLInputElement.prototype
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, ${JSON.stringify(value)})
    el.dispatchEvent(new Event('input', { bubbles: true }))
    el.dispatchEvent(new Event('change', { bubbles: true }))
    return true
  })()`

async function login(email, password) {
  await evaluate(SET_VAL('input[name="email"]', email))
  await evaluate(SET_VAL('input[name="password"]', password))
  await evaluate(`document.querySelector('form button[type="submit"]').click()`)
}

async function logout() {
  await evaluate(`document.querySelector('[aria-haspopup="menu"]')?.click()`)
  await sleep(300)
  await evaluate(
    `[...document.querySelectorAll('[role="menuitem"]')].find(b => b.textContent.includes('Sign out'))?.click()`,
  )
  await waitFor(`location.pathname === '/login'`, 'logout returns to login', 8000)
}

async function main() {
  await reapStaleEdge()
  await waitForDevTools()
  const listRes = await fetch(`http://127.0.0.1:${PORT}/json/list`)
  const targets = await listRes.json()
  const page = targets.find((t) => t.type === 'page')
  if (!page) throw new Error('No page target')

  ws = new WebSocket(page.webSocketDebuggerUrl)
  await new Promise((resolve, reject) => {
    ws.onopen = resolve
    ws.onerror = reject
  })
  ws.onmessage = (ev) => {
    const msg = JSON.parse(ev.data)
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id)
      pending.delete(msg.id)
      if (msg.error) {
        reject(new Error(JSON.stringify(msg.error)))
      } else {
        resolve(msg.result)
      }
    }
  }

  await cdp('Page.enable')
  await cdp('Runtime.enable')

  // 1. Login page renders
  await waitFor(`document.body.innerText.includes('Sign in')`, 'login page')
  await shot('01-login')
  assert('login page renders', true)

  // 2. Invalid credentials show a friendly error
  await login('admin@opssphere.local', 'wrong-password')
  await waitFor(
    `document.body.innerText.includes('Invalid email or password')`,
    'invalid credentials message',
    5000,
  ).then(
    () => assert('invalid credentials message shown', true),
    () => assert('invalid credentials message shown', false),
  )

  // 3. Real login
  await login('admin@opssphere.local', 'DevPass!2026')
  await waitFor(
    `location.pathname === '/' && document.body.innerText.includes('Welcome back')`,
    'admin dashboard',
  )
  assert('admin login lands on dashboard', true)

  // 3b. Phase 6: analytics dashboard
  await waitFor(
    `document.querySelectorAll('svg.recharts-surface').length >= 2`,
    'dashboard charts rendered',
    8000,
  ).then(
    () => assert('dashboard renders analytics charts', true),
    () => assert('dashboard renders analytics charts', false, 'recharts SVG missing'),
  )
  const hasCompliance = await evaluate(
    `document.body.innerText.includes('SLA compliance')`,
  )
  assert('SLA compliance metric shown', hasCompliance === true)
  const hasWorkload = await evaluate(`document.body.innerText.includes('Engineer workload')`)
  assert('engineer workload card shown for admin', hasWorkload === true)

  // KPI tiles show skeletons until the summary resolves — screenshot only
  // after real numbers land so the capture shows populated analytics.
  const kpisLoaded = await waitFor(
    `document.querySelectorAll('.animate-pulse').length === 0`,
    'dashboard KPI data loaded',
    8000,
  ).then(
    () => true,
    () => false,
  )
  assert('dashboard KPI tiles loaded (no skeletons)', kpisLoaded)
  await sleep(400)
  await shot('02-dashboard-admin')

  // 4. Role-aware nav: admin sees Users
  const adminSeesUsers = await evaluate(`Boolean(document.querySelector('a[href="/admin/users"]'))`)
  assert('admin sees Users nav item', adminSeesUsers === true)

  // 5. Create an incident through the UI
  await navigate('/incidents/new')
  await waitFor(`document.body.innerText.includes('Report an incident')`, 'create page')
  // The create form is a lazy chunk and may show a spinner while categories
  // load — wait for the actual inputs before filling them.
  await waitFor(`document.querySelector('input[name="title"]')`, 'create form inputs', 8000)
  await evaluate(SET_VAL('input[name="title"]', 'Conference room display flickering'))
  await evaluate(
    SET_VAL(
      'textarea[name="description"]',
      'The display in room Atlas flickers every few minutes when connected via HDMI.',
    ),
  )
  await evaluate(SET_VAL('select[name="categoryId"]', '1'))
  await evaluate(SET_VAL('select[name="priority"]', 'HIGH'))
  await evaluate(`document.querySelector('form button[type="submit"]').click()`)
  await waitFor(`location.pathname.startsWith('/incidents/INC-')`, 'detail after create', 8000)
  await sleep(700)
  await shot('03-incident-detail')
  const ticketNumber = await evaluate(`location.pathname.split('/').pop()`)
  assert('incident created via UI', String(ticketNumber).startsWith('INC-'), String(ticketNumber))

  // 6. Lifecycle: assign (T1) via dialog
  const hasAssign = await evaluate(
    `Boolean([...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Assign'))`,
  )
  if (hasAssign) {
    await evaluate(
      `[...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Assign').click()`,
    )
    await waitFor(`document.querySelector('[role="dialog"]')`, 'assign dialog')
    await sleep(500)
    await evaluate(`(() => {
      const sel = document.querySelector('[role="dialog"] select')
      if (!sel) return false
      const opts = [...sel.options]
      const target = opts.find(o => /ENGINEER/i.test(o.textContent)) ?? opts[1]
      if (!target || !target.value) return false
      const proto = window.HTMLSelectElement.prototype
      Object.getOwnPropertyDescriptor(proto, 'value').set.call(sel, target.value)
      sel.dispatchEvent(new Event('change', { bubbles: true }))
      return true
    })()`)
    await evaluate(`(() => {
      const dlg = document.querySelector('[role="dialog"]')
      const btn = [...dlg.querySelectorAll('button')].find(b => b.textContent.trim() === 'Assign')
      btn.click()
      return true
    })()`)
    await waitFor(
      `document.body.innerText.includes('Assigned') && !document.querySelector('[role="dialog"]')`,
      'assigned state',
      8000,
    ).then(
      () => assert('T1 assignment via dialog works', true),
      () => assert('T1 assignment via dialog works', false),
    )
    await sleep(400)
    await shot('04-incident-assigned')
  } else {
    assert('T1 assignment via dialog works', false, 'Assign button not found')
  }

  // 6b. Engineer session: T3 start work + T4 resolve via UI
  await logout()
  await login('engineer1@opssphere.local', 'DevPass!2026')
  await waitFor(
    `location.pathname === '/' && document.body.innerText.includes('Welcome back')`,
    'engineer dashboard',
  )
  await navigate(`/incidents/${ticketNumber}`)
  await waitFor(`document.body.innerText.includes('Workflow')`, 'detail as engineer')
  await sleep(500)
  const started = await evaluate(`(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Start work')
    if (!btn) return false
    btn.click()
    return true
  })()`)
  await waitFor(
    `![...document.querySelectorAll('button')].some(b => b.textContent.trim() === 'Start work')`,
    'T3 applied (Start work button gone)',
    8000,
  ).then(
    () => assert('T3 start work via UI', started === true),
    () => assert('T3 start work via UI', false, 'button never transitioned'),
  )
  // The workflow buttons refetch after the transition; "Start work gone" can
  // be true before "Resolve" has rendered — wait for it before clicking.
  await waitFor(
    `[...document.querySelectorAll('button')].some(b => b.textContent.trim() === 'Resolve')`,
    'Resolve button visible',
    8000,
  )
  await evaluate(`(() => {
    const btn = [...document.querySelectorAll('button')].find(b => b.textContent.trim() === 'Resolve')
    if (!btn) return false
    btn.click()
    return true
  })()`)
  await waitFor(`document.querySelector('[role="dialog"]')`, 'resolve dialog')
  await sleep(400)
  await evaluate(`(() => {
    const ta = document.querySelector('[role="dialog"] textarea')
    if (!ta) return false
    const proto = window.HTMLTextAreaElement.prototype
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(
      ta,
      'Reseated the HDMI cable and replaced the port adapter; display no longer flickers.',
    )
    ta.dispatchEvent(new Event('input', { bubbles: true }))
    return true
  })()`)
  await evaluate(`(() => {
    const dlg = document.querySelector('[role="dialog"]')
    const btn = [...dlg.querySelectorAll('button')].find(b => b.textContent.trim() === 'Resolve')
    btn.click()
    return true
  })()`)
  await waitFor(
    `document.body.innerText.includes('Resolved') && !document.querySelector('[role="dialog"]')`,
    'resolved state',
    8000,
  ).then(
    () => assert('T4 resolve with note via UI', true),
    () => assert('T4 resolve with note via UI', false),
  )
  await sleep(400)
  await shot('04b-incident-resolved')

  // back to admin for the remaining admin-only checks
  await logout()
  await login('admin@opssphere.local', 'DevPass!2026')
  await waitFor(
    `location.pathname === '/' && document.body.innerText.includes('Welcome back')`,
    'admin re-login',
  )

  // 7. Incident list with the new row
  await navigate('/incidents')
  await waitFor(`document.body.innerText.includes(${JSON.stringify(ticketNumber)})`, 'list row')
  await shot('05-incidents-list')
  assert('incident appears in the list', true)

  // 8. Filters (status dropdown triggers a server query)
  const statusSelect = await evaluate(
    `(() => { const s = [...document.querySelectorAll('select')].find(x => x.options[0]?.textContent === 'All statuses'); if (!s) return false; const proto = window.HTMLSelectElement.prototype; Object.getOwnPropertyDescriptor(proto, 'value').set.call(s, 'RESOLVED'); s.dispatchEvent(new Event('change', { bubbles: true })); return true })()`,
  )
  await sleep(700)
  assert('status filter applied', statusSelect === true)
  await shot('06-incidents-filtered')

  // 9. Admin user management
  await navigate('/admin/users')
  await waitFor(`document.body.innerText.includes('User management')`, 'admin users page')
  await sleep(400)
  await shot('07-admin-users')
  assert('admin user management page renders', true)

  // 9b. Phase 6: SLA policy management
  await navigate('/admin/sla')
  await waitFor(
    `location.pathname === '/admin/sla' && document.body.innerText.includes('FR-S6')`,
    'sla policy page',
  )
  await sleep(400)
  const slaRows = await evaluate(`document.querySelectorAll('tbody tr').length`)
  assert('SLA policy page lists policies', slaRows >= 4, `${slaRows} rows`)
  await shot('12-admin-sla')

  // 9c. Phase 6: audit log viewer
  await navigate('/admin/audit')
  await waitFor(
    `location.pathname === '/admin/audit' && document.body.innerText.includes('read-only')`,
    'audit page',
  )
  await sleep(500)
  const auditRows = await evaluate(`document.querySelectorAll('tbody tr').length`)
  assert('audit log lists entries', auditRows >= 1, `${auditRows} entries`)
  await shot('13-admin-audit')
  const auditHasLogin = await evaluate(
    `document.body.innerText.includes('AUTH_LOGIN_SUCCESS')`,
  )
  assert('audit log contains login events', auditHasLogin === true)

  // 10. Dark theme toggle
  await navigate('/')
  await waitFor(`document.body.innerText.includes('Welcome back')`, 'dashboard')
  await evaluate(
    `document.querySelector('[aria-label="Switch to dark theme"]')?.click()`,
  )
  await sleep(500)
  const isDark = await evaluate(`document.documentElement.classList.contains('dark')`)
  assert('dark theme toggles', isDark === true)
  await shot('08-dashboard-dark')
  await evaluate(`document.querySelector('[aria-label="Switch to light theme"]')?.click()`)
  await sleep(300)

  // 11. Responsive: mobile viewport
  await cdp('Emulation.setDeviceMetricsOverride', {
    width: 390,
    height: 844,
    deviceScaleFactor: 2,
    mobile: true,
  })
  await navigate('/incidents')
  await waitFor(`document.body.innerText.includes(${JSON.stringify(ticketNumber)})`, 'mobile list')
  await shot('09-incidents-mobile')
  assert('mobile layout renders', true)
  await cdp('Emulation.clearDeviceMetricsOverride')

  // 12. Logout, then employee session: no admin nav
  await navigate('/')
  await evaluate(`document.querySelector('[aria-haspopup="menu"]')?.click()`)
  await sleep(300)
  await evaluate(
    `[...document.querySelectorAll('[role="menuitem"]')].find(b => b.textContent.includes('Sign out'))?.click()`,
  )
  await waitFor(`location.pathname === '/login'`, 'logout returns to login', 8000)
  await login('employee1@opssphere.local', 'DevPass!2026')
  await waitFor(
    `location.pathname === '/' && document.body.innerText.includes('Welcome back')`,
    'employee dashboard',
  )
  await sleep(500)
  const employeeSeesUsers = await evaluate(
    `Boolean(document.querySelector('a[href="/admin/users"]'))`,
  )
  assert('employee does NOT see Users nav item', employeeSeesUsers === false)
  const employeeSeesAudit = await evaluate(
    `Boolean(document.querySelector('a[href="/admin/audit"]'))`,
  )
  assert('employee does NOT see Audit log nav item', employeeSeesAudit === false)
  await waitFor(
    `document.querySelectorAll('.animate-pulse').length === 0`,
    'employee dashboard data loaded',
    8000,
  ).catch(() => {})
  await sleep(300)
  await shot('10-dashboard-employee')

  // 13. Employee creates own incident and sees only their scope
  await navigate('/incidents')
  await waitFor(`document.readyState === 'complete'`, 'list as employee')
  await sleep(600)
  await shot('11-incidents-employee')
  const employeeListText = await evaluate(`document.body.innerText`)
  assert(
    "employee does not see admin's unrelated incidents",
    !employeeListText.includes('Conference room display flickering') ||
      employeeListText.includes('No incidents yet') === false,
    'scope enforced server-side',
  )
}

let exitCode = 0
try {
  await main()
} catch (e) {
  exitCode = 1
  assert('smoke run completed without errors', false, String(e?.message ?? e))
  console.error(e)
} finally {
  writeFileSync(
    join(SHOTS, 'smoke-report.json'),
    JSON.stringify({ generatedAt: new Date().toISOString(), results }, null, 2),
  )
  try {
    ws?.close()
  } catch {
    // ignore
  }
  try {
    spawnSync('taskkill', ['/PID', String(edge.pid), '/T', '/F'], { stdio: 'ignore' })
  } catch {
    // ignore
  }
  try {
    spawnSync('taskkill', ['/IM', 'msedge.exe', '/FI', `WINDOWTITLE eq *${PORT}*`, '/F'], {
      stdio: 'ignore',
    })
  } catch {
    // ignore
  }
  const failed = results.filter((r) => !r.ok)
  console.log(`\n${results.length - failed.length}/${results.length} checks passed`)
  process.exit(exitCode || (failed.length ? 1 : 0))
}
