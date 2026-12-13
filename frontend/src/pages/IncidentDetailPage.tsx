import { useMemo, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  ArrowRight,
  CheckCircle2,
  Clock,
  History as HistoryIcon,
  MessageSquare,
  Pencil,
  PlayCircle,
  RotateCcw,
  Send,
  UserPlus,
  XCircle,
} from 'lucide-react'
import {
  addComment,
  assignIncident,
  getIncident,
  listComments,
  listHistory,
  transitionIncident,
} from '../services/incidents'
import { listUsers } from '../services/users'
import { hasRole, useAuth } from '../hooks/useAuth'
import { useNow } from '../hooks/useNow'
import { useToast } from '../hooks/useToast'
import { ApiError } from '../services/api'
import { Card, CardBody, CardHeader } from '../components/ui/Card'
import { Button } from '../components/ui/Button'
import { Badge, PriorityBadge, StatusBadge } from '../components/ui/Badge'
import { Modal } from '../components/ui/Modal'
import { Textarea, Select } from '../components/ui/Form'
import { ErrorState, Spinner } from '../components/ui/States'
import { formatDate, formatDateTimeShort, slaRemaining } from '../utils/format'

const REOPEN_WINDOW_HOURS = 72

function Title({ children }: { children: React.ReactNode }) {
  return (
    <div className="mb-4 flex flex-wrap items-center gap-2">
      {children}
    </div>
  )
}

