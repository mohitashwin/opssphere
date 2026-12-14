// Incident action availability — a pure, fully typed mirror of the T1–T7
// rules (REQUIREMENTS §4.4). It only decides which buttons to show; the
// server re-validates actor, status pair, reopen window and version on every
// request and remains the authority (a stale UI can never bypass a rule).

import type { IncidentStatus } from '../types/api'

/** Reporter reopen window after resolution, in hours (FR-S7 / T5). */
export const REOPEN_WINDOW_HOURS = 72

export const REOPEN_WINDOW_MS = REOPEN_WINDOW_HOURS * 60 * 60 * 1000

/** The signed-in actor: id plus every role the account holds. */
export interface Actor {
  id: number
  roles: readonly string[]
}

/** The subset of incident state the rules depend on. */
export interface IncidentFacts {
  status: IncidentStatus
  reporterId: number
  assigneeId: number | null
  /** ISO timestamp of the latest resolution, or null when never resolved. */
  resolvedAt: string | null
}

/**
 * Which T-rule an action performs. T1/T2 execute through the assignee
 * endpoint (assignment is not a status transition endpoint call); T3–T7
 * execute through the transition endpoint. REASSIGN is the ASSIGNED→ASSIGNED
 * assignment change that accompanies T2 in the assignment dialog.
 */
export type ActionRule = 'T1' | 'T2' | 'T3' | 'T4' | 'T5' | 'T6' | 'T7' | 'REASSIGN'

export type ActionKey = 'assign' | 'reassign' | 't2' | 't3' | 't4' | 't5' | 't6' | 't7'

export interface IncidentAction {
  /** Stable key the UI maps to icons and click handlers. */
  key: ActionKey
  rule: ActionRule
  label: string
  /** Status after a successful action (null only where not applicable). */
  to: IncidentStatus
  /** Which backend endpoint performs the action. */
  via: 'assignee' | 'transition'
  variant: 'primary' | 'secondary' | 'danger'
}

// --------------------------------------------------------------- primitives

export function hasRole(actor: Actor, role: string): boolean {
  return actor.roles.includes(role)
}

/** True when the actor holds any of the given roles (multi-role accounts). */
export function hasAnyRole(actor: Actor, ...roles: string[]): boolean {
  return roles.some((r) => actor.roles.includes(r))
}

export function isAdmin(actor: Actor): boolean {
  return hasRole(actor, 'ADMIN')
}

export function isReporter(incident: IncidentFacts, actor: Actor): boolean {
  return incident.reporterId === actor.id
}

export function isAssignee(incident: IncidentFacts, actor: Actor): boolean {
  return incident.assigneeId !== null && incident.assigneeId === actor.id
}

/**
 * T5 reporter window: allowed while `now <= resolvedAt + 72h` — the backend
 * rejects only when `now.isAfter(resolvedAt + window)`, so the exact
 * boundary instant is still inside the window.
 */
export function withinReopenWindow(
  resolvedAt: string | null,
  nowMs: number,
): boolean {
  if (resolvedAt === null) return false
  const resolvedMs = Date.parse(resolvedAt)
  if (Number.isNaN(resolvedMs)) return false
  return nowMs <= resolvedMs + REOPEN_WINDOW_MS
}

/**
 * T3/T4 actor rule: any administrator, or the assigned engineer when the
 * account also holds ENGINEER (mirrors IncidentService#requireAssigneeActor).
 */
export function canActAsAssignee(incident: IncidentFacts, actor: Actor): boolean {
  if (isAdmin(actor)) return true
  return isAssignee(incident, actor) && hasRole(actor, 'ENGINEER')
}

// ------------------------------------------------------------ the T1–T7 map

/**
 * Actions available to `actor` for `incident` at `nowMs`, in UI order.
 * Assignment actions come first, then T3…T7.
 */
export function availableActions(
  incident: IncidentFacts,
  actor: Actor,
  nowMs: number,
): IncidentAction[] {
  const actions: IncidentAction[] = []
  const admin = isAdmin(actor)

  if (admin && incident.status === 'OPEN') {
    actions.push({
      key: 'assign',
      rule: 'T1',
      label: 'Assign',
      to: 'ASSIGNED',
      via: 'assignee',
      variant: 'primary',
    })
  }

  if (admin && incident.status === 'ASSIGNED') {
    actions.push({
      key: 'reassign',
      rule: 'REASSIGN',
      label: 'Reassign / unassign',
      to: 'ASSIGNED',
      via: 'assignee',
      variant: 'primary',
    })
    actions.push({
      key: 't2',
      rule: 'T2',
      label: 'Unassign',
      to: 'OPEN',
      via: 'assignee',
      variant: 'secondary',
    })
  }

  if (incident.status === 'ASSIGNED' && canActAsAssignee(incident, actor)) {
    actions.push({
      key: 't3',
      rule: 'T3',
      label: 'Start work',
      to: 'IN_PROGRESS',
      via: 'transition',
      variant: 'primary',
    })
  }

  if (incident.status === 'IN_PROGRESS' && canActAsAssignee(incident, actor)) {
    actions.push({
      key: 't4',
      rule: 'T4',
      label: 'Resolve',
      to: 'RESOLVED',
      via: 'transition',
      variant: 'primary',
    })
  }

  if (incident.status === 'RESOLVED') {
    // T5: an administrator anytime; the reporter only inside the 72h window.
    if (admin || (isReporter(incident, actor) && withinReopenWindow(incident.resolvedAt, nowMs))) {
      actions.push({
        key: 't5',
        rule: 'T5',
        label: 'Reopen',
        to: 'IN_PROGRESS',
        via: 'transition',
        variant: 'secondary',
      })
    }
    if (admin) {
      actions.push({
        key: 't6',
        rule: 'T6',
        label: 'Close',
        to: 'CLOSED',
        via: 'transition',
        variant: 'secondary',
      })
    }
  }

  if (admin && incident.status === 'CLOSED') {
    actions.push({
      key: 't7',
      rule: 'T7',
      label: 'Reopen from closed',
      to: 'OPEN',
      via: 'transition',
      variant: 'secondary',
    })
  }

  return actions
}
