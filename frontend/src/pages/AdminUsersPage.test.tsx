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

const USER = {
  id: 7,
  email: 'engineer1@opssphere.local',
  firstName: 'Erik',
  lastName: 'Engineer',
  enabled: true,
  roles: ['ENGINEER'],
  lastLoginAt: null,
  createdAt: '2026-12-01T00:00:00Z',
}

const LIST = { content: [USER], page: 0, size: 20, totalElements: 1, totalPages: 1 }

function renderAdmin(overrides: MockRoutes = {}) {
  const fn = installFetch({
    ...authRoutes({ 'GET /api/auth/me': { body: ADMIN } }),
    'GET /api/admin/users': { body: LIST },
    ...overrides,
  })
  window.history.replaceState({}, '', '/admin/users')
  render(<App />)
  return fn
}

function fillCreateForm() {
  fireEvent.change(screen.getByLabelText(/first name/i), { target: { value: 'New' } })
  fireEvent.change(screen.getByLabelText(/last name/i), { target: { value: 'Person' } })
  fireEvent.change(screen.getByLabelText(/^email/i), { target: { value: 'new@opssphere.local' } })
  fireEvent.change(screen.getByLabelText(/temporary password/i), {
    target: { value: 'Str0ngPass!' },
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
  queryClient.clear()
  tokenStore.access = null
  window.history.replaceState({}, '', '/')
})

describe('AdminUsersPage', () => {
  it('lists users with roles and status', async () => {
    renderAdmin()

    expect(await screen.findByText('engineer1@opssphere.local')).toBeInTheDocument()
    expect(screen.getByText('ENGINEER')).toBeInTheDocument()
    expect(screen.getByText('Enabled')).toBeInTheDocument()
  })

  it('creates a user with selected roles', async () => {
    const fn = renderAdmin({
      'POST /api/admin/users': { status: 201, body: { ...USER, id: 55, email: 'new@opssphere.local' } },
    })

    fireEvent.click(await screen.findByRole('button', { name: /new user/i }))
    const dialog = await screen.findByRole('dialog')
    fillCreateForm()
    // Pick ENGINEER as an additional role.
    fireEvent.click(within(dialog).getByRole('checkbox', { name: 'ENGINEER' }))
    fireEvent.click(within(dialog).getByRole('button', { name: /create user/i }))

    await waitFor(() => {
      expect(requestsFor(fn, 'POST /api/admin/users').length).toBe(1)
    })
    const call = requestsFor(fn, 'POST /api/admin/users')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({
      email: 'new@opssphere.local',
      firstName: 'New',
      lastName: 'Person',
      password: 'Str0ngPass!',
      roles: ['EMPLOYEE', 'ENGINEER'],
    })
  })

  it('shows the duplicate-email error from the server', async () => {
    renderAdmin({
      'POST /api/admin/users': {
        status: 409,
        body: { code: 'DUPLICATE_EMAIL', message: 'A user with this email already exists' },
      },
    })

    fireEvent.click(await screen.findByRole('button', { name: /new user/i }))
    const dialog = await screen.findByRole('dialog')
    fillCreateForm()
    fireEvent.click(within(dialog).getByRole('button', { name: /create user/i }))

    expect(
      await screen.findByText('A user with this email already exists.'),
    ).toBeInTheDocument()
  })

  it('requires confirmation before disabling an account', async () => {
    const fn = renderAdmin({
      'PATCH /api/admin/users/7/enabled': { body: { ...USER, enabled: false } },
    })

    fireEvent.click(await screen.findByRole('button', { name: 'Disable' }))
    const confirm = await screen.findByRole('dialog')
    expect(within(confirm).getByText(/Disable engineer1@opssphere\.local/)).toBeInTheDocument()
    expect(requestsFor(fn, 'PATCH /api/admin/users/7/enabled')).toHaveLength(0)

    fireEvent.click(within(confirm).getByRole('button', { name: 'Disable' }))
    await waitFor(() => {
      expect(requestsFor(fn, 'PATCH /api/admin/users/7/enabled').length).toBe(1)
    })
    const call = requestsFor(fn, 'PATCH /api/admin/users/7/enabled')[0]
    expect(JSON.parse(String(call[1]?.body))).toEqual({ enabled: false })
  })
})
