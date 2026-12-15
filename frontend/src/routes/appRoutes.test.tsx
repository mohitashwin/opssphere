import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import App from '../App'
import { queryClient } from '../lib/queryClient'
import { tokenStore } from '../services/api'
import { authRoutes, installFetch } from '../test/mockApi'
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

const EMPTY_PAGE = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }

function routesFor(user: object, overrides: MockRoutes = {}): MockRoutes {
  return {
    ...authRoutes({
      'GET /api/auth/me': { body: user },
    }),
    'GET /api/incidents': { body: EMPTY_PAGE },
    'GET /api/categories': { body: [] },
    'GET /api/admin/users': { body: EMPTY_PAGE },
    ...overrides,
  }
}

function renderAt(path: string) {
  window.history.replaceState({}, '', path)
  return render(<App />)
}

beforeEach(() => {
  queryClient.clear()
  tokenStore.access = null
})

afterEach(() => {
  vi.unstubAllGlobals()
  window.history.replaceState({}, '', '/')
})

describe('route guards', () => {
  it('redirects anonymous visitors to the login page', async () => {
    installFetch({
      'POST /api/auth/refresh': {
        status: 401,
        body: { code: 'INVALID_TOKEN', message: 'no session' },
      },
    })
    renderAt('/incidents')

    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument()
    expect(window.location.pathname).toBe('/login')
  })

  it('restores the session from the refresh cookie and renders the dashboard', async () => {
    installFetch(routesFor(EMPLOYEE))
    renderAt('/')

    expect(await screen.findByText('Welcome back, Eve')).toBeInTheDocument()
    expect(window.location.pathname).toBe('/')
  })

  it('sends already-authenticated visitors away from /login', async () => {
    installFetch(routesFor(EMPLOYEE))
    renderAt('/login')

    expect(await screen.findByText('Welcome back, Eve')).toBeInTheDocument()
    expect(window.location.pathname).toBe('/')
  })

  it('keeps employees out of the admin area', async () => {
    installFetch(routesFor(EMPLOYEE))
    renderAt('/admin/users')

    expect(await screen.findByText('Welcome back, Eve')).toBeInTheDocument()
    expect(screen.queryByText('User management')).not.toBeInTheDocument()
    expect(window.location.pathname).toBe('/')
  })
})

describe('role-based navigation', () => {
  it('hides the Users nav item from employees', async () => {
    installFetch(routesFor(EMPLOYEE))
    renderAt('/')

    await screen.findByText('Welcome back, Eve')
    expect(screen.queryByRole('link', { name: 'Users' })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Incidents' })).toBeInTheDocument()
  })

  it('shows the Users nav item to administrators', async () => {
    installFetch(
      routesFor({
        id: 1,
        email: 'admin@opssphere.local',
        firstName: 'Ada',
        lastName: 'Admin',
        enabled: true,
        roles: ['ADMIN'],
        lastLoginAt: null,
      }),
    )
    renderAt('/')

    await screen.findByText('Welcome back, Ada')
    expect(screen.getByRole('link', { name: 'Users' })).toBeInTheDocument()
  })

  it('renders the admin user management page for administrators', async () => {
    installFetch(
      routesFor(
        {
          id: 1,
          email: 'admin@opssphere.local',
          firstName: 'Ada',
          lastName: 'Admin',
          enabled: true,
          roles: ['ADMIN'],
          lastLoginAt: null,
        },
        {
          'GET /api/admin/users': {
            body: {
              content: [
                {
                  id: 7,
                  email: 'engineer1@opssphere.local',
                  firstName: 'Erik',
                  lastName: 'Engineer',
                  enabled: true,
                  roles: ['ENGINEER'],
                  lastLoginAt: null,
                  createdAt: '2026-12-01T00:00:00Z',
                },
              ],
              page: 0,
              size: 20,
              totalElements: 1,
              totalPages: 1,
            },
          },
        },
      ),
    )
    renderAt('/admin/users')

    expect(await screen.findByText('User management')).toBeInTheDocument()
    expect(await screen.findByText('engineer1@opssphere.local')).toBeInTheDocument()
  })
})
