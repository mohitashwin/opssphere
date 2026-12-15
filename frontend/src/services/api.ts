// Fetch wrapper: bearer token in memory, single-flight refresh on 401,
// typed ApiError with the backend error contract (ARCHITECTURE §7).

import type { ApiErrorBody, FieldError } from '../types/api'

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: FieldError[]

  constructor(status: number, code: string, message: string, fieldErrors: FieldError[] = []) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
  }

  fieldError(field: string): string | undefined {
    return this.fieldErrors.find((f) => f.field === field)?.message
  }
}

/** Access token lives in memory only — never localStorage/sessionStorage. */
export const tokenStore: { access: string | null } = { access: null }

// Phase 7: bounded requests — a hung connection fails the mutation/query
// instead of spinning forever. Network failures already surface as raw
// fetch errors; an abort looks the same to callers.
const REQUEST_TIMEOUT_MS = 15_000
const REFRESH_TIMEOUT_MS = 10_000

let refreshPromise: Promise<string | null> | null = null

/**
 * Phase 7: set when the last refresh failed because of a network/server
 * error (fetch threw) rather than a definitive rejection — lets session
 * restoration retry instead of dropping to the login screen.
 */
let lastRefreshNetworkError = false

export const SESSION_EXPIRED_EVENT = 'opssphere:session-expired'

async function refreshOnce(): Promise<string | null> {
  lastRefreshNetworkError = false
  try {
    const res = await fetch('/api/auth/refresh', {
      method: 'POST',
      headers: { 'X-Requested-With': 'XMLHttpRequest' },
      signal: AbortSignal.timeout(REFRESH_TIMEOUT_MS),
    })
    if (!res.ok) return null
    const data = (await res.json()) as { accessToken: string }
    tokenStore.access = data.accessToken
    return data.accessToken
  } catch {
    lastRefreshNetworkError = true
    return null
  }
}

/**
 * Single-flight: concurrent 401s share one refresh round-trip so the
 * rotating refresh cookie is never presented twice in parallel.
 */
export function refreshSession(): Promise<string | null> {
  if (!refreshPromise) {
    refreshPromise = refreshOnce().finally(() => {
      refreshPromise = null
    })
  }
  return refreshPromise
}

/** Refresh outcome plus whether a transient network failure was the reason. */
export async function refreshSessionWithStatus(): Promise<{
  token: string | null
  networkError: boolean
}> {
  const token = await refreshSession()
  return { token, networkError: token === null && lastRefreshNetworkError }
}

async function toApiError(res: Response): Promise<ApiError> {
  let body: Partial<ApiErrorBody> = {}
  try {
    body = (await res.json()) as Partial<ApiErrorBody>
  } catch {
    // non-JSON error body (e.g. proxy failure)
  }
  return new ApiError(
    res.status,
    body.code ?? 'ERROR',
    body.message ?? res.statusText ?? 'Request failed',
    body.fieldErrors ?? [],
  )
}

export interface ApiFetchOptions {
  /** Set false for login/refresh themselves (no token to refresh with). */
  refreshOn401?: boolean
}

export async function apiFetch<T>(
  path: string,
  init: RequestInit = {},
  options: ApiFetchOptions = {},
): Promise<T> {
  const doFetch = async (): Promise<Response> => {
    const headers = new Headers(init.headers)
    if (tokenStore.access) headers.set('Authorization', `Bearer ${tokenStore.access}`)
    if (init.body && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
    return fetch(path, {
      ...init,
      headers,
      signal: init.signal ?? AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
  }

  let res = await doFetch()

  if (res.status === 401 && options.refreshOn401 !== false) {
    const token = await refreshSession()
    if (token) {
      res = await doFetch()
    }
  }

  if (!res.ok) {
    const err = await toApiError(res)
    if (res.status === 401) {
      tokenStore.access = null
      window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT))
    }
    throw err
  }

  if (res.status === 204) return undefined as T
  return (await res.json()) as T
}

export function clearSession(): void {
  tokenStore.access = null
}