export function IncidentDetailPage() {
  const { ticket = '' } = useParams()
  const { user } = useAuth()
  const queryClient = useQueryClient()
  const { toast } = useToast()
  const now = useNow(30_000)

  const [dialog, setDialog] = useState<null | 'assign' | 'resolve' | 'close' | 'reopen' | 'reopenClosed'>(null)
  const [resolutionNote, setResolutionNote] = useState('')
  const [noteError, setNoteError] = useState<string | null>(null)
  const [assigneeId, setAssigneeId] = useState('')
  const [commentBody, setCommentBody] = useState('')
  const [commentKind, setCommentKind] = useState<'NOTE' | 'TROUBLESHOOTING'>('NOTE')
  const [commentError, setCommentError] = useState<string | null>(null)

  const incident = useQuery({
    queryKey: ['incident', ticket],
    queryFn: () => getIncident(ticket),
    refetchInterval: 15_000,
  })
  const comments = useQuery({
    queryKey: ['comments', ticket],
    queryFn: () => listComments(ticket),
    refetchInterval: 30_000,
  })
  const history = useQuery({
    queryKey: ['history', ticket],
    queryFn: () => listHistory(ticket),
    refetchInterval: 30_000,
  })

  const isAdmin = hasRole(user, 'ADMIN')

  // Assignable users for the ADMIN assignment dialog (only fetched when open).
  const assignableUsers = useQuery({
    queryKey: ['users', 'assignable'],
    queryFn: async () => {
      const page = await listUsers({ size: 100 })
      return page.content.filter(
        (u) =>
          u.enabled &&
          (u.roles.includes('ENGINEER') || u.roles.includes('ADMIN')),
      )
    },
    enabled: dialog === 'assign' && isAdmin,
    staleTime: 60_000,
  })

  const invalidateAll = async () => {
    await queryClient.invalidateQueries({ queryKey: ['incident', ticket] })
    await queryClient.invalidateQueries({ queryKey: ['comments', ticket] })
    await queryClient.invalidateQueries({ queryKey: ['history', ticket] })
    await queryClient.invalidateQueries({ queryKey: ['incidents'] })
  }

  const onError = async (e: unknown) => {
    if (e instanceof ApiError) {
      if (e.code === 'CONFLICT') {
        // Optimistic-lock conflict: reload the latest state so the user can
        // re-apply the action (refresh-and-retry).
        toast('error', 'Someone else updated this incident — the latest version has been loaded. Please try again.')
        await invalidateAll()
      } else if (e.code === 'REOPEN_WINDOW_EXPIRED') {
        toast('error', `The ${REOPEN_WINDOW_HOURS}-hour reopen window has expired. An administrator can still reopen this incident.`)
        await invalidateAll()
      } else if (e.code === 'INVALID_TRANSITION') {
        toast('error', e.message)
        await invalidateAll()
      } else {
        toast('error', e.message)
      }
    } else {
      toast('error', 'The action failed. Please try again.')
    }
  }

  const transitionMutation = useMutation({
    mutationFn: (body: { to: string; resolutionNote?: string; expectedVersion: number }) =>
      transitionIncident(ticket, body),
    onSuccess: async (data) => {
      queryClient.setQueryData(['incident', ticket], data)
      await invalidateAll()
      toast('success', `Status changed to ${data.status.replace('_', ' ').toLowerCase()}`)
      setDialog(null)
      setResolutionNote('')
      setNoteError(null)
    },
    onError,
  })

  const assignMutation = useMutation({
    mutationFn: (body: { assigneeId: number | null; expectedVersion: number }) =>
      assignIncident(ticket, body),
    onSuccess: async (data) => {
      queryClient.setQueryData(['incident', ticket], data)
      await invalidateAll()
      toast('success', data.assigneeName ? `Assigned to ${data.assigneeName}` : 'Unassigned')
      setDialog(null)
    },
    onError,
  })

  const commentMutation = useMutation({
    mutationFn: (body: { body: string; kind: 'NOTE' | 'TROUBLESHOOTING' }) =>
      addComment(ticket, body),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ['comments', ticket] })
      setCommentBody('')
      setCommentError(null)
      toast('success', 'Comment added')
    },
    onError: (e) => {
      if (e instanceof ApiError) setCommentError(e.message)
      else setCommentError('Unable to add comment.')
    },
  })

  // ---- action availability (server remains the authority) -----------------
  const actions = useMemo(() => {
    const data = incident.data
    if (!data || !user) return []
    const isAdminActor = hasRole(user, 'ADMIN')
    const isReporter = data.reporterId === user.id
    const isAssigneeActor =
      data.assigneeId === user.id && hasRole(user, 'ENGINEER', 'ADMIN')

    type Action = {
      key: string
      label: string
      icon: typeof PlayCircle
      variant: 'primary' | 'secondary' | 'danger'
      onClick: () => void
    }
    const list: Action[] = []

    if (isAdminActor && (data.status === 'OPEN' || data.status === 'ASSIGNED')) {
      list.push({
        key: 'assign',
        label: data.status === 'OPEN' ? 'Assign' : 'Reassign / unassign',
        icon: UserPlus,
        variant: 'primary',
        onClick: () => {
          setAssigneeId('')
          setDialog('assign')
        },
      })
    }
    if (data.status === 'ASSIGNED' && (isAdminActor || isAssigneeActor)) {
      list.push({
        key: 't3',
        label: 'Start work',
        icon: PlayCircle,
        variant: 'primary',
        onClick: () => transitionMutation.mutate({ to: 'IN_PROGRESS', expectedVersion: data.version }),
      })
    }
    if (data.status === 'IN_PROGRESS' && (isAdminActor || isAssigneeActor)) {
      list.push({
        key: 't4',
        label: 'Resolve',
        icon: CheckCircle2,
        variant: 'primary',
        onClick: () => {
          setResolutionNote('')
          setNoteError(null)
          setDialog('resolve')
        },
      })
    }
    if (data.status === 'RESOLVED' && isAdminActor) {
      list.push({
        key: 't6',
        label: 'Close',
        icon: XCircle,
        variant: 'secondary',
        onClick: () => setDialog('close'),
      })
    }
    if (data.status === 'RESOLVED' && !isAdminActor && isReporter) {
      const resolvedAt = data.resolvedAt ? new Date(data.resolvedAt).getTime() : 0
      const withinWindow = resolvedAt > 0 && now < resolvedAt + REOPEN_WINDOW_HOURS * 3600_000
      if (withinWindow) {
        list.push({
          key: 't5',
          label: 'Reopen',
          icon: RotateCcw,
          variant: 'secondary',
          onClick: () => setDialog('reopen'),
        })
      }
    }
    if (data.status === 'RESOLVED' && isAdminActor) {
      // ADMIN can also reopen a resolved incident (T5) at any time.
      list.push({
        key: 't5',
        label: 'Reopen',
        icon: RotateCcw,
        variant: 'secondary',
        onClick: () => setDialog('reopen'),
      })
    }
    if (data.status === 'CLOSED' && isAdminActor) {
      list.push({
        key: 't7',
        label: 'Reopen from closed',
        icon: RotateCcw,
        variant: 'secondary',
        onClick: () => setDialog('reopenClosed'),
      })
    }
    return list
  }, [incident.data, user, now, transitionMutation])

  const canComment = user !== null
  const canTroubleshoot = hasRole(user, 'ENGINEER', 'ADMIN')

  const submitComment = (e: FormEvent) => {
    e.preventDefault()
    if (commentMutation.isPending) return
    const body = commentBody.trim()
    if (!body) {
      setCommentError('Comment cannot be empty.')
      return
    }
    commentMutation.mutate({ body, kind: commentKind })
  }

  const latestResolution = history.data
    ?.filter((h) => h.action === 'STATUS' && h.toStatus === 'RESOLVED')
    .at(-1)

  if (incident.isPending) return <Spinner label="Loading incident" />
  if (incident.isError) {
    return (
      <div className="mx-auto max-w-4xl px-4 py-6">
        <Card>
          <ErrorState
            message={(incident.error as Error).message}
            onRetry={() => void incident.refetch()}
          />
        </Card>
      </div>
    )
  }

  const data = incident.data
  const canEdit =
    (data.reporterId === user?.id || hasRole(user, 'ADMIN')) &&
    ['OPEN', 'ASSIGNED', 'IN_PROGRESS'].includes(data.status)

  const submitResolve = (e: FormEvent) => {
    e.preventDefault()
    if (transitionMutation.isPending) return
    const note = resolutionNote.trim()
    if (!note) {
      setNoteError('A resolution note is required.')
      return
    }
    setNoteError(null)
    transitionMutation.mutate({ to: 'RESOLVED', resolutionNote: note, expectedVersion: data.version })
  }

  const sla = slaRemaining(data.slaDeadline, now)

  return (
    <div className="mx-auto max-w-6xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex items-center gap-2 text-sm text-slate-500 dark:text-slate-400">
        <Link to="/incidents" className="hover:text-sky-600 dark:hover:text-sky-400">
          Incidents
        </Link>
        <span aria-hidden="true">/</span>
        <span className="text-slate-700 dark:text-slate-200">{data.ticketNumber}</span>
      </div>

      <Title>
        <span className="text-sm font-medium text-slate-500 dark:text-slate-400">
          {data.ticketNumber}
        </span>
        <StatusBadge status={data.status} />
        <PriorityBadge priority={data.priority} />
        <Badge>{data.categoryName}</Badge>
        <span className="ml-auto flex flex-wrap items-center gap-2">
          {canEdit && (
            <Link to={`/incidents/${data.ticketNumber}/edit`}>
              <Button variant="secondary" size="sm">
                <Pencil className="h-3.5 w-3.5" aria-hidden="true" />
                Edit
              </Button>
            </Link>
          )}
          {actions.map((a) => (
            <Button
              key={a.key}
              variant={a.variant}
              size="sm"
              onClick={a.onClick}
              loading={
                (a.key === 'assign' && assignMutation.isPending) ||
                (a.key === 'resolve' && transitionMutation.isPending) ||
                (['t3', 't5', 't6', 't7'].includes(a.key) && transitionMutation.isPending)
              }
            >
              <a.icon className="h-3.5 w-3.5" aria-hidden="true" />
              {a.label}
            </Button>
          ))}
        </span>
      </Title>

      <h1 className="text-xl font-semibold text-slate-900 dark:text-slate-100">{data.title}</h1>

      <div className="mt-5 grid gap-5 lg:grid-cols-3">
        <div className="space-y-5 lg:col-span-2">
          <Card>
            <CardHeader title="Description" />
            <CardBody>
              <p className="whitespace-pre-wrap text-sm leading-6 text-slate-700 dark:text-slate-200">
                {data.description}
              </p>
            </CardBody>
          </Card>

          {(data.resolvedAt || latestResolution) && (
            <Card>
              <CardHeader
                title={
                  <span className="flex items-center gap-1.5">
                    <CheckCircle2 className="h-3.5 w-3.5 text-emerald-500" aria-hidden="true" />
                    Resolution
                  </span>
                }
                subtitle={data.resolvedAt ? `Resolved ${formatDate(data.resolvedAt)}` : undefined}
              />
              <CardBody>
                <p className="text-sm text-slate-700 dark:text-slate-200">
                  {latestResolution?.details ?? 'Resolved.'}
                </p>
              </CardBody>
            </Card>
          )}

          <Card>
            <CardHeader
              title={
                <span className="flex items-center gap-1.5">
                  <MessageSquare className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                  Comments
                </span>
              }
              subtitle={
                canTroubleshoot
                  ? 'Notes are visible to everyone; troubleshooting notes are internal (engineers and admins).'
                  : 'Notes are visible to everyone on this incident.'
              }
            />
            {comments.isPending ? (
              <Spinner label="Loading comments" />
            ) : comments.isError ? (
              <ErrorState message={(comments.error as Error).message} onRetry={() => void comments.refetch()} />
            ) : comments.data && comments.data.length > 0 ? (
              <ul className="divide-y divide-slate-100 dark:divide-slate-800">
                {comments.data.map((c) => (
                  <li key={c.id} className="px-4 py-3">
                    <div className="flex flex-wrap items-center gap-2 text-xs">
                      <span className="font-medium text-slate-800 dark:text-slate-100">
                        {c.authorName}
                      </span>
                      {c.kind === 'TROUBLESHOOTING' ? (
                        <Badge tone="indigo">Troubleshooting</Badge>
                      ) : (
                        <Badge tone="slate">Note</Badge>
                      )}
                      <span className="text-slate-400 dark:text-slate-500">
                        {formatDateTimeShort(c.createdAt)}
                      </span>
                    </div>
                    <p className="mt-1 whitespace-pre-wrap text-sm text-slate-700 dark:text-slate-200">
                      {c.body}
                    </p>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="px-4 py-6 text-center text-sm text-slate-500 dark:text-slate-400">
                No comments yet.
              </p>
            )}
            {canComment && (
              <form onSubmit={submitComment} className="border-t border-slate-200 px-4 py-3 dark:border-slate-800">
                <label htmlFor="new-comment" className="sr-only">
                  Add a comment
                </label>
                <textarea
                  id="new-comment"
                  value={commentBody}
                  onChange={(e) => {
                    setCommentBody(e.target.value)
                    setCommentError(null)
                  }}
                  rows={2}
                  maxLength={2000}
                  placeholder="Add a comment…"
                  className="w-full rounded-md border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-900 placeholder:text-slate-400 focus:border-sky-500 focus:outline-2 focus:outline-sky-500/30 dark:border-slate-600 dark:bg-slate-900 dark:text-slate-100 dark:placeholder:text-slate-500"
                />
                {commentError && (
                  <p role="alert" className="mt-1 text-xs font-medium text-red-600 dark:text-red-400">
                    {commentError}
                  </p>
                )}
                <div className="mt-2 flex flex-wrap items-center justify-between gap-2">
                  {canTroubleshoot ? (
                    <div className="flex items-center gap-2">
                      <label htmlFor="comment-kind" className="text-xs text-slate-500 dark:text-slate-400">
                        Kind
                      </label>
                      <select
                        id="comment-kind"
                        value={commentKind}
                        onChange={(e) => setCommentKind(e.target.value as 'NOTE' | 'TROUBLESHOOTING')}
                        className="rounded-md border border-slate-300 bg-white px-2 py-1 text-xs dark:border-slate-600 dark:bg-slate-900 dark:text-slate-100"
                      >
                        <option value="NOTE">Note (visible to reporter)</option>
                        <option value="TROUBLESHOOTING">Troubleshooting (internal)</option>
                      </select>
                    </div>
                  ) : (
                    <span />
                  )}
                  <Button type="submit" size="sm" loading={commentMutation.isPending}>
                    <Send className="h-3.5 w-3.5" aria-hidden="true" />
                    Add comment
                  </Button>
                </div>
              </form>
            )}
          </Card>

          <Card>
            <CardHeader
              title={
                <span className="flex items-center gap-1.5">
                  <HistoryIcon className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                  Activity history
                </span>
              }
              subtitle="Every create, assignment, status change and edit"
            />
            {history.isPending ? (
              <Spinner label="Loading history" />
            ) : history.isError ? (
              <ErrorState message={(history.error as Error).message} onRetry={() => void history.refetch()} />
            ) : (
              <ol className="relative ml-5 space-y-4 border-l border-slate-200 px-4 py-4 dark:border-slate-800">
                {[...(history.data ?? [])].reverse().map((h) => (
                  <li key={h.id} className="relative">
                    <span
                      className="absolute -left-[1.4rem] top-1.5 h-2 w-2 rounded-full bg-sky-500 ring-4 ring-white dark:ring-slate-900"
                      aria-hidden="true"
                    />
                    <div className="flex flex-wrap items-center gap-2 text-xs">
                      <span className="font-medium text-slate-800 dark:text-slate-100">
                        {h.actorName ?? 'System'}
                      </span>
                      <Badge tone={h.action === 'CREATE' ? 'blue' : h.action === 'STATUS' ? 'amber' : 'slate'}>
                        {h.action === 'STATUS'
                          ? h.fromStatus && h.toStatus
                            ? `${h.fromStatus.replace('_', ' ')} → ${h.toStatus.replace('_', ' ')}`
                            : String(h.toStatus ?? '').replace('_', ' ')
                          : h.action}
                      </Badge>
                      <span className="text-slate-400 dark:text-slate-500">
                        {formatDateTimeShort(h.createdAt)}
                      </span>
                    </div>
                    {h.details && (
                      <p className="mt-1 text-xs text-slate-600 dark:text-slate-300">{h.details}</p>
                    )}
                  </li>
                ))}
              </ol>
            )}
          </Card>
        </div>

        <div className="space-y-5">
          <Card>
            <CardHeader
              title={
                <span className="flex items-center gap-1.5">
                  <Clock className="h-3.5 w-3.5 text-slate-400" aria-hidden="true" />
                  SLA
                </span>
              }
            />
            <CardBody className="space-y-3">
              <div>
                <p className="text-xs font-medium text-slate-500 dark:text-slate-400">
                  Time remaining
                </p>
                <p
                  className={`mt-0.5 text-lg font-semibold tabular-nums ${
                    sla.overdue
                      ? 'text-red-600 dark:text-red-400'
                      : sla.urgent
                        ? 'text-amber-600 dark:text-amber-400'
                        : 'text-slate-900 dark:text-slate-100'
                  }`}
                >
                  {sla.text}
                </p>
              </div>
              <div className="grid grid-cols-1 gap-2 text-xs">
                <div className="flex justify-between gap-2">
                  <span className="text-slate-500 dark:text-slate-400">Deadline</span>
                  <span className="font-medium text-slate-700 dark:text-slate-200">
                    {formatDate(data.slaDeadline)}
                  </span>
                </div>
                <div className="flex justify-between gap-2">
                  <span className="text-slate-500 dark:text-slate-400">Original deadline</span>
                  <span className="font-medium text-slate-700 dark:text-slate-200">
                    {formatDate(data.originalSlaDeadline)}
                  </span>
                </div>
                <div className="flex justify-between gap-2">
                  <span className="text-slate-500 dark:text-slate-400">Target resolution</span>
                  <span className="font-medium text-slate-700 dark:text-slate-200">
                    {Math.round(data.slaResolutionMinutes / 60)}h
                  </span>
                </div>
                {data.resolvedAt && (
                  <div className="flex justify-between gap-2">
                    <span className="text-slate-500 dark:text-slate-400">Paused since</span>
                    <span className="font-medium text-slate-700 dark:text-slate-200">
                      {formatDate(data.resolvedAt)}
                    </span>
                  </div>
                )}
              </div>
            </CardBody>
          </Card>

          <Card>
            <CardHeader title="Details" />
            <CardBody className="space-y-2.5 text-xs">
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Reporter</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">
                  {data.reporterName}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Assignee</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">
                  {data.assigneeName ?? 'Unassigned'}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Category</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">
                  {data.categoryName}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Created</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">
                  {formatDate(data.createdAt)}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Updated</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">
                  {formatDate(data.updatedAt)}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span className="text-slate-500 dark:text-slate-400">Version</span>
                <span className="font-medium text-slate-700 dark:text-slate-200">{data.version}</span>
              </div>
            </CardBody>
          </Card>

          <Card>
            <CardHeader title="Workflow" subtitle="Approved T1–T7 lifecycle" />
            <CardBody>
              <p className="text-xs leading-5 text-slate-500 dark:text-slate-400">
                Actions shown above reflect your role and the current status. The server always
                has the final say — if a rule changed, the server's response wins.
              </p>
              <Link
                to="/incidents"
                className="mt-3 inline-flex items-center gap-1 text-xs font-medium text-sky-600 hover:text-sky-700 dark:text-sky-400"
              >
                Back to list
                <ArrowRight className="h-3 w-3" aria-hidden="true" />
              </Link>
            </CardBody>
          </Card>
        </div>
      </div>

      {/* Assign / reassign (ADMIN) — T1 via /assignee, reassign, T2 unassign */}
      <Modal
        open={dialog === 'assign'}
        title={data.status === 'OPEN' ? 'Assign incident' : 'Change assignment'}
        description={
          data.status === 'OPEN'
            ? 'Assigning moves this incident to ASSIGNED (T1).'
            : 'Choose a new assignee, or unassign to return it to OPEN (T2).'
        }
        onClose={() => setDialog(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDialog(null)} disabled={assignMutation.isPending}>
              Cancel
            </Button>
            {data.status === 'ASSIGNED' && (
              <Button
                variant="secondary"
                loading={assignMutation.isPending}
                onClick={() =>
                  assignMutation.mutate({ assigneeId: null, expectedVersion: data.version })
                }
              >
                Unassign
              </Button>
            )}
            <Button
              loading={assignMutation.isPending}
              disabled={!assigneeId}
              onClick={() =>
                assignMutation.mutate({
                  assigneeId: Number(assigneeId),
                  expectedVersion: data.version,
                })
              }
            >
              {data.status === 'OPEN' ? 'Assign' : 'Reassign'}
            </Button>
          </>
        }
      >
        {assignableUsers.isPending ? (
          <Spinner label="Loading users" />
        ) : (
          <Select
            label="Assignee"
            value={assigneeId}
            onChange={(e) => setAssigneeId(e.target.value)}
            hint="Engineers and administrators only"
          >
            <option value="">Select a user…</option>
            {assignableUsers.data?.map((u) => (
              <option key={u.id} value={String(u.id)}>
                {u.firstName} {u.lastName} — {u.roles.join(', ')}
              </option>
            ))}
          </Select>
        )}
      </Modal>

      {/* Resolve (T4) — resolution note required */}
      <Modal
        open={dialog === 'resolve'}
        title="Resolve incident"
        description="A resolution note is required and will be stored in the activity history."
        onClose={() => setDialog(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDialog(null)} disabled={transitionMutation.isPending}>
              Cancel
            </Button>
            <Button
              onClick={(e) => submitResolve(e as unknown as FormEvent)}
              loading={transitionMutation.isPending}
            >
              Resolve
            </Button>
          </>
        }
      >
        <form onSubmit={submitResolve}>
          <Textarea
            label="Resolution note"
            required
            maxLength={2000}
            value={resolutionNote}
            onChange={(e) => {
              setResolutionNote(e.target.value)
              setNoteError(null)
            }}
            error={noteError ?? undefined}
            placeholder="Describe the fix or workaround applied…"
          />
          <button type="submit" className="hidden" aria-hidden="true" tabIndex={-1} />
        </form>
      </Modal>

      {/* Close (T6) */}
      <Modal
        open={dialog === 'close'}
        title="Close incident"
        description="Closing marks the incident as fully handled. Administrators can reopen it later (T7)."
        onClose={() => setDialog(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDialog(null)} disabled={transitionMutation.isPending}>
              Cancel
            </Button>
            <Button
              variant="danger"
              loading={transitionMutation.isPending}
              onClick={() =>
                transitionMutation.mutate({ to: 'CLOSED', expectedVersion: data.version })
              }
            >
              Close incident
            </Button>
          </>
        }
      >
        <p className="text-sm text-slate-600 dark:text-slate-300">
          Close <span className="font-medium">{data.ticketNumber}</span>?
        </p>
      </Modal>

      {/* Reopen resolved (T5) */}
      <Modal
        open={dialog === 'reopen'}
        title="Reopen incident"
        description="The incident returns to IN_PROGRESS and the SLA deadline shifts by the time it spent resolved."
        onClose={() => setDialog(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDialog(null)} disabled={transitionMutation.isPending}>
              Cancel
            </Button>
            <Button
              loading={transitionMutation.isPending}
              onClick={() =>
                transitionMutation.mutate({ to: 'IN_PROGRESS', expectedVersion: data.version })
              }
            >
              Reopen
            </Button>
          </>
        }
      >
        <p className="text-sm text-slate-600 dark:text-slate-300">
          Reopen <span className="font-medium">{data.ticketNumber}</span> for further work?
        </p>
      </Modal>

      {/* Reopen closed (T7) */}
      <Modal
        open={dialog === 'reopenClosed'}
        title="Reopen from closed"
        description="The incident returns to OPEN with no assignee; the SLA deadline shifts by the time it spent closed."
        onClose={() => setDialog(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setDialog(null)} disabled={transitionMutation.isPending}>
              Cancel
            </Button>
            <Button
              loading={transitionMutation.isPending}
              onClick={() =>
                transitionMutation.mutate({ to: 'OPEN', expectedVersion: data.version })
              }
            >
              Reopen
            </Button>
          </>
        }
      >
        <p className="text-sm text-slate-600 dark:text-slate-300">
          Reopen <span className="font-medium">{data.ticketNumber}</span>? It will return to OPEN
          and the current assignee will be cleared.
        </p>
      </Modal>
    </div>
  )
}

export default IncidentDetailPage
