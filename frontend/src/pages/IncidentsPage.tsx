import { useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { ArrowDown, ArrowUp, Eye, Search, X } from 'lucide-react'
import { listCategories, listIncidents } from '../services/incidents'
import type { IncidentPriority, IncidentStatus } from '../types/api'
import { INCIDENT_PRIORITIES, INCIDENT_STATUSES } from '../types/api'
import { useDebounced } from '../hooks/useDebounce'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Select } from '../components/ui/Form'
import { Pagination } from '../components/ui/Pagination'
import { PriorityBadge, StatusBadge } from '../components/ui/Badge'
import { EmptyState, ErrorState, TableSkeleton } from '../components/ui/States'
import { formatDateTimeShort, slaRemaining } from '../utils/format'

function titleCase(v: string): string {
  return v
    .toLowerCase()
    .split('_')
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(' ')
}

export function IncidentsPage() {
  const [params, setParams] = useSearchParams()
  const [searchInput, setSearchInput] = useState(params.get('search') ?? '')
  const debouncedSearch = useDebounced(searchInput, 400)

  const status = (params.get('status') ?? '') as IncidentStatus | ''
  const priority = (params.get('priority') ?? '') as IncidentPriority | ''
  const categoryId = params.get('categoryId') ?? ''
  const sort = params.get('sort') ?? 'CREATED'
  const asc = params.get('asc') === 'true'
  const page = Number(params.get('page') ?? 0)
  const size = 20

  const update = (patch: Record<string, string | null>, resetPage = true) => {
    setParams(
      (prev) => {
        const next = new URLSearchParams(prev)
        for (const [k, v] of Object.entries(patch)) {
          if (v === null || v === '') next.delete(k)
          else next.set(k, v)
        }
        if (resetPage) next.delete('page')
        return next
      },
      { replace: true },
    )
  }

  // Debounced search → URL (page resets to 0 on new searches).
  useEffect(() => {
    setParams(
      (prev) => {
        const current = prev.get('search') ?? ''
        const nextValue = debouncedSearch.trim()
        if (nextValue === current) return prev
        const next = new URLSearchParams(prev)
        if (nextValue) next.set('search', nextValue)
        else next.delete('search')
        next.delete('page')
        return next
      },
      { replace: true },
    )
  }, [debouncedSearch, setParams])

  const queryParams = {
    search: params.get('search') ?? undefined,
    status: status || undefined,
    priority: priority || undefined,
    categoryId: categoryId ? Number(categoryId) : undefined,
    sort,
    asc,
    page,
    size,
  }

  const incidents = useQuery({
    queryKey: ['incidents', 'list', queryParams],
    queryFn: () => listIncidents(queryParams),
    refetchInterval: 30_000,
  })

  const categories = useQuery({
    queryKey: ['categories'],
    queryFn: listCategories,
    staleTime: 5 * 60_000,
  })

  const hasFilters = Boolean(debouncedSearch || status || priority || categoryId)

  const toggleSort = (field: string) => {
    if (sort === field) {
      update({ sort: field, asc: asc ? 'false' : 'true' })
    } else {
      update({ sort: field, asc: 'false' })
    }
  }

  const sortIcon = (field: string) => {
    if (sort !== field) return null
    return asc ? (
      <ArrowUp className="h-3 w-3" aria-hidden="true" />
    ) : (
      <ArrowDown className="h-3 w-3" aria-hidden="true" />
    )
  }

  const sortableHeader = (field: string, label: string) => (
    <button
      type="button"
      onClick={() => toggleSort(field)}
      className="inline-flex items-center gap-1 rounded focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-sky-500"
      aria-label={`Sort by ${titleCase(field)}`}
    >
      {label}
      {sortIcon(field)}
    </button>
  )

  const data = incidents.data
  // Timestamp of the loaded payload: stable across re-renders (Phase 7 —
  // no impure Date.now during render) and matches the data's freshness.
  const now = incidents.dataUpdatedAt

  return (
    <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">Incidents</h1>
          <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
            {data ? `${data.totalElements} in your scope` : 'Loading…'}
          </p>
        </div>
        <Link to="/incidents/new">
          <Button>
            New incident
          </Button>
        </Link>
      </div>

      <Card className="mb-4 p-3">
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-5">
          <div className="xl:col-span-2">
            <label htmlFor="incident-search" className="sr-only">
              Search incidents
            </label>
            <div className="relative">
              <Search
                className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-slate-400"
                aria-hidden="true"
              />
              <input
                id="incident-search"
                type="search"
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                placeholder="Search ticket, title or description…"
                className="w-full rounded-md border border-slate-300 bg-white py-1.5 pl-8 pr-3 text-sm text-slate-900 placeholder:text-slate-400 focus:border-sky-500 focus:outline-2 focus:outline-sky-500/30 dark:border-slate-600 dark:bg-slate-900 dark:text-slate-100 dark:placeholder:text-slate-500"
              />
            </div>
          </div>
          <Select
            label="Status"
            value={status}
            onChange={(e) => update({ status: e.target.value || null })}
          >
            <option value="">All statuses</option>
            {INCIDENT_STATUSES.map((s) => (
              <option key={s} value={s}>
                {titleCase(s)}
              </option>
            ))}
          </Select>
          <Select
            label="Priority"
            value={priority}
            onChange={(e) => update({ priority: e.target.value || null })}
          >
            <option value="">All priorities</option>
            {INCIDENT_PRIORITIES.map((p) => (
              <option key={p} value={p}>
                {titleCase(p)}
              </option>
            ))}
          </Select>
          <Select
            label="Category"
            value={categoryId}
            onChange={(e) => update({ categoryId: e.target.value || null })}
          >
            <option value="">All categories</option>
            {categories.data?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </Select>
        </div>
        {hasFilters && (
          <div className="mt-3 flex items-center gap-2 border-t border-slate-100 pt-3 dark:border-slate-800">
            <Button
              variant="ghost"
              size="sm"
              onClick={() => {
                setSearchInput('')
                setParams(new URLSearchParams(), { replace: true })
              }}
            >
              <X className="h-3.5 w-3.5" aria-hidden="true" />
              Clear filters
            </Button>
          </div>
        )}
      </Card>

      <Card>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[64rem] text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs font-medium uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                <th scope="col" className="px-4 py-2.5">
                  {sortableHeader('TICKET', 'Ticket')}
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Title
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Status
                </th>
                <th scope="col" className="px-4 py-2.5">
                  {sortableHeader('PRIORITY', 'Priority')}
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Category
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Reporter
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Assignee
                </th>
                <th scope="col" className="px-4 py-2.5">
                  {sortableHeader('CREATED', 'Created')}
                </th>
                <th scope="col" className="px-4 py-2.5">
                  {sortableHeader('SLA_DEADLINE', 'SLA')}
                </th>
                <th scope="col" className="px-4 py-2.5 text-right">
                  Actions
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
              {incidents.isPending ? (
                <tr>
                  <td colSpan={10}>
                    <TableSkeleton rows={8} cols={8} />
                  </td>
                </tr>
              ) : incidents.isError ? (
                <tr>
                  <td colSpan={10}>
                    <ErrorState
                      message={(incidents.error as Error).message}
                      onRetry={() => void incidents.refetch()}
                    />
                  </td>
                </tr>
              ) : data && data.content.length > 0 ? (
                data.content.map((inc) => {
                  const sla = slaRemaining(inc.slaDeadline, now)
                  return (
                    <tr
                      key={inc.id}
                      className="group hover:bg-slate-50 dark:hover:bg-slate-800/50"
                    >
                      <td className="px-4 py-3">
                        <Link
                          to={`/incidents/${inc.ticketNumber}`}
                          className="font-medium text-sky-700 hover:text-sky-800 dark:text-sky-400"
                        >
                          {inc.ticketNumber}
                        </Link>
                      </td>
                      <td className="max-w-64 px-4 py-3">
                        <Link
                          to={`/incidents/${inc.ticketNumber}`}
                          className="block truncate text-slate-800 hover:underline dark:text-slate-100"
                          title={inc.title}
                        >
                          {inc.title}
                        </Link>
                      </td>
                      <td className="px-4 py-3">
                        <StatusBadge status={inc.status} />
                      </td>
                      <td className="px-4 py-3">
                        <PriorityBadge priority={inc.priority} />
                      </td>
                      <td className="px-4 py-3 text-slate-600 dark:text-slate-300">
                        {inc.categoryName ?? '—'}
                      </td>
                      <td className="px-4 py-3 text-slate-600 dark:text-slate-300">
                        {inc.reporterName}
                      </td>
                      <td className="px-4 py-3 text-slate-600 dark:text-slate-300">
                        {inc.assigneeName ?? <span className="text-slate-400">Unassigned</span>}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 text-xs text-slate-500 dark:text-slate-400">
                        {formatDateTimeShort(inc.createdAt)}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 text-xs font-medium tabular-nums">
                        <span
                          className={
                            sla.overdue
                              ? 'text-red-600 dark:text-red-400'
                              : sla.urgent
                                ? 'text-amber-600 dark:text-amber-400'
                                : 'text-slate-600 dark:text-slate-300'
                          }
                        >
                          {sla.text}
                        </span>
                      </td>
                      <td className="px-4 py-3 text-right">
                        <Link to={`/incidents/${inc.ticketNumber}`}>
                          <Button variant="secondary" size="sm" aria-label={`View ${inc.ticketNumber}`}>
                            <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                            View
                          </Button>
                        </Link>
                      </td>
                    </tr>
                  )
                })
              ) : (
                <tr>
                  <td colSpan={10}>
                    <EmptyState
                      title={hasFilters ? 'No incidents match your filters' : 'No incidents yet'}
                      description={
                        hasFilters
                          ? 'Try adjusting or clearing the filters above.'
                          : 'Incidents you create or are assigned to will appear here.'
                      }
                      action={
                        hasFilters ? (
                          <Button
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                              setSearchInput('')
                              setParams(new URLSearchParams(), { replace: true })
                            }}
                          >
                            Clear filters
                          </Button>
                        ) : undefined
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
            onPageChange={(p) => update({ page: String(p) }, false)}
          />
        )}
      </Card>
    </div>
  )
}

export default IncidentsPage
