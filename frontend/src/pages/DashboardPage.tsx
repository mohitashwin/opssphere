import { useMemo, useState } from 'react'
import { Link } from 'react-router-dom'
import { useQuery } from '@tanstack/react-query'
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  Clock,
  Gauge,
  Layers,
  TrendingUp,
  Users,
} from 'lucide-react'
import {
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Legend,
  Line,
  LineChart,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts'
import { useAuth, hasRole, primaryRole } from '../hooks/useAuth'
import { listIncidents } from '../services/incidents'
import {
  getBreached,
  getDeadlines,
  getSummary,
  getTrends,
  getWorkload,
} from '../services/analytics'
import type { IncidentStatus } from '../types/api'
import { Card, CardBody, CardHeader } from '../components/ui/Card'
import { PriorityBadge, StatusBadge } from '../components/ui/Badge'
import { ErrorState, Skeleton, Spinner } from '../components/ui/States'
import { formatDateTimeShort, slaRemaining } from '../utils/format'

const STATUS_LABELS: Record<IncidentStatus, string> = {
  OPEN: 'Open',
  ASSIGNED: 'Assigned',
  IN_PROGRESS: 'In progress',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
}

const STATUS_COLORS: Record<IncidentStatus, string> = {
  OPEN: '#64748b',
  ASSIGNED: '#0ea5e9',
  IN_PROGRESS: '#f59e0b',
  RESOLVED: '#10b981',
  CLOSED: '#a78bfa',
}

const PRIORITY_COLORS: Record<string, string> = {
  CRITICAL: '#ef4444',
  HIGH: '#f97316',
  MEDIUM: '#f59e0b',
  LOW: '#94a3b8',
}

const BREACH_LABELS: Record<string, { label: string; className: string }> = {
  OVERDUE_ACTIVE: {
    label: 'Overdue',
    className: 'bg-red-50 text-red-700 dark:bg-red-950/50 dark:text-red-300',
  },
  RESOLVED_LATE: {
    label: 'Resolved late',
    className: 'bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300',
  },
}

function isoLocalDate(d: Date): string {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

function defaultRange(): { from: string; to: string } {
  const to = new Date()
  const from = new Date(to.getTime() - 29 * 24 * 60 * 60 * 1000)
  return { from: isoLocalDate(from), to: isoLocalDate(to) }
}

function StatTile({
  label,
  value,
  loading,
  accent = false,
  suffix,
  hint,
}: {
  label: string
  value: number | string | undefined
  loading: boolean
  accent?: boolean
  suffix?: string
  hint?: string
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
          {suffix ? <span className="text-base font-medium">{suffix}</span> : null}
        </p>
      )}
      {hint && !loading ? (
        <p className="mt-0.5 truncate text-xs text-slate-400 dark:text-slate-500">{hint}</p>
      ) : null}
    </Card>
  )
}

const DATE_INPUT_CLASS =
  'rounded-md border border-slate-200 bg-white px-2 py-1 text-xs text-slate-700 ' +
  'dark:border-slate-700 dark:bg-slate-900 dark:text-slate-200'

