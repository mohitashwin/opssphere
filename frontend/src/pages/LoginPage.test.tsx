import { afterEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen } from '@testing-library/react'
import { Route, Routes } from 'react-router-dom'
import { AuthProvider } from '../hooks/AuthProvider'
import { renderWithProviders } from '../test/renderWithProviders'
import { authRoutes, installFetch, requestsFor } from '../test/mockApi'
import { LoginPage } from './LoginPage'

function renderLogin() {
  return renderWithProviders(
    <AuthProvider>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/" element={<div>dashboard-home</div>} />
      </Routes>
    </AuthProvider>,
    { route: '/login' },
  )
}

function fillAndSubmit(email: string, password: string) {
  fireEvent.change(screen.getByLabelText(/email/i), { target: { value: email } })
  fireEvent.change(screen.getByLabelText(/password/i), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: /sign in/i }))
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('LoginPage', () => {
  it('shows an invalid-credentials message on 401', async () => {
    installFetch({
      ...authRoutes(),
      'POST /api/auth/login': {
        status: 401,
        body: { code: 'INVALID_CREDENTIALS', message: 'Invalid email or password' },
      },
    })
    renderLogin()

    fillAndSubmit('nobody@opssphere.local', 'wrong-password')

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password.')
    expect(screen.getByRole('button', { name: /sign in/i })).toBeEnabled()
  })

  it('shows the rate-limit message on 429', async () => {
    installFetch({
      ...authRoutes(),
      'POST /api/auth/login': {
        status: 429,
        body: { code: 'RATE_LIMITED', message: 'Too many attempts' },
      },
    })
    renderLogin()

    fillAndSubmit('admin@opssphere.local', 'DevPass!2026')

    expect(await screen.findByRole('alert')).toHaveTextContent(/Too many failed attempts/i)
  })

  it('signs in with valid credentials and navigates to the dashboard', async () => {
    const fn = installFetch({
      ...authRoutes(),
      'POST /api/auth/login': { body: { accessToken: 'tok', expiresIn: 900 } },
    })
    renderLogin()

    fillAndSubmit('admin@opssphere.local', 'DevPass!2026')

    expect(await screen.findByText('dashboard-home')).toBeInTheDocument()
    const loginCall = requestsFor(fn, 'POST /api/auth/login')[0]
    expect(JSON.parse(String(loginCall[1]?.body))).toEqual({
      email: 'admin@opssphere.local',
      password: 'DevPass!2026',
    })
  })

  it('prevents duplicate submissions while pending', async () => {
    const pending: { resolve: (() => void) | null } = { resolve: null }
    const fn = vi.fn(async (input: RequestInfo | URL) => {
      const url = new URL(String(input), 'http://localhost')
      if (url.pathname === '/api/auth/login') {
        await new Promise<void>((r) => {
          pending.resolve = r
        })
        return new Response(JSON.stringify({ accessToken: 'tok', expiresIn: 900 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      if (url.pathname === '/api/auth/me') {
        return new Response(
          JSON.stringify({
            id: 1,
            email: 'a@b.c',
            firstName: 'A',
            lastName: 'B',
            enabled: true,
            roles: ['ADMIN'],
            lastLoginAt: null,
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        )
      }
      return new Response(JSON.stringify({ code: 'X', message: 'x' }), { status: 401 })
    })
    vi.stubGlobal('fetch', fn)
    renderLogin()

    fillAndSubmit('admin@opssphere.local', 'DevPass!2026')
    // Second click while the first request is still in flight.
    fireEvent.click(screen.getByRole('button', { name: /signing in/i }))
    pending.resolve?.()

    await screen.findByText('dashboard-home')
    const loginCalls = fn.mock.calls.filter(
      (c) => new URL(String(c[0]), 'http://localhost').pathname === '/api/auth/login',
    )
    expect(loginCalls).toHaveLength(1)
  })
})
