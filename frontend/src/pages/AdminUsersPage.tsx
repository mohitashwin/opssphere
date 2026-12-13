import { useState, type FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Plus, ShieldCheck, UserRound } from 'lucide-react'
import { createUser, listUsers, setUserEnabled, setUserRoles } from '../services/users'
import type { UserResponse } from '../types/api'
import { useDebounced } from '../hooks/useDebounce'
import { useToast } from '../hooks/useToast'
import { ApiError } from '../services/api'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Input } from '../components/ui/Form'
import { Modal, ConfirmDialog } from '../components/ui/Modal'
import { Badge } from '../components/ui/Badge'
import { Pagination } from '../components/ui/Pagination'
import { EmptyState, ErrorState, TableSkeleton } from '../components/ui/States'
import { formatDateTimeShort } from '../utils/format'

const ALL_ROLES = ['ADMIN', 'ENGINEER', 'EMPLOYEE']

const EMPTY_CREATE = {
  email: '',
  firstName: '',
  lastName: '',
  password: '',
  roles: ['EMPLOYEE'] as string[],
}

function errorMessage(e: unknown, fallback: string): string {
  if (e instanceof ApiError) {
    switch (e.code) {
      case 'DUPLICATE_EMAIL':
        return 'A user with this email already exists.'
      case 'LAST_ADMIN':
        return 'At least one enabled administrator must remain. Promote another admin first.'
      case 'INVALID_ROLE':
        return 'One of the selected roles is not valid.'
      default:
        return e.message
    }
  }
  return fallback
}

