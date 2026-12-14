import { BrowserRouter, Link, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { AuthProvider } from './hooks/useAuth'
import { ThemeProvider } from './hooks/useTheme'
import { ToastProvider } from './hooks/useToast'
import { AppShell } from './components/layout/AppShell'
import { RedirectIfAuthed, RequireAuth, RequireRole } from './routes/guards'
import { LoginPage } from './pages/LoginPage'
import { DashboardPage } from './pages/DashboardPage'
import { IncidentsPage } from './pages/IncidentsPage'
import { IncidentCreatePage } from './pages/IncidentCreatePage'
import { IncidentDetailPage } from './pages/IncidentDetailPage'
import { IncidentEditPage } from './pages/IncidentEditPage'
import { AdminUsersPage } from './pages/AdminUsersPage'
import { AdminAuditPage } from './pages/AdminAuditPage'
import { AdminSlaPage } from './pages/AdminSlaPage'

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: false,
      refetchOnWindowFocus: false,
      staleTime: 15_000,
    },
    mutations: { retry: false },
  },
})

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
            </AuthProvider>
          </BrowserRouter>
        </ToastProvider>
      </ThemeProvider>
    </QueryClientProvider>
  )
}

export default App
