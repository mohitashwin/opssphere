import { createContext, useContext } from 'react'
import { ApiError } from '../services/api'
import type { MeResponse } from '../types/api'

export type AuthStatus = 'loading' | 'authed' | 'anon'

export interface AuthContextValue {
  user: MeResponse | null
  status: AuthStatus
  login: (email: string, password: string) => Promise<void>
  logout: () => Promise<void>
}

export const AuthContext = createContext<AuthContextValue | null>(null)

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
