import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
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

const POLICIES = [
  { id: 1, priority: 'CRITICAL', resolutionMinutes: 240, active: true, updatedAt: '2026-12-01T00:00:00Z' },
  { id: 2, priority: 'HIGH', resolutionMinutes: 480, active: true, updatedAt: '2026-12-01T00:00:00Z' },
  { id: 3, priority: 'MEDIUM', resolutionMinutes: 1440, active: true, updatedAt: '2026-12-01T00:00:00Z' },
  { id: 4, priority: 'LOW', resolutionMinutes: 4320, active: true, updatedAt: '2026-12-01T00:00:00Z' },
]

function renderSla(extra: MockRoutes = {}) {
  const fn = installFetch({
    ...authRoutes({ 'GET /api/auth/me': { body: ADMIN } }),
    'GET /api/incidents': {
      body: { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 },
    },
    'GET /api/sla-policies': { body: POLICIES },
    ...extra,
  })
  window.history.replaceState({}, '', '/admin/sla')
  render(<App />)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('AdminSlaPage', () => {
  it('lists all four policies with human-readable durations', async () => {
    renderSla()

    expect(await screen.findByRole('heading', { name: 'SLA policies' })).toBeInTheDocument()
    expect(await screen.findByText('Critical')).toBeInTheDocument()
    expect(screen.getByText('4 h')).toBeInTheDocument()
    expect(screen.getByText('8 h')).toBeInTheDocument()
    expect(screen.getByText('24 h')).toBeInTheDocument()
    expect(screen.getByText('72 h')).toBeInTheDocument()
    expect(screen.getByText(/FR-S6/)).toBeInTheDocument() // existing-deadlines notice
  })

  it('disables Save until the value actually changes', async () => {
    renderSla()

    const saveButtons = await screen.findAllByRole('button', { name: /save/i })
    expect(saveButtons).toHaveLength(4)
    expect(saveButtons.every((b) => (b as HTMLButtonElement).disabled)).toBe(true)

    const criticalInput = screen.getByLabelText('Resolution minutes for CRITICAL')
    fireEvent.change(criticalInput, { target: { value: '120' } })

    const row = criticalInput.closest('tr')
    expect(row).not.toBeNull()
    const save = within(row as HTMLElement).getByRole('button', { name: /save/i })
    expect((save as HTMLButtonElement).disabled).toBe(false)
    // The other rows stay disabled.
    const stillDisabled = screen
      .getAllByRole('button', { name: /save/i })
      .filter((b) => b !== save)
    expect(stillDisabled.every((b) => (b as HTMLButtonElement).disabled)).toBe(true)
  })

  it('rejects out-of-range values before calling the server', async () => {
    const fn = renderSla()

    const criticalInput = await screen.findByLabelText('Resolution minutes for CRITICAL')
    fireEvent.change(criticalInput, { target: { value: '0' } })

    expect(await screen.findByText('Enter 1–43200')).toBeInTheDocument()
    const row = criticalInput.closest('tr') as HTMLElement
    const save = within(row).getByRole('button', { name: /save/i })
    expect((save as HTMLButtonElement).disabled).toBe(true)
    expect(requestsFor(fn, 'PUT /api/admin/sla-policies/1')).toHaveLength(0)
  })

  it('saves the updated resolution minutes', async () => {
    const fn = renderSla({
      'PUT /api/admin/sla-policies/1': {
        body: { id: 1, priority: 'CRITICAL', resolutionMinutes: 120, active: true, updatedAt: '2026-12-14T10:00:00Z' },
      },
    })

    const criticalInput = await screen.findByLabelText('Resolution minutes for CRITICAL')
    fireEvent.change(criticalInput, { target: { value: '120' } })
    const row = criticalInput.closest('tr') as HTMLElement
    fireEvent.click(within(row).getByRole('button', { name: /save/i }))

    await waitFor(() => {
      expect(requestsFor(fn, 'PUT /api/admin/sla-policies/1').length).toBe(1)
    })
    const call = requestsFor(fn, 'PUT /api/admin/sla-policies/1')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({ resolutionMinutes: 120 })
    expect(
      await screen.findByText('SLA target for CRITICAL set to 2 h'),
    ).toBeInTheDocument()
  })
})
