import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import { ArrowRight, Clock, TrendingUp } from 'lucide-react'
import { useAuth, primaryRole } from '../hooks/useAuth'
import { listIncidents } from '../services/incidents'
import type { IncidentListParams, IncidentStatus, IncidentSummary } from '../types/api'
import { Card, CardBody, CardHeader } from '../components/ui/Card'
import { PriorityBadge, StatusBadge } from '../components/ui/Badge'
import { ErrorState, Skeleton, Spinner } from '../components/ui/States'
import { formatDateTimeShort, slaRemaining } from '../utils/format'

/**
 * Accurate server-side count: one `size=1` page per filter set — the page
 * metadata carries the true total. Never derived from a partial page.
 */
function useCount(params: IncidentListParams) {
  return useQuery({
    queryKey: ['incidents', 'count', params],
    queryFn: () => listIncidents({ ...params, size: 1, page: 0 }),
    select: (data) => data.totalElements,
    refetchInterval: 30_000,
  })
}

const STATUS_LABELS: Record<IncidentStatus, string> = {
  OPEN: 'Open',
  ASSIGNED: 'Assigned',
  IN_PROGRESS: 'In progress',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
}

function StatTile({
  label,
  value,
  loading,
  accent = false,
}: {
  label: string
  value: number | undefined
  loading: boolean
  accent?: boolean
}) {
  return (
    <Card className="px-4 py-3">
      <p className="text-xs font-medium text-slate-500 dark:text-slate-400">{label}</p>
      {loading ? (
        <Skeleton className="mt-2 h-7 w-12" />
      ) : (
        <p
          className={`mt-1 text-2xl font-semibold tabular-nums ${
            accent ? 'text-sky-600 dark:text-sky-400' : 'text-slate-900 dark:text-slate-100'
          }`}
        >
          {value ?? 0}
        </p>
      )}
    </Card>
  )
}

