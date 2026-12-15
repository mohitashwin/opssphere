import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, within } from '@testing-library/react'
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

const ENTRY = {
  id: 41,
  actorId: 1,
  actorEmail: 'admin@opssphere.local',
  action: 'INCIDENT_STATUS_CHANGED',
  entityType: 'INCIDENT',
  entityId: 9,
  details: 'ASSIGNED -> IN_PROGRESS',
  ipAddress: '127.0.0.1',
  createdAt: '2026-12-14T10:00:00Z',
}

const SYSTEM_ENTRY = {
  id: 42,
  actorId: null,
  actorEmail: null,
  action: 'SLA_BREACHED',
  entityType: 'INCIDENT',
  entityId: 8,
  details: 'deadline missed (cycle 0)',
  ipAddress: null,
  createdAt: '2026-12-14T09:00:00Z',
}

const LIST = {
  content: [ENTRY, SYSTEM_ENTRY],
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
}

function renderAudit(extra: MockRoutes = {}) {
  const fn = installFetch({
    ...authRoutes({ 'GET /api/auth/me': { body: ADMIN } }),
    'GET /api/admin/audit-logs': { body: LIST },
    ...extra,
  })
  window.history.replaceState({}, '', '/admin/audit')
  render(<App />)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('AdminAuditPage', () => {
  it('lists audit entries with actor, action, entity and details', async () => {
    renderAudit()

    expect(await screen.findByRole('heading', { name: 'Audit log' })).toBeInTheDocument()
    const table = await screen.findByRole('table')
    // Scoped to the table: the filter dropdown also contains these strings.
    expect(await within(table).findByText('INCIDENT_STATUS_CHANGED')).toBeInTheDocument()
    expect(await within(table).findByText('ASSIGNED -> IN_PROGRESS')).toBeInTheDocument()
    expect(within(table).getByText('admin@opssphere.local')).toBeInTheDocument()
    expect(await within(table).findByText('SLA_BREACHED')).toBeInTheDocument()
    expect(within(table).getByText('system')).toBeInTheDocument() // null actor
    expect(within(table).getByText(/#9/)).toBeInTheDocument()
    expect(screen.getByText(/2 entries · read-only/)).toBeInTheDocument()
  })

  it('sends the action filter to the server', async () => {
    const fn = renderAudit()

    await screen.findByRole('heading', { name: 'Audit log' })
    fireEvent.change(screen.getByLabelText('Action'), { target: { value: 'AUTH_LOGIN_FAILURE' } })

    await vi.waitFor(() => {
      const calls = requestsFor(fn, 'GET /api/admin/audit-logs')
      expect(calls.some((c) => String(c[0]).includes('action=AUTH_LOGIN_FAILURE'))).toBe(true)
    })
  })

  it('sends the free-text search after the debounce window', async () => {
    const fn = renderAudit()

    await screen.findByRole('heading', { name: 'Audit log' })
    fireEvent.change(screen.getByLabelText(/search audit log/i), { target: { value: 'breach' } })

    await vi.waitFor(
      () => {
        const calls = requestsFor(fn, 'GET /api/admin/audit-logs')
        expect(calls.some((c) => String(c[0]).includes('search=breach'))).toBe(true)
      },
      { timeout: 2000 },
    )
  })

  it('toggles sort order', async () => {
    const fn = renderAudit()

    await screen.findByRole('heading', { name: 'Audit log' })
    expect(screen.getByRole('button', { name: 'Newest first' })).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: 'Newest first' }))

    expect(await screen.findByRole('button', { name: 'Oldest first' })).toBeInTheDocument()
    await vi.waitFor(() => {
      const calls = requestsFor(fn, 'GET /api/admin/audit-logs')
      expect(calls.some((c) => String(c[0]).includes('sort=asc'))).toBe(true)
    })
  })

  it('shows the empty state when nothing matches the filters', async () => {
    renderAudit({
      'GET /api/admin/audit-logs': {
        body: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 },
      },
    })

    // No filters set yet → generic empty state.
    expect(await screen.findByText('No audit entries yet')).toBeInTheDocument()

    // With a search term the filtered empty state appears.
    fireEvent.change(screen.getByLabelText(/search audit log/i), { target: { value: 'zzz' } })
    expect(await screen.findByText('No entries match your filters')).toBeInTheDocument()
  })

  it('is read-only: exposes no create or edit controls', async () => {
    renderAudit()

    await screen.findByRole('heading', { name: 'Audit log' })
    expect(screen.queryByRole('button', { name: /new entry/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /delete/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /edit/i })).not.toBeInTheDocument()
  })
})
