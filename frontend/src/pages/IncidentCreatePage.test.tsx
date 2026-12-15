import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import App from '../App'
import { queryClient } from '../lib/queryClient'
import { tokenStore } from '../services/api'
import { authRoutes, installFetch, requestsFor } from '../test/mockApi'
import type { MockRoutes } from '../test/mockApi'

const EMPLOYEE = {
  id: 42,
  email: 'employee1@opssphere.local',
  firstName: 'Eve',
  lastName: 'Employee',
  enabled: true,
  roles: ['EMPLOYEE'],
  lastLoginAt: null,
}

const CATEGORIES = [{ id: 1, name: 'Hardware', description: null }]

const CREATED = {
  id: 99,
  ticketNumber: 'INC-20261213-0007',
  title: 'Laptop will not boot',
  description: 'Blue screen on startup',
  status: 'OPEN',
  priority: 'HIGH',
  categoryId: 1,
  categoryName: 'Hardware',
  reporterId: 42,
  reporterName: 'Eve Employee',
  assigneeId: null,
  assigneeName: null,
  slaPolicyId: 2,
  slaResolutionMinutes: 480,
  originalSlaDeadline: '2027-01-01T10:00:00Z',
  slaDeadline: '2027-01-01T10:00:00Z',
  resolvedAt: null,
  closedAt: null,
  createdAt: '2026-12-13T10:00:00Z',
  updatedAt: '2026-12-13T10:00:00Z',
  version: 0,
}

function baseRoutes(overrides: MockRoutes = {}): MockRoutes {
  return {
    ...authRoutes({ 'GET /api/auth/me': { body: EMPLOYEE } }),
    'GET /api/categories': { body: CATEGORIES },
    'GET /api/incidents/INC-20261213-0007': { body: CREATED },
    'GET /api/incidents/INC-20261213-0007/comments': { body: [] },
    'GET /api/incidents/INC-20261213-0007/history': { body: [] },
    ...overrides,
  }
}

function renderCreate(overrides: MockRoutes = {}) {
  const fn = installFetch(baseRoutes(overrides))
  window.history.replaceState({}, '', '/incidents/new')
  return fn
}

function fillValidForm() {
  fireEvent.change(screen.getByLabelText(/title/i), { target: { value: 'Laptop will not boot' } })
  fireEvent.change(screen.getByLabelText(/description/i), {
    target: { value: 'Blue screen on startup' },
  })
  fireEvent.change(screen.getByLabelText(/category/i), { target: { value: '1' } })
  fireEvent.change(screen.getByLabelText(/priority/i), { target: { value: 'HIGH' } })
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('IncidentCreatePage', () => {
  it('validates required fields on the client before submitting', async () => {
    const fn = renderCreate()
    render(<App />)

    await screen.findByRole('heading', { name: /report an incident/i })
    const submit = await screen.findByRole('button', { name: /create incident/i })
    fireEvent.click(submit)

    expect(await screen.findByText('Title is required')).toBeInTheDocument()
    expect(screen.getByText('Description is required')).toBeInTheDocument()
    expect(screen.getByText('Priority is required')).toBeInTheDocument()
    expect(screen.getByText('Category is required')).toBeInTheDocument()
    expect(requestsFor(fn, 'POST /api/incidents')).toHaveLength(0)
  })

  it('creates an incident with the entered values', async () => {
    const fn = renderCreate({
      'POST /api/incidents': { status: 201, body: CREATED },
    })
    render(<App />)

    await screen.findByRole('heading', { name: /report an incident/i })
    await screen.findByLabelText(/title/i)
    fillValidForm()
    fireEvent.click(screen.getByRole('button', { name: /create incident/i }))

    expect(await screen.findByText(/Incident INC-20261213-0007 created/)).toBeInTheDocument()
    const call = requestsFor(fn, 'POST /api/incidents')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({
      title: 'Laptop will not boot',
      description: 'Blue screen on startup',
      priority: 'HIGH',
      categoryId: 1,
    })
  })

  it('displays backend field errors next to the fields', async () => {
    renderCreate({
      'POST /api/incidents': {
        status: 400,
        body: {
          code: 'VALIDATION_ERROR',
          message: 'Validation failed',
          fieldErrors: [{ field: 'title', message: 'must be at most 200 characters' }],
        },
      },
    })
    render(<App />)

    await screen.findByRole('heading', { name: /report an incident/i })
    await screen.findByLabelText(/title/i)
    fillValidForm()
    fireEvent.click(screen.getByRole('button', { name: /create incident/i }))

    expect(await screen.findByText('must be at most 200 characters')).toBeInTheDocument()
  })

  it('sends an Idempotency-Key that is stable per payload and changes on edits', async () => {
    let attempt = 0
    const fn = renderCreate({
      'POST /api/incidents': {
        status: () => {
          attempt++
          return attempt < 4 ? 500 : 201
        },
        body: () =>
          attempt < 4
            ? { code: 'INTERNAL_ERROR', message: 'temporary failure' }
            : CREATED,
      },
    })
    render(<App />)

    await screen.findByRole('heading', { name: /report an incident/i })
    await screen.findByLabelText(/title/i)
    fillValidForm()

    const submit = () => fireEvent.click(screen.getByRole('button', { name: /create incident/i }))
    const keyOf = (i: number) => {
      const call = requestsFor(fn, 'POST /api/incidents')[i]
      return String(new Headers(call[1]?.headers).get('Idempotency-Key'))
    }

    submit() // attempt 1: fails (toast + inline server error both show the message)
    expect((await screen.findAllByText(/temporary failure/i)).length).toBeGreaterThan(0)

    submit() // attempt 2: same payload, same key
    await waitFor(() => expect(requestsFor(fn, 'POST /api/incidents')).toHaveLength(2))

    fireEvent.change(screen.getByLabelText(/title/i), { target: { value: 'Laptop will not boot (edited)' } })
    submit() // attempt 3: payload changed, new key
    await waitFor(() => expect(requestsFor(fn, 'POST /api/incidents')).toHaveLength(3))

    submit() // attempt 4: edited payload retried, stable key again
    await screen.findByText(/Incident INC-20261213-0007 created/)

    const keys = [keyOf(0), keyOf(1), keyOf(2), keyOf(3)]
    expect(keys[0]).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
    expect(keys[1]).toBe(keys[0])
    expect(keys[2]).not.toBe(keys[0])
    expect(keys[3]).toBe(keys[2])
  }, 15_000)
})