export function DashboardPage() {
  const { user } = useAuth()

  const total = useCount({})
  const openCount = useCount({ status: 'OPEN' })
  const assignedCount = useCount({ status: 'ASSIGNED' })
  const inProgressCount = useCount({ status: 'IN_PROGRESS' })
  const resolvedCount = useCount({ status: 'RESOLVED' })
  const closedCount = useCount({ status: 'CLOSED' })

  const criticalCount = useCount({ priority: 'CRITICAL' })
  const highCount = useCount({ priority: 'HIGH' })
  const mediumCount = useCount({ priority: 'MEDIUM' })
  const lowCount = useCount({ priority: 'LOW' })

  const statusCounts: { status: IncidentStatus; query: ReturnType<typeof useCount> }[] = [
    { status: 'OPEN', query: openCount },
    { status: 'ASSIGNED', query: assignedCount },
    { status: 'IN_PROGRESS', query: inProgressCount },
    { status: 'RESOLVED', query: resolvedCount },
    { status: 'CLOSED', query: closedCount },
  ]
  const priorityCounts = [
    { priority: 'CRITICAL' as const, query: criticalCount },
    { priority: 'HIGH' as const, query: highCount },
    { priority: 'MEDIUM' as const, query: mediumCount },
    { priority: 'LOW' as const, query: lowCount },
  ]

  const recent = useQuery({
    queryKey: ['incidents', 'list', { sort: 'CREATED', size: 5, page: 0 }],
    queryFn: () => listIncidents({ sort: 'CREATED', size: 5, page: 0 }),
    refetchInterval: 30_000,
  })

  // Upcoming deadlines: fetch active statuses sorted by SLA, merge client-side.
  const useSlaCount = (status: IncidentStatus) =>
    useQuery({
      queryKey: ['incidents', 'list', { status, sort: 'SLA_DEADLINE', asc: true, size: 5, page: 0 }],
      queryFn: () => listIncidents({ status, sort: 'SLA_DEADLINE', asc: true, size: 5, page: 0 }),
      refetchInterval: 30_000,
    })
  const slaOpen = useSlaCount('OPEN')
  const slaAssigned = useSlaCount('ASSIGNED')
  const slaInProgress = useSlaCount('IN_PROGRESS')
  const slaQueries = [slaOpen, slaAssigned, slaInProgress]

  const anyLoading =
    total.isPending ||
    statusCounts.some((s) => s.query.isPending) ||
    priorityCounts.some((p) => p.query.isPending) ||
    recent.isPending

  const maxPriority = Math.max(1, criticalCount.data ?? 0, highCount.data ?? 0, mediumCount.data ?? 0, lowCount.data ?? 0)

  const upcoming: IncidentSummary[] = slaQueries
    .flatMap((q) => q.data?.content ?? [])
    .sort((a, b) => a.slaDeadline.localeCompare(b.slaDeadline))
    .slice(0, 5)

  const firstName = user?.firstName ?? ''

  return (
    <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
      <div className="mb-5">
        <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
          Welcome back, {firstName}
        </h1>
        <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
          {primaryRole(user)} view · incidents visible to your role
        </p>
      </div>

      {total.isError && (
        <div className="mb-4">
          <Card>
            <ErrorState
              message={(total.error as Error).message}
              onRetry={() => void total.refetch()}
            />
          </Card>
        </div>
      )}

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <StatTile label="Total" value={total.data} loading={anyLoading && total.isPending} accent />
        {statusCounts.map(({ status, query }) => (
          <StatTile
            key={status}
            label={STATUS_LABELS[status]}
            value={query.data}
            loading={anyLoading && query.isPending}
          />
        ))}
      </div>

      <div className="mt-5 grid gap-5 lg:grid-cols-2">
        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <TrendingUp className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Priority distribution
              </span>
            }
            subtitle="Counts across your visible incidents"
          />
          <CardBody className="space-y-3">
            {priorityCounts.map(({ priority, query }) => {
              const value = query.data ?? 0
              const pct = Math.round((value / maxPriority) * 100)
              return (
                <div key={priority} className="flex items-center gap-3">
                  <div className="w-20 shrink-0">
                    <PriorityBadge priority={priority} />
                  </div>
                  <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
                    {query.isPending ? (
                      <Skeleton className="h-2 w-full" />
                    ) : (
                      <div
                        className={`h-2 rounded-full ${
                          priority === 'CRITICAL'
                            ? 'bg-red-500'
                            : priority === 'HIGH'
                              ? 'bg-orange-500'
                              : priority === 'MEDIUM'
                                ? 'bg-amber-400'
                                : 'bg-slate-400'
                        }`}
                        style={{ width: `${pct}%` }}
                      />
                    )}
                  </div>
                  <span className="w-8 text-right text-sm font-medium tabular-nums text-slate-700 dark:text-slate-200">
                    {query.isPending ? '–' : value}
                  </span>
                </div>
              )
            })}
          </CardBody>
        </Card>

        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Upcoming SLA deadlines
              </span>
            }
            subtitle="Active incidents nearest their deadline"
            action={
              <Link
                to="/incidents?sort=SLA_DEADLINE&asc=true"
                className="text-xs font-medium text-sky-600 hover:text-sky-700 dark:text-sky-400"
              >
                View all
              </Link>
            }
          />
          {slaQueries.some((q) => q.isPending) ? (
            <div className="space-y-2 p-4">
              {[0, 1, 2].map((i) => (
                <Skeleton key={i} className="h-10 w-full" />
              ))}
            </div>
          ) : upcoming.length === 0 ? (
            <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
              No active incidents — nothing is waiting on you.
            </p>
          ) : (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {upcoming.map((inc) => {
                const sla = slaRemaining(inc.slaDeadline)
                return (
                  <li key={inc.id}>
                    <Link
                      to={`/incidents/${inc.ticketNumber}`}
                      className="flex items-center gap-3 px-4 py-2.5 hover:bg-slate-50 dark:hover:bg-slate-800/60"
                    >
                      <span className="w-32 shrink-0 truncate text-xs font-medium text-slate-600 dark:text-slate-300">
                        {inc.ticketNumber}
                      </span>
                      <span className="min-w-0 flex-1 truncate text-sm text-slate-700 dark:text-slate-200">
                        {inc.title}
                      </span>
                      <span
                        className={`shrink-0 text-xs font-medium tabular-nums ${
                          sla.overdue
                            ? 'text-red-600 dark:text-red-400'
                            : sla.urgent
                              ? 'text-amber-600 dark:text-amber-400'
                              : 'text-slate-500 dark:text-slate-400'
                        }`}
                      >
                        {sla.text}
                      </span>
                    </Link>
                  </li>
                )
              })}
            </ul>
          )}
        </Card>
      </div>

      <Card className="mt-5">
        <CardHeader
          title="Recent incidents"
          subtitle="Latest activity in your scope"
          action={
            <Link
              to="/incidents"
              className="flex items-center gap-1 text-xs font-medium text-sky-600 hover:text-sky-700 dark:text-sky-400"
            >
              All incidents
              <ArrowRight className="h-3 w-3" aria-hidden="true" />
            </Link>
          }
        />
        {recent.isPending ? (
          <Spinner label="Loading recent incidents" />
        ) : recent.isError ? (
          <ErrorState
            message={(recent.error as Error).message}
            onRetry={() => void recent.refetch()}
          />
        ) : recent.data && recent.data.content.length > 0 ? (
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {recent.data.content.map((inc) => (
              <li key={inc.id}>
                <Link
                  to={`/incidents/${inc.ticketNumber}`}
                  className="flex flex-wrap items-center gap-x-3 gap-y-1 px-4 py-3 hover:bg-slate-50 dark:hover:bg-slate-800/60"
                >
                  <span className="w-32 shrink-0 text-xs font-medium text-slate-600 dark:text-slate-300">
                    {inc.ticketNumber}
                  </span>
                  <span className="min-w-0 flex-1 truncate text-sm font-medium text-slate-800 dark:text-slate-100">
                    {inc.title}
                  </span>
                  <StatusBadge status={inc.status} />
                  <PriorityBadge priority={inc.priority} />
                  <span className="hidden w-28 shrink-0 text-right text-xs text-slate-500 dark:text-slate-400 sm:block">
                    {formatDateTimeShort(inc.createdAt)}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        ) : (
          <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
            No incidents yet. Create your first one from the sidebar.
          </p>
        )}
      </Card>
    </div>
  )
}

export default DashboardPage