export function DashboardPage() {
  const { user } = useAuth()
  const isAdmin = hasRole(user, 'ADMIN')
  const [range, setRange] = useState(defaultRange)

  const rangeValid = range.from !== '' && range.to !== '' && range.from <= range.to
  const params = rangeValid ? { from: range.from, to: range.to } : {}
  const rangeLabel = rangeValid ? `${range.from} → ${range.to}` : undefined

  // ---- aggregates (single server round-trip per payload) ------------------
  const summary = useQuery({
    queryKey: ['analytics', 'summary', range],
    queryFn: () => getSummary(params),
    refetchInterval: 30_000,
    enabled: rangeValid,
  })
  const trends = useQuery({
    queryKey: ['analytics', 'trends', range],
    queryFn: () => getTrends(params),
    refetchInterval: 30_000,
    enabled: rangeValid,
  })
  const deadlines = useQuery({
    queryKey: ['analytics', 'deadlines', 24],
    queryFn: () => getDeadlines(24),
    refetchInterval: 30_000,
  })
  const breached = useQuery({
    queryKey: ['analytics', 'breached', range],
    queryFn: () => getBreached({ ...params, limit: 6 }),
    refetchInterval: 30_000,
    enabled: rangeValid,
  })
  const workload = useQuery({
    queryKey: ['analytics', 'workload', range],
    queryFn: () => getWorkload(params),
    refetchInterval: 30_000,
    enabled: rangeValid && isAdmin,
  })

  const recent = useQuery({
    queryKey: ['incidents', 'list', { sort: 'CREATED', size: 5, page: 0 }],
    queryFn: () => listIncidents({ sort: 'CREATED', size: 5, page: 0 }),
    refetchInterval: 30_000,
  })

  const s = summary.data
  const statusCount = (key: string) => s?.byStatus.find((row) => row.key === key)?.count ?? 0

  // ---- trend series: union of created/resolved days -----------------------
  const trendRows = useMemo(() => {
    if (!trends.data) return []
    const map = new Map<string, { day: string; created: number; resolved: number }>()
    for (const point of trends.data.created) {
      map.set(point.day, { day: point.day, created: point.count, resolved: 0 })
    }
    for (const point of trends.data.resolved) {
      const row = map.get(point.day) ?? { day: point.day, created: 0, resolved: 0 }
      row.resolved = point.count
      map.set(point.day, row)
    }
    return [...map.values()].sort((a, b) => a.day.localeCompare(b.day))
  }, [trends.data])

  const statusPie = useMemo(() => {
    if (!s) return []
    return s.byStatus
      .filter((row) => row.count > 0)
      .map((row) => ({
        name: STATUS_LABELS[row.key as IncidentStatus] ?? row.key,
        value: row.count,
        color: STATUS_COLORS[row.key as IncidentStatus] ?? '#64748b',
      }))
  }, [s])

  const priorityBars = useMemo(() => {
    const order = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'] as const
    return order.map((priority) => ({
      priority,
      count: s?.byPriority.find((row) => row.key === priority)?.count ?? 0,
      color: PRIORITY_COLORS[priority],
    }))
  }, [s])

  const categories = useMemo(() => {
    if (!s) return []
    const sorted = [...s.byCategory].sort((a, b) => b.count - a.count).slice(0, 6)
    const max = Math.max(1, ...sorted.map((c) => c.count))
    return sorted.map((c) => ({ ...c, pct: Math.round((c.count / max) * 100) }))
  }, [s])

  const slaMissed = Math.max(0, (s?.resolvedInWindow ?? 0) - (s?.slaOnTime ?? 0))
  const slaDonut = [
    { name: 'On time', value: s?.slaOnTime ?? 0, color: '#10b981' },
    { name: 'Missed', value: slaMissed, color: '#ef4444' },
  ]

  const deadlineRows = [
    ...(deadlines.data?.overdue ?? []),
    ...(deadlines.data?.upcoming ?? []),
  ].slice(0, 6)

  const anySummaryLoading = summary.isPending || !rangeValid

  return (
    <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6">
      <div className="mb-5 flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">
            Welcome back, {user?.firstName ?? ''}
          </h1>
          <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
            {primaryRole(user)} view · incidents visible to your role
          </p>
        </div>
        <div className="flex items-end gap-2">
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            From
            <input
              type="date"
              value={range.from}
              max={range.to}
              onChange={(e) => setRange((r) => ({ ...r, from: e.target.value }))}
              className={DATE_INPUT_CLASS}
            />
          </label>
          <label className="flex flex-col gap-0.5 text-[11px] font-medium text-slate-500 dark:text-slate-400">
            To
            <input
              type="date"
              value={range.to}
              min={range.from}
              onChange={(e) => setRange((r) => ({ ...r, to: e.target.value }))}
              className={DATE_INPUT_CLASS}
            />
          </label>
        </div>
      </div>

      {!rangeValid && (
        <p className="mb-4 text-sm text-amber-600 dark:text-amber-400">
          Choose a valid date range (from ≤ to) to load the aggregates.
        </p>
      )}

      {summary.isError && (
        <div className="mb-4">
          <Card>
            <ErrorState
              message={(summary.error as Error).message}
              onRetry={() => void summary.refetch()}
            />
          </Card>
        </div>
      )}

      {/* ---- KPI tiles ---- */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4 xl:grid-cols-8">
        <StatTile label="Total" value={s?.total} loading={anySummaryLoading} accent />
        <StatTile
          label="Open"
          value={s ? statusCount('OPEN') : undefined}
          loading={anySummaryLoading}
          hint={s && s.openCritical > 0 ? `${s.openCritical} critical` : undefined}
        />
        <StatTile label="Assigned" value={s ? statusCount('ASSIGNED') : undefined} loading={anySummaryLoading} />
        <StatTile label="In progress" value={s ? statusCount('IN_PROGRESS') : undefined} loading={anySummaryLoading} />
        <StatTile label="Resolved" value={s ? statusCount('RESOLVED') : undefined} loading={anySummaryLoading} />
        <StatTile label="Closed" value={s ? statusCount('CLOSED') : undefined} loading={anySummaryLoading} />
        <StatTile
          label="SLA compliance"
          value={s ? Math.round(s.slaCompliancePercent) : undefined}
          suffix="%"
          loading={anySummaryLoading}
          hint={
            s
              ? `${s.slaOnTime}/${s.resolvedInWindow} on time · avg ${Math.round(s.avgResolutionMinutes)}m`
              : undefined
          }
        />
        <StatTile
          label="Breached"
          value={s?.breachedCount}
          loading={anySummaryLoading}
        />
      </div>

      {/* ---- trend + compliance ---- */}
      <div className="mt-5 grid gap-5 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <TrendingUp className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Created vs resolved
              </span>
            }
            subtitle={`Daily counts · ${rangeLabel ?? 'invalid range'}`}
          />
          <CardBody>
            {trends.isPending ? (
              <Skeleton className="h-64 w-full" />
            ) : trends.isError ? (
              <ErrorState
                message={(trends.error as Error).message}
                onRetry={() => void trends.refetch()}
              />
            ) : trendRows.length === 0 ? (
              <p className="py-16 text-center text-sm text-slate-500 dark:text-slate-400">
                No incidents created in this range.
              </p>
            ) : (
              <div className="h-64">
                <ResponsiveContainer width="100%" height="100%">
                  <LineChart data={trendRows} margin={{ top: 8, right: 8, bottom: 0, left: -16 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                    <XAxis
                      dataKey="day"
                      tick={{ fontSize: 11 }}
                      tickFormatter={(d: string) => d.slice(5)}
                    />
                    <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                    <Tooltip
                      labelFormatter={(d) => `Day ${d}`}
                      formatter={(value, name) =>
                        `${name === 'created' ? 'Created' : 'Resolved'}: ${value}`
                      }
                    />
                    <Legend />
                    <Line
                      type="monotone"
                      dataKey="created"
                      stroke="#0ea5e9"
                      strokeWidth={2}
                      dot={false}
                    />
                    <Line
                      type="monotone"
                      dataKey="resolved"
                      stroke="#10b981"
                      strokeWidth={2}
                      dot={false}
                    />
                  </LineChart>
                </ResponsiveContainer>
              </div>
            )}
          </CardBody>
        </Card>

        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <Gauge className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                SLA compliance
              </span>
            }
            subtitle="Resolutions inside deadline vs missed"
          />
          <CardBody>
            {summary.isPending ? (
              <Skeleton className="h-64 w-full" />
            ) : !s || s.resolvedInWindow === 0 ? (
              <p className="py-16 text-center text-sm text-slate-500 dark:text-slate-400">
                No resolved incidents in this range.
              </p>
            ) : (
              <div className="relative h-64">
                <ResponsiveContainer width="100%" height="100%">
                  <PieChart>
                    <Pie
                      data={slaDonut}
                      dataKey="value"
                      nameKey="name"
                      innerRadius={55}
                      outerRadius={85}
                      paddingAngle={2}
                    >
                      {slaDonut.map((entry) => (
                        <Cell key={entry.name} fill={entry.color} />
                      ))}
                    </Pie>
                    <Tooltip formatter={(value) => `${value} incidents`} />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
                <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center pb-6">
                  <span className="text-2xl font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                    {Math.round(s.slaCompliancePercent)}%
                  </span>
                  <span className="text-[11px] text-slate-500 dark:text-slate-400">
                    {s.slaOnTime}/{s.resolvedInWindow} on time
                  </span>
                </div>
              </div>
            )}
          </CardBody>
        </Card>
      </div>

      {/* ---- distributions ---- */}
      <div className="mt-5 grid gap-5 lg:grid-cols-3">
        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <Activity className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Priority distribution
              </span>
            }
            subtitle="Counts across your visible incidents"
          />
          <CardBody>
            {summary.isPending ? (
              <Skeleton className="h-56 w-full" />
            ) : (
              <div className="h-56">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={priorityBars} margin={{ top: 8, right: 8, bottom: 0, left: -20 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke="#e2e8f0" />
                    <XAxis dataKey="priority" tick={{ fontSize: 11 }} />
                    <YAxis allowDecimals={false} tick={{ fontSize: 11 }} />
                    <Tooltip formatter={(value) => `${value} incidents`} />
                    <Bar dataKey="count" radius={[4, 4, 0, 0]}>
                      {priorityBars.map((row) => (
                        <Cell key={row.priority} fill={row.color} />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            )}
          </CardBody>
        </Card>

        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <Layers className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                Status distribution
              </span>
            }
            subtitle="Where your incidents stand"
          />
          <CardBody>
            {summary.isPending ? (
              <Skeleton className="h-56 w-full" />
            ) : statusPie.length === 0 ? (
              <p className="py-14 text-center text-sm text-slate-500 dark:text-slate-400">
                No incidents in this range.
              </p>
            ) : (
              <div className="h-56">
                <ResponsiveContainer width="100%" height="100%">
                  <PieChart>
                    <Pie
                      data={statusPie}
                      dataKey="value"
                      nameKey="name"
                      innerRadius={45}
                      outerRadius={75}
                      paddingAngle={2}
                    >
                      {statusPie.map((entry) => (
                        <Cell key={entry.name} fill={entry.color} />
                      ))}
                    </Pie>
                    <Tooltip formatter={(value) => `${value} incidents`} />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
              </div>
            )}
          </CardBody>
        </Card>

        <Card>
          <CardHeader
            title="Top categories"
            subtitle="Busiest categories in range"
          />
          <CardBody className="space-y-3">
            {summary.isPending ? (
              <Skeleton className="h-56 w-full" />
            ) : categories.length === 0 ? (
              <p className="py-14 text-center text-sm text-slate-500 dark:text-slate-400">
                No incidents in this range.
              </p>
            ) : (
              categories.map((cat) => (
                <div key={cat.name} className="flex items-center gap-3">
                  <span className="w-28 shrink-0 truncate text-xs font-medium text-slate-600 dark:text-slate-300">
                    {cat.name}
                  </span>
                  <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
                    <div
                      className="h-2 rounded-full bg-sky-500"
                      style={{ width: `${cat.pct}%` }}
                    />
                  </div>
                  <span className="w-8 text-right text-sm font-medium tabular-nums text-slate-700 dark:text-slate-200">
                    {cat.count}
                  </span>
                </div>
              ))
            )}
          </CardBody>
        </Card>
      </div>

      {/* ---- deadlines + breaches + workload ---- */}
      <div className="mt-5 grid gap-5 lg:grid-cols-3">
        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                SLA deadlines
              </span>
            }
            subtitle="Overdue first, then the next 24 hours"
            action={
              <Link
                to="/incidents?sort=SLA_DEADLINE&asc=true"
                className="text-xs font-medium text-sky-600 hover:text-sky-700 dark:text-sky-400"
              >
                View all
              </Link>
            }
          />
          {deadlines.isPending ? (
            <div className="space-y-2 p-4">
              {[0, 1, 2].map((i) => (
                <Skeleton key={i} className="h-10 w-full" />
              ))}
            </div>
          ) : deadlines.isError ? (
            <ErrorState
              message={(deadlines.error as Error).message}
              onRetry={() => void deadlines.refetch()}
            />
          ) : deadlineRows.length === 0 ? (
            <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
              Nothing due in the next 24 hours.
            </p>
          ) : (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {deadlineRows.map((inc) => {
                const sla = slaRemaining(inc.slaDeadline)
                return (
                  <li key={`${inc.id}-${inc.slaDeadline}`}>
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

        <Card>
          <CardHeader
            title={
              <span className="flex items-center gap-1.5">
                <AlertTriangle className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                SLA breaches
              </span>
            }
            subtitle="Missed deadlines in range"
          />
          {breached.isPending ? (
            <div className="space-y-2 p-4">
              {[0, 1, 2].map((i) => (
                <Skeleton key={i} className="h-10 w-full" />
              ))}
            </div>
          ) : breached.isError ? (
            <ErrorState
              message={(breached.error as Error).message}
              onRetry={() => void breached.refetch()}
            />
          ) : !breached.data || breached.data.length === 0 ? (
            <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
              No SLA breaches in this range. 🎉
            </p>
          ) : (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {breached.data.map((row) => {
                const kind = BREACH_LABELS[row.breachKind] ?? BREACH_LABELS.OVERDUE_ACTIVE
                return (
                  <li key={row.breachId}>
                    <Link
                      to={`/incidents/${row.ticketNumber}`}
                      className="flex items-center gap-3 px-4 py-2.5 hover:bg-slate-50 dark:hover:bg-slate-800/60"
                    >
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-sm font-medium text-slate-800 dark:text-slate-100">
                          {row.ticketNumber} · {row.title}
                        </span>
                        <span className="mt-0.5 block text-[11px] text-slate-500 dark:text-slate-400">
                          cycle {row.cycle} · detected {formatDateTimeShort(row.detectedAt)}
                        </span>
                      </span>
                      <PriorityBadge priority={row.priority} />
                      <span
                        className={`shrink-0 rounded-full px-2 py-0.5 text-[10px] font-semibold ${kind.className}`}
                      >
                        {kind.label}
                      </span>
                    </Link>
                  </li>
                )
              })}
            </ul>
          )}
        </Card>

        {isAdmin && (
          <Card>
            <CardHeader
              title={
                <span className="flex items-center gap-1.5">
                  <Users className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                  Engineer workload
                </span>
              }
              subtitle="Open vs resolved per engineer in range"
            />
            {workload.isPending ? (
              <div className="space-y-2 p-4">
                {[0, 1, 2].map((i) => (
                  <Skeleton key={i} className="h-10 w-full" />
                ))}
              </div>
            ) : workload.isError ? (
              <ErrorState
                message={(workload.error as Error).message}
                onRetry={() => void workload.refetch()}
              />
            ) : !workload.data || workload.data.length === 0 ? (
              <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
                No workload data in this range.
              </p>
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-sm">
                  <thead>
                    <tr className="border-b border-slate-100 text-left text-[11px] uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                      <th className="px-4 py-2 font-medium">Engineer</th>
                      <th className="px-2 py-2 text-right font-medium">Open</th>
                      <th className="px-2 py-2 text-right font-medium">Resolved</th>
                      <th className="px-4 py-2 text-right font-medium">Breached</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                    {workload.data.map((row) => (
                      <tr key={row.userId}>
                        <td className="max-w-40 truncate px-4 py-2 text-slate-700 dark:text-slate-200">
                          {row.name}
                        </td>
                        <td className="px-2 py-2 text-right tabular-nums text-slate-700 dark:text-slate-200">
                          {row.openCount}
                        </td>
                        <td className="px-2 py-2 text-right tabular-nums text-slate-700 dark:text-slate-200">
                          {row.resolvedCount}
                        </td>
                        <td
                          className={`px-4 py-2 text-right tabular-nums ${
                            row.breachedCount > 0
                              ? 'font-medium text-red-600 dark:text-red-400'
                              : 'text-slate-500 dark:text-slate-400'
                          }`}
                        >
                          {row.breachedCount}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Card>
        )}
      </div>

      {/* ---- recent ---- */}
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
