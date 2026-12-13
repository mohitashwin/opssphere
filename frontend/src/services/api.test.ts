import { afterEach, describe, expect, it, vi } from 'vitest'
import { apiFetch, ApiError, refreshSession, tokenStore } from '../services/api'
import { installFetch, requestsFor } from '../test/mockApi'

afterEach(() => {
  vi.unstubAllGlobals()
  tokenStore.access = null
})

describe('api client refresh coordination', () => {
  it('performs a single refresh for concurrent 401s (single-flight)', async () => {
    tokenStore.access = 'stale-token'
    let protectedCalls = 0
    const fn = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(String(input), 'http://localhost')
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'POST' && url.pathname === '/api/auth/refresh') {
        return new Response(JSON.stringify({ accessToken: 'fresh-token', expiresIn: 900 }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      protectedCalls++
      const auth = new Headers(init?.headers).get('Authorization')
      if (auth === 'Bearer fresh-token') {
        return new Response(JSON.stringify({ ok: true, n: protectedCalls }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        })
      }
      return new Response(JSON.stringify({ code: 'INVALID_TOKEN', message: 'expired' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      })
    })
    vi.stubGlobal('fetch', fn)

    const [a, b] = await Promise.all([
      apiFetch<{ ok: boolean }>('/api/a'),
      apiFetch<{ ok: boolean }>('/api/b'),
    ])

    expect(a.ok).toBe(true)
    expect(b.ok).toBe(true)
    const refreshCalls = fn.mock.calls.filter(
      (c) => new URL(String(c[0]), 'http://localhost').pathname === '/api/auth/refresh',
    )
    expect(refreshCalls).toHaveLength(1)
  })

  it('clears the session and dispatches expiry when refresh fails', async () => {
    tokenStore.access = 'stale-token'
    const expired = vi.fn(() =>
      Promise.resolve(
        new Response(JSON.stringify({ code: 'INVALID_TOKEN', message: 'expired' }), {
          status: 401,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    )
    vi.stubGlobal('fetch', expired)
    const onExpired = vi.fn()
    window.addEventListener('opssphere:session-expired', onExpired)

    await expect(apiFetch('/api/anything')).rejects.toMatchObject({ status: 401 })
    expect(tokenStore.access).toBeNull()
    expect(onExpired).toHaveBeenCalledTimes(1)

    window.removeEventListener('opssphere:session-expired', onExpired)
  })

  it('maps fieldErrors from the backend error contract', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        Promise.resolve(
          new Response(
            JSON.stringify({
              code: 'VALIDATION_ERROR',
              message: 'Validation failed',
              fieldErrors: [{ field: 'title', message: 'is required' }],
            }),
            { status: 400, headers: { 'Content-Type': 'application/json' } },
          ),
        ),
      ),
    )

    const err = await apiFetch('/api/x').catch((e: ApiError) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).fieldError('title')).toBe('is required')
    expect((err as ApiError).code).toBe('VALIDATION_ERROR')
  })

  it('refreshSession returns null without a refresh cookie', async () => {
    const fn = installFetch({})
    const token = await refreshSession()
    expect(token).toBeNull()
    expect(requestsFor(fn, 'POST /api/auth/refresh')).toHaveLength(1)
  })
})
