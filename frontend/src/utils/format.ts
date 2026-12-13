// Date/time and SLA helpers shared across pages.

export function formatDate(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return d.toLocaleString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
}

export function formatDateShort(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return d.toLocaleDateString(undefined, { month: 'short', day: 'numeric', year: 'numeric' })
}

export function formatDateTimeShort(iso: string | null | undefined): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return d.toLocaleString(undefined, {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  })
}

export interface SlaInfo {
  text: string
  overdue: boolean
  /** Less than one hour remaining — deserves attention styling. */
  urgent: boolean
}

/** Remaining time until the SLA deadline; negative when breached. */
export function slaRemaining(deadlineIso: string | null | undefined, now = Date.now()): SlaInfo {
  if (!deadlineIso) return { text: '—', overdue: false, urgent: false }
  const ms = new Date(deadlineIso).getTime() - now
  const overdue = ms < 0
  const abs = Math.abs(ms)
  const totalMinutes = Math.floor(abs / 60_000)
  const days = Math.floor(totalMinutes / (60 * 24))
  const hours = Math.floor((totalMinutes % (60 * 24)) / 60)
  const minutes = totalMinutes % 60

  let base: string
  if (days > 0) base = `${days}d ${hours}h`
  else if (hours > 0) base = `${hours}h ${minutes}m`
  else base = `${minutes}m`

  return {
    text: overdue ? `Overdue by ${base}` : `${base} left`,
    overdue,
    urgent: !overdue && ms < 60 * 60 * 1000,
  }
}

export function priorityRank(priority: string): number {
  switch (priority) {
    case 'CRITICAL':
      return 1
    case 'HIGH':
      return 2
    case 'MEDIUM':
      return 3
    default:
      return 4
  }
}
