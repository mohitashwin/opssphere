import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Clock, Info, Save } from 'lucide-react'
import { listSlaPolicies, updateSlaPolicy } from '../services/sla'
import { useToast } from '../hooks/useToast'
import { ApiError } from '../services/api'
import { Card } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Badge, PriorityBadge } from '../components/ui/Badge'
import { ErrorState, TableSkeleton } from '../components/ui/States'
import { formatDateTimeShort } from '../utils/format'

const MIN_MINUTES = 1
const MAX_MINUTES = 43_200

function formatMinutes(minutes: number): string {
  if (minutes < 60) return `${minutes} min`
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  if (m === 0) return `${h} h`
  return `${h} h ${m} min`
}

function parseDraft(value: string): number | null {
  if (!/^\d+$/.test(value.trim())) return null
  const n = Number(value.trim())
  if (n < MIN_MINUTES || n > MAX_MINUTES) return null
  return n
}

export function AdminSlaPage() {
  const queryClient = useQueryClient()
  const { toast } = useToast()

  const policies = useQuery({
    queryKey: ['sla-policies'],
    queryFn: listSlaPolicies,
  })

  // Untouched rows fall back to the server value; a saved row drops its
  // draft so the freshly fetched value shows again.
  const [drafts, setDrafts] = useState<Record<number, string>>({})

  const updateMutation = useMutation({
    mutationFn: ({ id, resolutionMinutes }: { id: number; resolutionMinutes: number }) =>
      updateSlaPolicy(id, resolutionMinutes),
    onSuccess: (updated) => {
      setDrafts((prev) => {
        const next = { ...prev }
        delete next[updated.id]
        return next
      })
      toast('success', `SLA target for ${updated.priority} set to ${formatMinutes(updated.resolutionMinutes)}`)
      void queryClient.invalidateQueries({ queryKey: ['sla-policies'] })
    },
    onError: (e) => {
      toast(
        'error',
        e instanceof ApiError
          ? e.message || 'Unable to update the SLA policy.'
          : 'Unable to update the SLA policy.',
      )
    },
  })

  const data = policies.data

  return (
    <div className="mx-auto max-w-4xl px-4 py-6 sm:px-6">
      <div className="mb-4">
        <h1 className="flex items-center gap-2 text-xl font-semibold text-slate-900 dark:text-slate-100">
          <Clock className="h-5 w-5 text-slate-400" aria-hidden="true" />
          SLA policies
        </h1>
        <p className="mt-0.5 text-sm text-slate-500 dark:text-slate-400">
          Resolution targets per priority
        </p>
      </div>

      <Card className="mb-4 flex items-start gap-2.5 p-3">
        <Info className="mt-0.5 h-4 w-4 shrink-0 text-sky-500" aria-hidden="true" />
        <p className="text-xs leading-relaxed text-slate-600 dark:text-slate-300">
          Updates apply to incidents created or reopened <strong>after</strong> the change —
          existing deadlines are never rewritten (FR-S6). Every update is recorded in the
          audit log. Range: {MIN_MINUTES}–{MAX_MINUTES} minutes (up to 30 days).
        </p>
      </Card>

      <Card>
        <div className="overflow-x-auto">
          <table className="w-full min-w-[36rem] text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs font-medium uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                <th scope="col" className="px-4 py-2.5">
                  Priority
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Target (minutes)
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Duration
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Status
                </th>
                <th scope="col" className="px-4 py-2.5">
                  Updated
                </th>
                <th scope="col" className="px-4 py-2.5 text-right">
                  Actions
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
              {policies.isPending ? (
                <tr>
                  <td colSpan={6}>
                    <TableSkeleton rows={4} cols={6} />
                  </td>
                </tr>
              ) : policies.isError ? (
                <tr>
                  <td colSpan={6}>
                    <ErrorState
                      message={(policies.error as Error).message}
                      onRetry={() => void policies.refetch()}
                    />
                  </td>
                </tr>
              ) : data && data.length > 0 ? (
                data.map((policy) => {
                  const draft = drafts[policy.id] ?? String(policy.resolutionMinutes)
                  const parsed = parseDraft(draft)
                  const dirty = parsed !== null && parsed !== policy.resolutionMinutes
                  const invalid = draft !== '' && parsed === null
                  return (
                    <tr key={policy.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/50">
                      <td className="px-4 py-3">
                        <PriorityBadge priority={policy.priority} />
                      </td>
                      <td className="px-4 py-3">
                        <input
                          type="number"
                          min={MIN_MINUTES}
                          max={MAX_MINUTES}
                          value={draft}
                          aria-label={`Resolution minutes for ${policy.priority}`}
                          onChange={(e) =>
                            setDrafts((d) => ({ ...d, [policy.id]: e.target.value }))
                          }
                          className={`w-28 rounded-md border bg-white px-2 py-1.5 text-sm tabular-nums text-slate-900 focus:outline-2 focus:outline-sky-500/30 dark:bg-slate-900 dark:text-slate-100 ${
                            invalid
                              ? 'border-red-400 dark:border-red-600'
                              : 'border-slate-300 dark:border-slate-600'
                          }`}
                        />
                        {invalid && (
                          <p className="mt-1 text-xs font-medium text-red-600 dark:text-red-400">
                            Enter {MIN_MINUTES}–{MAX_MINUTES}
                          </p>
                        )}
                      </td>
                      <td className="px-4 py-3 text-sm text-slate-600 dark:text-slate-300">
                        {parsed !== null ? formatMinutes(parsed) : '—'}
                      </td>
                      <td className="px-4 py-3">
                        {policy.active ? (
                          <Badge tone="emerald">Active</Badge>
                        ) : (
                          <Badge tone="slate">Inactive</Badge>
                        )}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 text-xs tabular-nums text-slate-500 dark:text-slate-400">
                        {formatDateTimeShort(policy.updatedAt)}
                      </td>
                      <td className="px-4 py-3 text-right">
                        <Button
                          size="sm"
                          loading={updateMutation.isPending && updateMutation.variables?.id === policy.id}
                          disabled={!dirty || updateMutation.isPending}
                          onClick={() =>
                            parsed !== null &&
                            updateMutation.mutate({
                              id: policy.id,
                              resolutionMinutes: parsed,
                            })
                          }
                        >
                          <Save className="h-3.5 w-3.5" aria-hidden="true" />
                          Save
                        </Button>
                      </td>
                    </tr>
                  )
                })
              ) : (
                <tr>
                  <td colSpan={6}>
                    <p className="px-4 py-8 text-center text-sm text-slate-500 dark:text-slate-400">
                      No SLA policies found.
                    </p>
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </Card>
    </div>
  )
}

export default AdminSlaPage
