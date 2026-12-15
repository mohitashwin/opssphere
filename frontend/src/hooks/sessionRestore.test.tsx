import { afterEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { AuthProvider } from './AuthProvider'
import { useAuth } from './useAuth'
import { tokenStore } from '../services/api'

const USER = {
  id: 42,
  email: 'employee1@opssphere.local',
  firstName: 'Eve',
  lastName: 'Employee',
  enabled: true,
  roles: ['EMPLOYEE'],
  lastLoginAt: null,
}

function Probe() {
  const { status } = useAuth()
  return <div>status:{status}</div>
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
  tokenStore.access = null
})

describe('session restoration', () => {
  it('retries once after a transient network failure instead of logging out', async () => {
    let refreshCalls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/api/auth/refresh')) {
          refreshCalls++
          if (refreshCalls === 1) throw new TypeError('Failed to fetch')
          return json({ accessToken: 'restored-token', expiresIn: 900 })
        }
        if (url.includes('/api/auth/me')) return json(USER)
        return json({ code: 'NOT_FOUND', message: 'no mock' }, 404)
      }),
    )

    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    )

    // First refresh failed as a network error: still restoring, not anon.
    expect(screen.getByText('status:loading')).toBeInTheDocument()
    expect(await screen.findByText('status:authed', {}, { timeout: 5_000 })).toBeInTheDocument()
    expect(refreshCalls).toBe(2)
  }, 10_000)

  it('ends anonymous only when the retry also fails', async () => {
    let refreshCalls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/api/auth/refresh')) {
          refreshCalls++
          throw new TypeError('Failed to fetch')
        }
        return json({ code: 'NOT_FOUND', message: 'no mock' }, 404)
      }),
    )

    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    )

    expect(await screen.findByText('status:anon', {}, { timeout: 5_000 })).toBeInTheDocument()
    expect(refreshCalls).toBe(2)
  }, 10_000)

  it('ends anonymous on a definitive 401 without retrying', async () => {
    let refreshCalls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input)
        if (url.includes('/api/auth/refresh')) {
          refreshCalls++
          return json({ code: 'INVALID_TOKEN', message: 'no session' }, 401)
        }
        return json({ code: 'NOT_FOUND', message: 'no mock' }, 404)
      }),
    )

    render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    )

    expect(await screen.findByText('status:anon', {}, { timeout: 5_000 })).toBeInTheDocument()
    expect(refreshCalls).toBe(1)
  }, 10_000)
})
