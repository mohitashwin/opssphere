import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import App, { queryClient } from '../App'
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
})
