import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, within } from '@testing-library/react'
import App from '../App'
import { queryClient } from '../lib/queryClient'
import { tokenStore } from '../services/api'
import { authRoutes, installFetch, requestsFor } from '../test/mockApi'
import type { MockRoutes } from '../test/mockApi'

const OPEN_INCIDENT = {
  id: 10,
  ticketNumber: 'INC-20261213-0001',
  title: 'Printer offline on floor 3',
  description: 'The third-floor printer is unreachable.',
  status: 'OPEN',
  priority: 'MEDIUM',
  categoryId: 1,
  categoryName: 'Hardware',
  reporterId: 42,
  reporterName: 'Eve Employee',
  assigneeId: null,
  assigneeName: null,
  slaPolicyId: 3,
  slaResolutionMinutes: 1440,
  originalSlaDeadline: '2027-01-01T10:00:00Z',
  slaDeadline: '2027-01-01T10:00:00Z',
  resolvedAt: null,
  closedAt: null,
  createdAt: '2026-12-13T08:00:00Z',
  updatedAt: '2026-12-13T08:00:00Z',
  version: 3,
}

const IN_PROGRESS = {
  ...OPEN_INCIDENT,
  status: 'IN_PROGRESS',
  assigneeId: 7,
  assigneeName: 'Erik Engineer',
  version: 5,
}

const ADMIN = {
  id: 1,
  email: 'admin@opssphere.local',
  firstName: 'Ada',
  lastName: 'Admin',
  enabled: true,
  roles: ['ADMIN'],
  lastLoginAt: null,
}

const ENGINEER = {
  id: 7,
  email: 'engineer1@opssphere.local',
  firstName: 'Erik',
  lastName: 'Engineer',
  enabled: true,
  roles: ['ENGINEER'],
  lastLoginAt: null,
}

const EMPLOYEE = {
  id: 42,
  email: 'employee1@opssphere.local',
  firstName: 'Eve',
  lastName: 'Employee',
  enabled: true,
  roles: ['EMPLOYEE'],
  lastLoginAt: null,
}

function routesFor(user: object, incident: object, overrides: MockRoutes = {}): MockRoutes {
  return {
    ...authRoutes({ 'GET /api/auth/me': { body: user } }),
    'GET /api/incidents/INC-20261213-0001': { body: incident },
    'GET /api/incidents/INC-20261213-0001/comments': { body: [] },
    'GET /api/incidents/INC-20261213-0001/history': { body: [] },
    'GET /api/categories': { body: [{ id: 1, name: 'Hardware', description: null }] },
    'GET /api/admin/users': {
      body: {
        content: [
          { id: 7, email: 'engineer1@x.io', firstName: 'Erik', lastName: 'Engineer', enabled: true, roles: ['ENGINEER'], lastLoginAt: null, createdAt: '2026-01-01T00:00:00Z' },
        ],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
      },
    },
    ...overrides,
  }
}

function renderDetail(user: object, incident: object, overrides: MockRoutes = {}) {
  const fn = installFetch(routesFor(user, incident, overrides))
  window.history.replaceState({}, '', '/incidents/INC-20261213-0001')
  render(<App />)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('IncidentDetailPage actions', () => {
  it('lets an administrator assign an OPEN incident (T1)', async () => {
    const fn = renderDetail(ADMIN, OPEN_INCIDENT)

    await screen.findByText('Printer offline on floor 3')
    fireEvent.click(screen.getByRole('button', { name: 'Assign' }))

    const dialog = await screen.findByRole('dialog')
    const assigneeField = await within(dialog).findByLabelText('Assignee')
    fireEvent.change(assigneeField, { target: { value: '7' } })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Assign' }))

    await vi.waitFor(() => {
      expect(requestsFor(fn, 'PUT /api/incidents/INC-20261213-0001/assignee').length).toBe(1)
    })
    const call = requestsFor(fn, 'PUT /api/incidents/INC-20261213-0001/assignee')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({ assigneeId: 7, expectedVersion: 3 })
  })

  it('hides assignment from the employee reporter', async () => {
    renderDetail(EMPLOYEE, OPEN_INCIDENT)

    await screen.findByText('Printer offline on floor 3')
    expect(screen.queryByRole('button', { name: 'Assign' })).not.toBeInTheDocument()
    // Reporter can still edit an open incident.
    expect(screen.getByRole('link', { name: /edit/i })).toBeInTheDocument()
  })

  it('requires a resolution note before resolving (T4)', async () => {
    const fn = renderDetail(ENGINEER, IN_PROGRESS)

    await screen.findByText('Printer offline on floor 3')
    fireEvent.click(screen.getByRole('button', { name: 'Resolve' }))

    const dialog = await screen.findByRole('dialog')
    fireEvent.click(within(dialog).getByRole('button', { name: 'Resolve' }))
    expect(await screen.findByText('A resolution note is required.')).toBeInTheDocument()
    expect(requestsFor(fn, 'POST /api/incidents/INC-20261213-0001/transition')).toHaveLength(0)

    fireEvent.change(within(dialog).getByLabelText(/resolution note/i), {
      target: { value: 'Replaced the toner and rebooted the print spooler.' },
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Resolve' }))

    await vi.waitFor(() => {
      expect(requestsFor(fn, 'POST /api/incidents/INC-20261213-0001/transition').length).toBe(1)
    })
    const call = requestsFor(fn, 'POST /api/incidents/INC-20261213-0001/transition')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({
      to: 'RESOLVED',
      resolutionNote: 'Replaced the toner and rebooted the print spooler.',
      expectedVersion: 5,
    })
  })

  it('shows no lifecycle buttons to a non-assignee engineer', async () => {
    const OTHER_ENGINEER = { ...ENGINEER, id: 99, email: 'other@x.io' }
    renderDetail(OTHER_ENGINEER, IN_PROGRESS)

    await screen.findByText('Printer offline on floor 3')
    expect(screen.queryByRole('button', { name: 'Resolve' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Start work' })).not.toBeInTheDocument()
  })

  it('handles optimistic-lock conflicts with a refresh', async () => {
    let detailCalls = 0
    const fn = renderDetail(
      ENGINEER,
      IN_PROGRESS,
      {
        'POST /api/incidents/INC-20261213-0001/transition': {
          status: 409,
          body: { code: 'CONFLICT', message: 'Incident was modified by another request' },
        },
      },
    )
    // Count detail refetches triggered by the conflict recovery.
    const originalDetail = requestsFor(fn, 'GET /api/incidents/INC-20261213-0001')
    detailCalls = originalDetail.length

    await screen.findByText('Printer offline on floor 3')
    fireEvent.click(screen.getByRole('button', { name: 'Resolve' }))
    const dialog = await screen.findByRole('dialog')
    fireEvent.change(within(dialog).getByLabelText(/resolution note/i), {
      target: { value: 'Fixed it' },
    })
    fireEvent.click(within(dialog).getByRole('button', { name: 'Resolve' }))

    expect(await screen.findByText(/Someone else updated this incident/)).toBeInTheDocument()
    await vi.waitFor(() => {
      const detail = requestsFor(fn, 'GET /api/incidents/INC-20261213-0001')
      expect(detail.length).toBeGreaterThan(detailCalls)
    })
  })
})
