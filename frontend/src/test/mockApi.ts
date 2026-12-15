// Minimal fetch router for API tests — no extra mocking libraries.

import { vi } from 'vitest'

export interface MockRoute {
  /** Fixed value or a function for sequenced responses (e.g. fail-then-succeed). */
  status?: number | (() => number)
  body?: unknown | (() => unknown)
}

export type MockRoutes = Record<string, MockRoute>

/**
 * Install a global fetch mock. Keys are `"METHOD /path"` (query strings are
 * ignored when matching). Returns the mock so tests can assert call args.
 */
export function installFetch(routes: MockRoutes) {
  const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const raw = typeof input === 'string' ? input : input instanceof URL ? input.href : String(input)
    const url = new URL(raw, 'http://localhost')
    const method = (init?.method ?? 'GET').toUpperCase()
    const key = `${method} ${url.pathname}`
    const route = routes[key]
    if (!route) {
      return new Response(JSON.stringify({ code: 'NOT_FOUND', message: `No mock for ${key}` }), {
        status: 404,
        headers: { 'Content-Type': 'application/json' },
      })
    }
    const status = typeof route.status === 'function' ? route.status() : (route.status ?? 200)
    const body = typeof route.body === 'function' ? route.body() : (route.body ?? {})
    return new Response(JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json' },
    })
  })
  vi.stubGlobal('fetch', fn)
  return fn
}

/** Standard authenticated bootstrap: refresh succeeds, /me returns the user. */
export function authRoutes(overrides: MockRoutes = {}): MockRoutes {
  return {
    'POST /api/auth/refresh': { body: { accessToken: 'test-access-token', expiresIn: 900 } },
    'POST /api/auth/logout': { status: 204 },
    'GET /api/auth/me': {
      body: {
        id: 1,
        email: 'admin@opssphere.local',
        firstName: 'Ada',
        lastName: 'Admin',
        enabled: true,
        roles: ['ADMIN'],
        lastLoginAt: null,
      },
    },
    ...overrides,
  }
}

export function lastRequestBody(fn: ReturnType<typeof installFetch>): unknown {
  const call = fn.mock.calls[fn.mock.calls.length - 1]
  return call && call[1]?.body ? JSON.parse(String(call[1].body)) : undefined
}

export function requestsFor(fn: ReturnType<typeof installFetch>, methodAndPath: string) {
  return fn.mock.calls.filter((call) => {
    const raw = String(call[0])
    const url = new URL(raw, 'http://localhost')
    const method = (call[1]?.method ?? 'GET').toUpperCase()
    return `${method} ${url.pathname}` === methodAndPath
  })
}
