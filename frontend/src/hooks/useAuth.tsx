import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react'
import { ApiError, refreshSession, SESSION_EXPIRED_EVENT } from '../services/api'
import { fetchMe, loginRequest, logoutRequest } from '../services/auth'
import type { MeResponse } from '../types/api'

type AuthStatus = 'loading' | 'authed' | 'anon'

interface AuthContextValue {
  user: MeResponse | null
  status: AuthStatus
  login: (email: string, password: string) => Promise<void>
  logout: () => Promise<void>
}

const AuthContext = createContext<AuthContextValue | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<MeResponse | null>(null)
  const [status, setStatus] = useState<AuthStatus>('loading')

  // Session restoration: the refresh cookie (HttpOnly) mints a fresh access
  // token on boot; without one we simply end up anonymous.
  useEffect(() => {
    let cancelled = false
    void (async () => {
      const token = await refreshSession()
      if (cancelled) return
      if (!token) {
        setStatus('anon')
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
    })()
    return () => {
      cancelled = true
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

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used within AuthProvider')
  return ctx
}

export function hasRole(user: MeResponse | null, ...roles: string[]): boolean {
  if (!user) return false
  return roles.some((r) => user.roles.includes(r))
}

export function primaryRole(user: MeResponse | null): string {
  if (!user || user.roles.length === 0) return 'EMPLOYEE'
  if (user.roles.includes('ADMIN')) return 'ADMIN'
  if (user.roles.includes('ENGINEER')) return 'ENGINEER'
  return 'EMPLOYEE'
}

export function isApiError(e: unknown): e is ApiError {
  return e instanceof ApiError
}
