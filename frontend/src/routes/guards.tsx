import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { hasRole, useAuth } from '../hooks/useAuth'
import { Spinner } from '../components/ui/States'

/** Blocks the app until session restoration finishes; redirects anon → /login. */
export function RequireAuth({ children }: { children: ReactNode }) {
  const { status } = useAuth()
  const location = useLocation()

  if (status === 'loading') {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50 dark:bg-slate-950">
        <Spinner label="Restoring session" />
      </div>
    )
  }
  if (status === 'anon') {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  }
  return <>{children}</>
}

/** Role gate — the backend remains the authorization authority. */
export function RequireRole({ roles, children }: { roles: string[]; children: ReactNode }) {
  const { user, status } = useAuth()
  if (status === 'loading') return null
  if (!hasRole(user, ...roles)) {
    return <Navigate to="/" replace />
  }
  return <>{children}</>
}

/** Sends already-authenticated visitors away from /login. */
export function RedirectIfAuthed({ children }: { children: ReactNode }) {
  const { status } = useAuth()
  if (status === 'authed') return <Navigate to="/" replace />
  if (status === 'loading') {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50 dark:bg-slate-950">
        <Spinner label="Restoring session" />
      </div>
    )
  }
  return <>{children}</>
}
