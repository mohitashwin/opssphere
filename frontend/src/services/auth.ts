import { apiFetch, clearSession, tokenStore } from './api'
import type { AuthResponse, MeResponse } from '../types/api'

export async function loginRequest(email: string, password: string): Promise<AuthResponse> {
  const res = await apiFetch<AuthResponse>(
    '/api/auth/login',
    {
      method: 'POST',
      body: JSON.stringify({ email, password }),
    },
    { refreshOn401: false },
  )
  tokenStore.access = res.accessToken
  return res
}

export function fetchMe(): Promise<MeResponse> {
  return apiFetch<MeResponse>('/api/auth/me')
}

export async function logoutRequest(): Promise<void> {
  try {
    await apiFetch<void>(
      '/api/auth/logout',
      { method: 'POST', headers: { 'X-Requested-With': 'XMLHttpRequest' } },
      { refreshOn401: false },
    )
  } finally {
    clearSession()
  }
}
