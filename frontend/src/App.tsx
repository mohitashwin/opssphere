import { lazy, Suspense } from 'react'
import { BrowserRouter, Link, Route, Routes } from 'react-router-dom'
import { QueryClientProvider } from '@tanstack/react-query'
import { queryClient } from './lib/queryClient'
import { AuthProvider } from './hooks/AuthProvider'
import { ThemeProvider } from './hooks/ThemeProvider'
import { ToastProvider } from './hooks/ToastProvider'
import { AppShell } from './components/layout/AppShell'
import { RedirectIfAuthed, RequireAuth, RequireRole } from './routes/guards'
import { Spinner } from './components/ui/States'

// Route-level code splitting (Phase 7): keeps Recharts and the rest of the
// page graph out of the initial bundle. Guards/providers stay eager.
const LoginPage = lazy(() => import('./pages/LoginPage').then((m) => ({ default: m.LoginPage })))
const DashboardPage = lazy(() => import('./pages/DashboardPage').then((m) => ({ default: m.DashboardPage })))
const IncidentsPage = lazy(() => import('./pages/IncidentsPage').then((m) => ({ default: m.IncidentsPage })))
const IncidentCreatePage = lazy(() => import('./pages/IncidentCreatePage').then((m) => ({ default: m.IncidentCreatePage })))
const IncidentDetailPage = lazy(() => import('./pages/IncidentDetailPage').then((m) => ({ default: m.IncidentDetailPage })))
const IncidentEditPage = lazy(() => import('./pages/IncidentEditPage').then((m) => ({ default: m.IncidentEditPage })))
const AdminUsersPage = lazy(() => import('./pages/AdminUsersPage').then((m) => ({ default: m.AdminUsersPage })))
const AdminAuditPage = lazy(() => import('./pages/AdminAuditPage').then((m) => ({ default: m.AdminAuditPage })))
const AdminSlaPage = lazy(() => import('./pages/AdminSlaPage').then((m) => ({ default: m.AdminSlaPage })))

function RouteFallback() {
  return (
    <div className="flex min-h-[50vh] items-center justify-center px-4">
      <Spinner label="Loading page" />
    </div>
  )
}

function NotFoundPage() {
  return (
    <div className="mx-auto max-w-lg px-4 py-16 text-center">
      <p className="text-3xl font-semibold text-slate-300 dark:text-slate-600">404</p>
      <h1 className="mt-2 text-lg font-semibold text-slate-900 dark:text-slate-100">
        Page not found
      </h1>
      <p className="mt-1 text-sm text-slate-500 dark:text-slate-400">
        The page you are looking for does not exist or you do not have access to it.
      </p>
      <Link
        to="/"
        className="mt-4 inline-block text-sm font-medium text-sky-600 hover:text-sky-700 dark:text-sky-400"
      >
        Back to dashboard
      </Link>
    </div>
  )
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <ToastProvider>
          <BrowserRouter>
            <AuthProvider>
              <Suspense fallback={<RouteFallback />}>
                <Routes>
                  <Route
                    path="/login"
                    element={
                      <RedirectIfAuthed>
                        <LoginPage />
                      </RedirectIfAuthed>
                    }
                  />
                  <Route
                    element={
                      <RequireAuth>
                        <AppShell />
                      </RequireAuth>
                    }
                  >
                    <Route index element={<DashboardPage />} />
                    <Route path="incidents" element={<IncidentsPage />} />
                    <Route path="incidents/new" element={<IncidentCreatePage />} />
                    <Route path="incidents/:ticket" element={<IncidentDetailPage />} />
                    <Route path="incidents/:ticket/edit" element={<IncidentEditPage />} />
                    <Route
                      path="admin/users"
                      element={
                        <RequireRole roles={['ADMIN']}>
                          <AdminUsersPage />
                        </RequireRole>
                      }
                    />
                    <Route
                      path="admin/audit"
                      element={
                        <RequireRole roles={['ADMIN']}>
                          <AdminAuditPage />
                        </RequireRole>
                      }
                    />
                    <Route
                      path="admin/sla"
                      element={
                        <RequireRole roles={['ADMIN']}>
                          <AdminSlaPage />
                        </RequireRole>
                      }
                    />
                    <Route path="*" element={<NotFoundPage />} />
                  </Route>
                </Routes>
              </Suspense>
            </AuthProvider>
          </BrowserRouter>
        </ToastProvider>
      </ThemeProvider>
    </QueryClientProvider>
  )
}

export default App
