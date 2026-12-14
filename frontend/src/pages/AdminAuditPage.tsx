import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { History, Search } from 'lucide-react'
import { listAuditLogs, AUDIT_ACTIONS } from '../services/audit'
import { useDebounced } from '../hooks/useDebounce'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Badge } from '../components/ui/Badge'
import { Pagination } from '../components/ui/Pagination'
import { EmptyState, ErrorState, TableSkeleton } from '../components/ui/States'
import { formatDateTimeShort } from '../utils/format'

type Tone = 'slate' | 'blue' | 'indigo' | 'amber' | 'emerald' | 'red' | 'orange'

const ENTITY_TYPES = ['USER', 'INCIDENT', 'SLA_POLICY']

const ACTION_TONES: Record<string, Tone> = {
  AUTH_LOGIN_SUCCESS: 'emerald',
  AUTH_LOGIN_FAILURE: 'red',
  AUTH_LOGOUT: 'slate',
  USER_CREATED: 'indigo',
  USER_UPDATED: 'indigo',
  USER_ROLES_CHANGED: 'indigo',
  USER_ENABLED: 'emerald',
  USER_DISABLED: 'slate',
  INCIDENT_CREATED: 'blue',
  INCIDENT_UPDATED: 'blue',
  INCIDENT_ASSIGNED: 'blue',
  INCIDENT_STATUS_CHANGED: 'blue',
  COMMENT_ADDED: 'emerald',
  SLA_POLICY_UPDATED: 'amber',
  SLA_BREACHED: 'red',
  DEMO_DATA_CREATED: 'orange',
}

function actionTone(action: string): Tone {
  return ACTION_TONES[action] ?? 'slate'
}

const SELECT_CLASS =
  'rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm text-slate-700 ' +
  'dark:border-slate-600 dark:bg-slate-900 dark:text-slate-200'

const DATE_CLASS =
  'rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm text-slate-700 ' +
  'dark:border-slate-600 dark:bg-slate-900 dark:text-slate-200'