export function AdminUsersPage() {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const [searchInput, setSearchInput] = useState('')
  const debouncedSearch = useDebounced(searchInput, 400)
  const [page, setPage] = useState(0)

  const [createOpen, setCreateOpen] = useState(false)
  const [form, setForm] = useState(EMPTY_CREATE)
  const [formErrors, setFormErrors] = useState<Record<string, string>>({})
  const [formServerError, setFormServerError] = useState<ApiError | null>(null)

  const [rolesTarget, setRolesTarget] = useState<UserResponse | null>(null)
  const [rolesDraft, setRolesDraft] = useState<string[]>([])
  const [enabledTarget, setEnabledTarget] = useState<UserResponse | null>(null)

  const users = useQuery({
    queryKey: ['users', 'list', { search: debouncedSearch, page }],
    queryFn: () => listUsers({ search: debouncedSearch || undefined, page, size: 20 }),
  })

  const invalidate = () => queryClient.invalidateQueries({ queryKey: ['users'] })

  const createMutation = useMutation({
    mutationFn: createUser,
    onSuccess: async (created) => {
      toast('success', `User ${created.email} created`)
      setCreateOpen(false)
      setForm(EMPTY_CREATE)
      setFormErrors({})
      setFormServerError(null)
      await invalidate()
    },
    onError: (e) => {
      if (e instanceof ApiError && e.fieldErrors.length > 0) {
        const mapped: Record<string, string> = {}
        for (const fe of e.fieldErrors) mapped[fe.field] = fe.message
        setFormErrors(mapped)
      }
      setFormServerError(e instanceof ApiError ? e : null)
      toast('error', errorMessage(e, 'Unable to create user.'))
    },
  })

  const enabledMutation = useMutation({
    mutationFn: ({ id, enabled }: { id: number; enabled: boolean }) => setUserEnabled(id, enabled),
    onSuccess: async (updated) => {
      toast('success', `${updated.email} ${updated.enabled ? 'enabled' : 'disabled'}`)
      setEnabledTarget(null)
      await invalidate()
    },
    onError: (e) => {
      toast('error', errorMessage(e, 'Unable to update account status.'))
      setEnabledTarget(null)
    },
  })

  const rolesMutation = useMutation({
    mutationFn: ({ id, roles }: { id: number; roles: string[] }) => setUserRoles(id, roles),
    onSuccess: async (updated) => {
      toast('success', `Roles updated for ${updated.email}`)
      setRolesTarget(null)
      await invalidate()
    },
    onError: (e) => {
      toast('error', errorMessage(e, 'Unable to update roles.'))
    },
  })

  const validateCreate = (): boolean => {
    const errors: Record<string, string> = {}
    if (!form.email.trim()) errors.email = 'Email is required'
    else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(form.email.trim())) errors.email = 'Enter a valid email'
    if (!form.firstName.trim()) errors.firstName = 'First name is required'
    if (!form.lastName.trim()) errors.lastName = 'Last name is required'
    if (!form.password) errors.password = 'Password is required'
    else if (form.password.length < 8 || form.password.length > 72) {
      errors.password = 'Password must be between 8 and 72 characters'
    }
    if (form.roles.length === 0) errors.roles = 'Select at least one role'
    setFormErrors(errors)
    return Object.keys(errors).length === 0
  }

  const submitCreate = (e: FormEvent) => {
    e.preventDefault()
    if (createMutation.isPending) return
    setFormServerError(null)
    if (!validateCreate()) return
    createMutation.mutate({
      email: form.email.trim(),
      firstName: form.firstName.trim(),
      lastName: form.lastName.trim(),
      password: form.password,
      roles: form.roles,
    })
  }

  const fieldError = (field: string): string | undefined =>
    formErrors[field] ?? formServerError?.fieldError(field)

  const data = users.data

  return (
    <div className="mx-auto max-w-6xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <ShieldCheck className="h-5 w-5 text-slate-400" aria-hidden="true" />
            User management
          </h1>
          <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
            {data ? `${data.totalElements} users` : 'Loading…'}
          </p>
        </div>
        <Button
          onClick={() => {
            setForm(EMPTY_CREATE)
            setFormErrors({})
            setFormServerError(null)
            setCreateOpen(true)
          }}
        >
          <Plus className="h-4 w-4" aria-hidden="true" />
          New user
        </Button>
      </div>

      <Card className="mb-4 p-3">
        <div className="max-w-sm">
          <label htmlFor="user-search" className="sr-only">
            Search users
          </label>
          <div className="relative">
            <input
              id="user-search"
              type="search"
              value={searchInput}
              onChange={(e) => {
                setSearchInput(e.target.value)
                setPage(0)
              }}
              placeholder="Search by email or name…"
              className="w-full rounded-md border border-slate-300 bg-white py-1.5 pl-3 pr-3 text-sm text-slate-900 placeholder:text-slate-400 focus:border-sky-500 focus:outline-2 focus:outline-sky-500/30 dark:border-slate-600 dark:bg-slate-900 dark:text-slate-100 dark:placeholder:text-slate-500"
            />
          </div>
        </div>
      </Card>

      <Card>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[52rem] text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs font-medium uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                <th scope="col" className="px-4 py-2.5">
                  User
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Roles
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Status
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Last login
                </th>
                <th scope="col" className="px-4 py-2.5 text-right">
                  Actions
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
              {users.isPending ? (
                <tr>
                  <td colSpan={5}>
                    <TableSkeleton rows={6} cols={5} />
                  </td>
                </tr>
              ) : users.isError ? (
                <tr>
                  <td colSpan={5}>
                    <ErrorState
                      message={(users.error as Error).message}
                      onRetry={() => void users.refetch()}
                    />
                  </td>
                </tr>
              ) : data && data.content.length > 0 ? (
                data.content.map((u) => (
                  <tr key={u.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/50">
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-2.5">
                        <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-slate-100 text-xs font-semibold text-slate-600 dark:bg-slate-800 dark:text-slate-300">
                          <UserRound className="h-4 w-4" aria-hidden="true" />
                        </span>
                        <div className="min-w-0">
                          <p className="truncate text-sm font-medium text-slate-800 dark:text-slate-100">
                            {u.firstName} {u.lastName}
                          </p>
                          <p className="truncate text-xs text-slate-500 dark:text-slate-400">
                            {u.email}
                          </p>
                        </div>
                      </div>
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap gap-1">
                        {u.roles.map((r) => (
                          <Badge
                            key={r}
                            tone={r === 'ADMIN' ? 'red' : r === 'ENGINEER' ? 'indigo' : 'slate'}
                          >
                            {r}
                          </Badge>
                        ))}
                      </div>
                    </td>
                    <td className="px-4 py-3">
                      {u.enabled ? (
                        <Badge tone="emerald">Enabled</Badge>
                      ) : (
                        <Badge tone="slate">Disabled</Badge>
                      )}
                    </td>
                    <td className="whitespace-nowrap px-4 py-3 text-xs text-slate-500 dark:text-slate-400">
                      {u.lastLoginAt ? formatDateTimeShort(u.lastLoginAt) : 'Never'}
                    </td>
                    <td className="px-4 py-3 text-right">
                      <div className="flex justify-end gap-1.5">
                        <Button
                          variant="secondary"
                          size="sm"
                          onClick={() => {
                            setRolesDraft([...u.roles])
                            setRolesTarget(u)
                          }}
                        >
                          Roles
                        </Button>
                        <Button
                          variant={u.enabled ? 'danger' : 'primary'}
                          size="sm"
                          onClick={() => setEnabledTarget(u)}
                        >
                          {u.enabled ? 'Disable' : 'Enable'}
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))
              ) : (
                <tr>
                  <td colSpan={5}>
                    <EmptyState
                      title={debouncedSearch ? 'No users match your search' : 'No users found'}
                      description="Try a different search term."
                    />
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        {data && (
          <Pagination
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            size={data.size}
            onPageChange={setPage}
          />
        )}
      </Card>

      {/* Create user */}
      <Modal
        open={createOpen}
        title="Create user"
        description="New accounts receive the selected roles immediately."
        onClose={() => setCreateOpen(false)}
        width="max-w-lg"
        footer={
          <>
            <Button variant="secondary" onClick={() => setCreateOpen(false)} disabled={createMutation.isPending}>
              Cancel
            </Button>
            <Button onClick={submitCreate} loading={createMutation.isPending}>
              Create user
            </Button>
          </>
        }
      >
        <form onSubmit={submitCreate} className="space-y-4" noValidate>
          <div className="grid gap-4 sm:grid-cols-2">
            <Input
              label="First name"
              required
              value={form.firstName}
              onChange={(e) => setForm((f) => ({ ...f, firstName: e.target.value }))}
              error={fieldError('firstName')}
            />
            <Input
              label="Last name"
              required
              value={form.lastName}
              onChange={(e) => setForm((f) => ({ ...f, lastName: e.target.value }))}
              error={fieldError('lastName')}
            />
          </div>
          <Input
            label="Email"
            type="email"
            required
            value={form.email}
            onChange={(e) => setForm((f) => ({ ...f, email: e.target.value }))}
            error={fieldError('email')}
          />
          <Input
            label="Temporary password"
            type="password"
            required
            autoComplete="new-password"
            hint="8–72 characters; the user should change it after first sign-in."
            value={form.password}
            onChange={(e) => setForm((f) => ({ ...f, password: e.target.value }))}
            error={fieldError('password')}
          />
          <fieldset>
            <legend className="mb-1 block text-sm font-medium text-slate-700 dark:text-slate-300">
              Roles<span className="ml-0.5 text-red-500">*</span>
            </legend>
            <div className="flex flex-wrap gap-3">
              {ALL_ROLES.map((role) => (
                <label
                  key={role}
                  className="flex cursor-pointer items-center gap-1.5 rounded-md border border-slate-200 px-2.5 py-1.5 text-sm text-slate-700 dark:border-slate-700 dark:text-slate-200"
                >
                  <input
                    type="checkbox"
                    checked={form.roles.includes(role)}
                    onChange={(e) =>
                      setForm((f) => ({
                        ...f,
                        roles: e.target.checked
                          ? [...f.roles, role]
                          : f.roles.filter((r) => r !== role),
                      }))
                    }
                  />
                  {role}
                </label>
              ))}
            </div>
            {fieldError('roles') && (
              <p role="alert" className="mt-1 text-xs font-medium text-red-600 dark:text-red-400">
                {fieldError('roles')}
              </p>
            )}
          </fieldset>
          <button type="submit" className="hidden" aria-hidden="true" tabIndex={-1} />
        </form>
      </Modal>

      {/* Edit roles */}
      <Modal
        open={rolesTarget !== null}
        title="Edit roles"
        description={rolesTarget?.email}
        onClose={() => setRolesTarget(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setRolesTarget(null)} disabled={rolesMutation.isPending}>
              Cancel
            </Button>
            <Button
              loading={rolesMutation.isPending}
              disabled={rolesDraft.length === 0}
              onClick={() =>
                rolesTarget &&
                rolesMutation.mutate({ id: rolesTarget.id, roles: rolesDraft })
              }
            >
              Save roles
            </Button>
          </>
        }
      >
        <div className="flex flex-wrap gap-3">
          {ALL_ROLES.map((role) => (
            <label
              key={role}
              className="flex cursor-pointer items-center gap-1.5 rounded-md border border-slate-200 px-2.5 py-1.5 text-sm text-slate-700 dark:border-slate-700 dark:text-slate-200"
            >
              <input
                type="checkbox"
                checked={rolesDraft.includes(role)}
                onChange={(e) =>
                  setRolesDraft((prev) =>
                    e.target.checked ? [...prev, role] : prev.filter((r) => r !== role),
                  )
                }
              />
              {role}
            </label>
          ))}
        </div>
        <p className="mt-3 text-xs text-slate-500 dark:text-slate-400">
          At least one role is required. Removing the last enabled administrator is blocked by
          the server.
        </p>
      </Modal>

      {/* Enable / disable confirmation */}
      <ConfirmDialog
        open={enabledTarget !== null}
        title={enabledTarget?.enabled ? 'Disable account' : 'Enable account'}
        message={
          enabledTarget?.enabled
            ? `Disable ${enabledTarget.email}? They will no longer be able to sign in.`
            : `Enable ${enabledTarget?.email}? They will be able to sign in again.`
        }
        confirmLabel={enabledTarget?.enabled ? 'Disable' : 'Enable'}
        danger={enabledTarget?.enabled ?? false}
        loading={enabledMutation.isPending}
        onConfirm={() =>
          enabledTarget &&
          enabledMutation.mutate({ id: enabledTarget.id, enabled: !enabledTarget.enabled })
        }
        onCancel={() => setEnabledTarget(null)}
      />
    </div>
  )
}

export default AdminUsersPage
