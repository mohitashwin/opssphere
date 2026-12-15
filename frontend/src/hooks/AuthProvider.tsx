import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import { refreshSessionWithStatus, SESSION_EXPIRED_EVENT } from '../services/api'
import { fetchMe, loginRequest, logoutRequest } from '../services/auth'
import type { MeResponse } from '../types/api'
import { AuthContext, type AuthContextValue, type AuthStatus } from './useAuth'

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<MeResponse | null>(null)
  const [status, setStatus] = useState<AuthStatus>('loading')

  // Session restoration: the refresh cookie (HttpOnly) mints a fresh access
  // token on boot; without one we simply end up anonymous.
  //
  // Phase 7: transient network/server failures during refresh are retried
  // once after a short delay instead of dropping straight to the login
  // screen; only a definitive rejection (no token) leaves the user anon.
  useEffect(() => {
    let cancelled = false
    let retryTimer: ReturnType<typeof setTimeout> | undefined

    const restore = async (isRetry: boolean) => {
      const { token, networkError } = await refreshSessionWithStatus()
      if (cancelled) return
      if (!token) {
        if (networkError && !isRetry) {
          retryTimer = setTimeout(() => void restore(true), 1_500)
        } else {
          setStatus('anon')
        }
        return
      }
      try {
        const me = await fetchMe()
        if (cancelled) return
        setUser(me)
        setStatus('authed')
      } catch {
        if (!cancelled) setStatus('anon')
      }
    }

    void restore(false)
    return () => {
      cancelled = true
      if (retryTimer) clearTimeout(retryTimer)
    }
  }, [])

  // Global session expiry: any request that ends in 401 after a failed
  // refresh dispatches this event (see services/api.ts).
  useEffect(() => {
    const onExpired = () => {
      setUser(null)
      setStatus('anon')
    }
    window.addEventListener(SESSION_EXPIRED_EVENT, onExpired)
    return () => window.removeEventListener(SESSION_EXPIRED_EVENT, onExpired)
  }, [])

  const login = useCallback(async (email: string, password: string) => {
    await loginRequest(email, password)
    const me = await fetchMe()
    setUser(me)
    setStatus('authed')
  }, [])

  const logout = useCallback(async () => {
    await logoutRequest()
    setUser(null)
    setStatus('anon')
  }, [])

  const value = useMemo<AuthContextValue>(
    () => ({ user, status, login, logout }),
    [user, status, login, logout],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}