export function AdminAuditPage() {
  const [searchInput, setSearchInput] = useState('')
  const debouncedSearch = useDebounced(searchInput, 400)
  const [action, setAction] = useState('')
  const [entityType, setEntityType] = useState('')
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const [sort, setSort] = useState<'asc' | 'desc'>('desc')
  const [page, setPage] = useState(0)

  const logs = useQuery({
    queryKey: [
      'audit',
      'list',
      { search: debouncedSearch, action, entityType, from, to, sort, page },
    ],
    queryFn: () =>
      listAuditLogs({
        search: debouncedSearch || undefined,
        action: action || undefined,
        entityType: entityType || undefined,
        from: from || undefined,
        to: to || undefined,
        sort,
        page,
        size: 20,
      }),
    refetchInterval: 30_000,
  })

  const hasFilters =
    debouncedSearch !== '' || action !== '' || entityType !== '' || from !== '' || to !== ''

  const clearFilters = () => {
    setSearchInput('')
    setAction('')
    setEntityType('')
    setFrom('')
    setTo('')
    setPage(0)
  }

  const data = logs.data

  return (
    <div className="mx-auto max-w-6xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
            <History className="h-5 w-5 text-slate-400" aria-hidden="true" />
            Audit log
          </h1>
          <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
            {data ? `${data.totalElements} entries · read-only` : 'Loading…'}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button
            variant="secondary"
            size="sm"
            onClick={() => setSort(sort === 'desc' ? 'asc' : 'desc')}
          >
            {sort === 'desc' ? 'Newest first' : 'Oldest first'}
          </Button>
          {hasFilters && (
            <Button variant="secondary" size="sm" onClick={clearFilters}>
              Clear filters
            </Button>
          )}
        </div>
      </div>

      <Card className="mb-4 p-3">
        <div className="flex flex-wrap items-end gap-3">
          <div className="min-w-56 flex-1">
            <label htmlFor="audit-search" className="sr-only">
              Search audit log
            </label>
            <div className="relative">
              <Search
                className="pointer-events-none absolute left-2.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400"
                aria-hidden="true"
              />
              <input
                id="audit-search"
                type="search"
                value={searchInput}
                onChange={(e) => {
                  setSearchInput(e.target.value)
                  setPage(0)
                }}
                placeholder="Search details, email, action…"
                className="w-full rounded-md border border-slate-300 bg-white py-1.5 pl-8 pr-3 text-sm text-slate-900 placeholder:text-slate-400 focus:border-sky-500 focus:outline-2 focus:outline-sky-500/30 dark:border-slate-600 dark:bg-slate-900 dark:text-slate-100 dark:placeholder:text-slate-500"
              />
            </div>
          </div>
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            Action
            <select
              value={action}
              onChange={(e) => {
                setAction(e.target.value)
                setPage(0)
              }}
              className={SELECT_CLASS}
            >
              <option value="">All actions</option>
              {AUDIT_ACTIONS.map((a) => (
                <option key={a} value={a}>
                  {a}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            Entity
            <select
              value={entityType}
              onChange={(e) => {
                setEntityType(e.target.value)
                setPage(0)
              }}
              className={SELECT_CLASS}
            >
              <option value="">All entities</option>
              {ENTITY_TYPES.map((t) => (
                <option key={t} value={t}>
                  {t}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            From
            <input
              type="date"
              value={from}
              max={to || undefined}
              onChange={(e) => {
                setFrom(e.target.value)
                setPage(0)
              }}
              className={DATE_CLASS}
            />
          </label>
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            To
            <input
              type="date"
              value={to}
              min={from || undefined}
              onChange={(e) => {
                setTo(e.target.value)
                setPage(0)
              }}
              className={DATE_CLASS}
            />
          </label>
        </div>
      </Card>

      <Card>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[52rem] text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs font-medium uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                <th scope="col" className="px-4 py-2.5">
                  Time
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Actor
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Action
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Entity
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Details
                </th>
                <th scope="col" className="px-4 py-2.5">
                  IP
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
              {logs.isPending ? (
                <tr>
                  <td colSpan={6}>
                    <TableSkeleton rows={8} cols={6} />
                  </td>
                </tr>
              ) : logs.isError ? (
                <tr>
                  <td colSpan={6}>
                    <ErrorState
                      message={(logs.error as Error).message}
                      onRetry={() => void logs.refetch()}
                    />
                  </td>
                </tr>
              ) : data && data.content.length > 0 ? (
                data.content.map((entry) => (
                  <tr key={entry.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/50">
                    <td className="whitespace-nowrap px-4 py-3 text-xs tabular-nums text-slate-500 dark:text-slate-400">
                      {formatDateTimeShort(entry.createdAt)}
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                      {entry.actorEmail ?? (
                        <span className="text-slate-400 dark:text-slate-500">system</span>
                      )}
                    </td>
                    <td className="px-4 py-3">
                      <Badge tone={actionTone(entry.action)}>{entry.action}</Badge>
                    </td>
                    <td className="whitespace-nowrap px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                      {entry.entityType}
                      {entry.entityId !== null && (
                        <span className="text-slate-400 dark:text-slate-500"> #{entry.entityId}</span>
                      )}
                    </td>
                    <td className="max-w-72 px-4 py-3 text-xs text-slate-500 dark:text-slate-400">
                      <span className="block truncate" title={entry.details ?? undefined}>
                        {entry.details ?? '—'}
                      </span>
                    </td>
                    <td className="whitespace-nowrap px-4 py-3 text-xs tabular-nums text-slate-500 dark:text-slate-400">
                      {entry.ipAddress ?? '—'}
                    </td>
                  </tr>
                ))
              ) : (
                <tr>
                  <td colSpan={6}>
                    <EmptyState
                      title={hasFilters ? 'No entries match your filters' : 'No audit entries yet'}
                      description={
                        hasFilters
                          ? 'Try widening the date range or clearing the filters.'
                          : 'Activity will appear here as users sign in and incidents change.'
                      }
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
    </div>
  )
}

export default AdminAuditPage
