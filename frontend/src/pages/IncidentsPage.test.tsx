import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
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

const ROW = {
  id: 11,
  ticketNumber: 'INC-20261212-0001',
  title: 'Printer offline on floor 3',
  status: 'OPEN',
  priority: 'MEDIUM',
  categoryId: 1,
  categoryName: 'Hardware',
  reporterId: 42,
  reporterName: 'Eve Employee',
  assigneeId: null,
  assigneeName: null,
  slaDeadline: '2027-01-01T10:00:00Z',
  originalSlaDeadline: '2027-01-01T10:00:00Z',
  createdAt: '2026-12-12T10:00:00Z',
  updatedAt: '2026-12-12T10:00:00Z',
  version: 0,
}

const LIST = {
  content: [ROW, { ...ROW, id: 12, ticketNumber: 'INC-20261212-0002', title: 'VPN unreachable' }],
  page: 0,
  size: 20,
  totalElements: 2,
  totalPages: 1,
}

const CATEGORIES = [{ id: 1, name: 'Hardware', description: null }]

function renderList(overrides: MockRoutes = {}) {
  const fn = installFetch({
    ...authRoutes({ 'GET /api/auth/me': { body: ADMIN } }),
    'GET /api/incidents': { body: LIST },
    'GET /api/categories': { body: CATEGORIES },
    ...overrides,
  })
  window.history.replaceState({}, '', '/incidents')
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('IncidentsPage', () => {
  it('renders incidents with server pagination metadata', async () => {
    renderList()
    render(<App />)

    expect(await screen.findByText('INC-20261212-0001')).toBeInTheDocument()
    expect(screen.getByText('VPN unreachable')).toBeInTheDocument()
    expect(screen.getByText(/Showing/)).toBeInTheDocument()
    expect(screen.getByText(/2 in your scope/)).toBeInTheDocument()
  })

  it('sends the selected status filter to the server', async () => {
    const fn = renderList()
    render(<App />)

    await screen.findByText('INC-20261212-0001')
    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'OPEN' } })

    const calls = await vi.waitFor(() => {
      const all = requestsFor(fn, 'GET /api/incidents')
      const withStatus = all.filter(
        (c) => new URL(String(c[0]), 'http://localhost').searchParams.get('status') === 'OPEN',
      )
      expect(withStatus.length).toBeGreaterThan(0)
      return all
    })
    const last = calls[calls.length - 1]
    const url = new URL(String(last[0]), 'http://localhost')
    expect(url.searchParams.get('status')).toBe('OPEN')
    expect(url.searchParams.get('page')).toBe('0') // filters reset pagination to page 1
  })

  it('clears all filters from one control', async () => {
    renderList()
    render(<App />)

    await screen.findByText('INC-20261212-0001')
    fireEvent.change(screen.getByLabelText('Status'), { target: { value: 'OPEN' } })
    const clear = await screen.findByRole('button', { name: /clear filters/i })
    fireEvent.click(clear)

    // Clearing returns to the unfiltered URL; the original unfiltered query
    // result is still fresh in the cache (staleTime), so assert on the URL
    // rather than expecting another network round-trip.
    await vi.waitFor(() => {
      expect(window.location.search).not.toContain('status=')
      expect(window.location.search).not.toContain('page=')
    })
    expect(screen.queryByRole('button', { name: /clear filters/i })).not.toBeInTheDocument()
  })

  it('shows the empty state when nothing matches', async () => {
    renderList({
      'GET /api/incidents': {
        body: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 },
      },
    })
    render(<App />)

    expect(await screen.findByText('No incidents yet')).toBeInTheDocument()
  })
})
