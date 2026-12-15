import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import App from '../App'
import { queryClient } from '../lib/queryClient'
import { tokenStore } from '../services/api'
import { authRoutes, installFetch, requestsFor } from '../test/mockApi'
import type { MockRoutes } from '../test/mockApi'

const ADMIN = {
  id: 1,
  email: 'admin@opssphere.local',
  firstName: 'Ada',
  lastName: 'Admin',
  enabled: true,
  roles: ['ADMIN'],
  lastLoginAt: null,
}

const EMPTY_PAGE = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }

const SUMMARY = {
  total: 10,
  open: 3,
  resolvedStatus: 4,
  openCritical: 1,
  resolvedInWindow: 4,
  slaOnTime: 3,
  slaCompliancePercent: 75,
  breachedCount: 2,
  avgResolutionMinutes: 90,
  byStatus: [
    { key: 'OPEN', count: 3 },
    { key: 'ASSIGNED', count: 1 },
    { key: 'IN_PROGRESS', count: 2 },
    { key: 'RESOLVED', count: 3 },
    { key: 'CLOSED', count: 1 },
  ],
  byPriority: [
    { key: 'CRITICAL', count: 2 },
    { key: 'HIGH', count: 3 },
    { key: 'MEDIUM', count: 3 },
    { key: 'LOW', count: 2 },
  ],
  byCategory: [{ id: 1, name: 'Network', count: 5 }],
}

const DEADLINE = {
  id: 9,
  ticketNumber: 'INC-20261214-0009',
  title: 'VPN down',
  priority: 'HIGH',
  status: 'ASSIGNED',
  assigneeName: 'Erik Engineer',
  slaDeadline: '2026-12-14T15:00:00Z',
  minutesRemaining: 120,
}

const BREACH = {
  breachId: 1,
  cycle: 0,
  breachKind: 'OVERDUE_ACTIVE',
  detectedAt: '2026-12-14T09:00:00Z',
  deadlineAt: '2026-12-14T08:00:00Z',
  incidentId: 8,
  ticketNumber: 'INC-20261214-0008',
  title: 'Printer offline',
  priority: 'MEDIUM',
  status: 'OPEN',
}

const WORKLOAD = [
  { userId: 7, name: 'Erik Engineer', email: 'engineer1@opssphere.local', openCount: 3, resolvedCount: 5, breachedCount: 1 },
]

function dashboardRoutes(extra: MockRoutes = {}): MockRoutes {
  return {
    ...authRoutes({ 'GET /api/auth/me': { body: ADMIN } }),
    'GET /api/incidents': { body: EMPTY_PAGE },
    'GET /api/analytics/summary': { body: SUMMARY },
    'GET /api/analytics/trends': {
      body: {
        created: [
          { day: '2026-12-01', count: 2 },
          { day: '2026-12-02', count: 1 },
        ],
        resolved: [{ day: '2026-12-02', count: 1 }],
      },
    },
    'GET /api/analytics/deadlines': { body: { overdue: [], upcoming: [DEADLINE] } },
    'GET /api/analytics/breached': { body: [BREACH] },
    'GET /api/analytics/workload': { body: WORKLOAD },
    ...extra,
  }
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('DashboardPage (Phase 6 analytics)', () => {
  it('renders KPI tiles from the summary aggregate', async () => {
    installFetch(dashboardRoutes())
    window.history.replaceState({}, '', '/')
    render(<App />)

    expect(await screen.findByText('Welcome back, Ada')).toBeInTheDocument()
    expect(await screen.findByText('10')).toBeInTheDocument() // Total
    // SLA compliance renders as value + nested % span; the donut center
    // overlay shows the same figure, so allow both matches.
    expect(
      screen.getAllByText((_, el) => el?.textContent === '75%').length,
    ).toBeGreaterThanOrEqual(1)
    expect(screen.getByText('3/4 on time · avg 90m')).toBeInTheDocument()
    expect(screen.getAllByText('2').length).toBeGreaterThanOrEqual(1) // Breached tile (axis ticks may repeat it)
    expect(screen.getByText('1 critical')).toBeInTheDocument() // Open hint
    expect(screen.getByText('Network')).toBeInTheDocument() // Top category
  })

  it('requests aggregates with the default 30-day range', async () => {
    const fn = installFetch(dashboardRoutes())
    window.history.replaceState({}, '', '/')
    render(<App />)

    await screen.findByText('Welcome back, Ada')
    const summaryCalls = requestsFor(fn, 'GET /api/analytics/summary')
    expect(summaryCalls.length).toBeGreaterThan(0)
    const url = String(summaryCalls[0][0])
    expect(url).toContain('from=')
    expect(url).toContain('to=')
  })

  it('renders the chart panels', async () => {
    installFetch(dashboardRoutes())
    window.history.replaceState({}, '', '/')
    render(<App />)

    expect(await screen.findByText('Created vs resolved')).toBeInTheDocument()
    // Appears as both the KPI tile label and the chart card title.
    expect((await screen.findAllByText('SLA compliance')).length).toBeGreaterThanOrEqual(1)
    expect(await screen.findByText('Priority distribution')).toBeInTheDocument()
    expect(await screen.findByText('Status distribution')).toBeInTheDocument()
    expect(await screen.findByText('Top categories')).toBeInTheDocument()
  })

  it('shows deadlines, breaches and the admin workload table', async () => {
    installFetch(dashboardRoutes())
    window.history.replaceState({}, '', '/')
    render(<App />)

    expect(await screen.findByText('INC-20261214-0009')).toBeInTheDocument()
    expect(await screen.findByText(/printer offline/i)).toBeInTheDocument()
    expect(await screen.findByText('Overdue')).toBeInTheDocument()
    expect(await screen.findByText('Erik Engineer')).toBeInTheDocument()
    expect(await screen.findByText('Engineer workload')).toBeInTheDocument()
  })

  it('renders the empty-state when the range has no incidents', async () => {
    installFetch(
      dashboardRoutes({
        'GET /api/analytics/trends': { body: { created: [], resolved: [] } },
        'GET /api/analytics/breached': { body: [] },
        'GET /api/analytics/deadlines': { body: { overdue: [], upcoming: [] } },
      }),
    )
    window.history.replaceState({}, '', '/')
    render(<App />)

    expect(
      await screen.findByText('No incidents created in this range.'),
    ).toBeInTheDocument()
    expect(await screen.findByText(/No SLA breaches in this range/)).toBeInTheDocument()
    expect(await screen.findByText('Nothing due in the next 24 hours.')).toBeInTheDocument()
  })
})
