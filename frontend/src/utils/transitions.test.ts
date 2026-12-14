import { describe, expect, it } from 'vitest'
import {
  REOPEN_WINDOW_HOURS,
  availableActions,
  canActAsAssignee,
  hasAnyRole,
  hasRole,
  isAdmin,
  isAssignee,
  isReporter,
  withinReopenWindow,
  type Actor,
  type IncidentFacts,
} from './transitions'

const admin: Actor = { id: 1, roles: ['ADMIN'] }
const engineer: Actor = { id: 2, roles: ['ENGINEER'] }
const employee: Actor = { id: 3, roles: ['EMPLOYEE'] }
/** Multi-role account: engineer who is also an administrator. */
const engineerAdmin: Actor = { id: 4, roles: ['ENGINEER', 'ADMIN'] }

const HOUR_MS = 60 * 60 * 1000
const NOW = Date.parse('2026-06-15T12:00:00Z')

function incident(overrides: Partial<IncidentFacts> = {}): IncidentFacts {
  return {
    status: 'OPEN',
    reporterId: 3,
    assigneeId: null,
    resolvedAt: null,
    ...overrides,
  }
}

function keys(actions: ReturnType<typeof availableActions>): string[] {
  return actions.map((a) => a.key)
}

describe('role helpers', () => {
  it('detects single and multiple roles', () => {
    expect(hasRole(admin, 'ADMIN')).toBe(true)
    expect(hasRole(admin, 'ENGINEER')).toBe(false)
    expect(hasAnyRole(engineerAdmin, 'ADMIN')).toBe(true)
    expect(hasAnyRole(engineer, 'ADMIN', 'ENGINEER')).toBe(true)
    expect(hasAnyRole(employee, 'ADMIN', 'ENGINEER')).toBe(false)
    expect(isAdmin(engineerAdmin)).toBe(true)
    expect(isAdmin(engineer)).toBe(false)
  })

  it('identifies reporter and assignee explicitly', () => {
    const inc = incident({ reporterId: 3, assigneeId: 2 })
    expect(isReporter(inc, employee)).toBe(true)
    expect(isReporter(inc, engineer)).toBe(false)
    expect(isAssignee(inc, engineer)).toBe(true)
    expect(isAssignee(inc, employee)).toBe(false)
    expect(isAssignee(incident({ assigneeId: null }), engineer)).toBe(false)
  })
})

describe('T1 / T2 / assignment', () => {
  it('T1: only an administrator may assign an OPEN incident', () => {
    expect(keys(availableActions(incident({ status: 'OPEN' }), admin, NOW))).toContain('assign')
    expect(keys(availableActions(incident({ status: 'OPEN' }), engineer, NOW))).not.toContain('assign')
    expect(keys(availableActions(incident({ status: 'OPEN' }), employee, NOW))).not.toContain('assign')
  })

  it('T2 + reassign: only an administrator on an ASSIGNED incident', () => {
    const inc = incident({ status: 'ASSIGNED', assigneeId: 2 })
    const adminKeys = keys(availableActions(inc, admin, NOW))
    expect(adminKeys).toContain('reassign')
    expect(adminKeys).toContain('t2')

    const engineerKeys = keys(availableActions(inc, engineer, NOW))
    expect(engineerKeys).not.toContain('reassign')
    expect(engineerKeys).not.toContain('t2')
  })

  it('the assignee dialog offers T2 only through the utility (title hides it)', () => {
    // The page filters rule T2 out of the title bar; it exists to enable the
    // Unassign button inside the assignment dialog.
    const actions = availableActions(
      incident({ status: 'ASSIGNED', assigneeId: 2 }),
      admin,
      NOW,
    )
    const t2 = actions.find((a) => a.rule === 'T2')
    expect(t2).toBeDefined()
    expect(t2?.to).toBe('OPEN')
    expect(t2?.via).toBe('assignee')
  })
})

describe('T3 / T4 assignee rules', () => {
  it('T3: assigned engineer, or any administrator (even if not assignee)', () => {
    const inc = incident({ status: 'ASSIGNED', assigneeId: 2 })
    expect(keys(availableActions(inc, engineer, NOW))).toContain('t3')
    expect(keys(availableActions(inc, admin, NOW))).toContain('t3')
    expect(keys(availableActions(inc, engineerAdmin, NOW))).toContain('t3')
    // A different engineer is not the assignee.
    const other: Actor = { id: 9, roles: ['ENGINEER'] }
    expect(keys(availableActions(inc, other, NOW))).not.toContain('t3')
    // The assignee without ENGINEER cannot start work.
    const employeeAssignee: Actor = { id: 2, roles: ['EMPLOYEE'] }
    expect(keys(availableActions(inc, employeeAssignee, NOW))).not.toContain('t3')
  })

  it('T4: same actor rules on IN_PROGRESS', () => {
    const inc = incident({ status: 'IN_PROGRESS', assigneeId: 2 })
    expect(keys(availableActions(inc, engineer, NOW))).toContain('t4')
    expect(keys(availableActions(inc, admin, NOW))).toContain('t4')
    const other: Actor = { id: 9, roles: ['ENGINEER'] }
    expect(keys(availableActions(inc, other, NOW))).not.toContain('t4')
    expect(keys(availableActions(inc, employee, NOW))).not.toContain('t4')
  })

  it('canActAsAssignee mirrors the backend: admin bypass or assignee+ENGINEER', () => {
    const inc = incident({ assigneeId: 2 })
    expect(canActAsAssignee(inc, admin)).toBe(true)
    expect(canActAsAssignee(inc, engineer)).toBe(true)
    expect(canActAsAssignee(inc, engineerAdmin)).toBe(true)
    expect(canActAsAssignee(inc, employee)).toBe(false)
    expect(canActAsAssignee(incident({ assigneeId: null }), engineer)).toBe(false)
  })
})

describe('T5 reopen window (72 hours)', () => {
  const resolvedAt = '2026-06-12T12:00:00Z' // exactly 72h before NOW

  it('exposes the 72h constant', () => {
    expect(REOPEN_WINDOW_HOURS).toBe(72)
  })

  it('boundary: allowed at exactly resolvedAt + 72h, expired 1ms later', () => {
    const boundary = Date.parse(resolvedAt) + REOPEN_WINDOW_HOURS * HOUR_MS
    expect(boundary).toBe(NOW)
    expect(withinReopenWindow(resolvedAt, boundary)).toBe(true)
    expect(withinReopenWindow(resolvedAt, boundary + 1)).toBe(false)
    expect(withinReopenWindow(resolvedAt, boundary - 1)).toBe(true)
  })

  it('null or unparseable resolvedAt is never within the window', () => {
    expect(withinReopenWindow(null, NOW)).toBe(false)
    expect(withinReopenWindow('not-a-date', NOW)).toBe(false)
  })

  it('reporter may reopen inside the window but not after it', () => {
    const inside = incident({ status: 'RESOLVED', resolvedAt: '2026-06-15T06:00:00Z' })
    // resolvedAt exactly 72h old is still at the (allowed) boundary; one
    // minute past the boundary is expired.
    const atBoundary = incident({ status: 'RESOLVED', resolvedAt })
    const expired = incident({ status: 'RESOLVED', resolvedAt: '2026-06-12T11:59:00Z' })
    expect(keys(availableActions(inside, employee, NOW))).toContain('t5')
    expect(keys(availableActions(atBoundary, employee, NOW))).toContain('t5')
    expect(keys(availableActions(expired, employee, NOW))).not.toContain('t5')
  })

  it('administrator may reopen a RESOLVED incident at any time (no window)', () => {
    const ancient = incident({ status: 'RESOLVED', resolvedAt: '2020-01-01T00:00:00Z' })
    expect(keys(availableActions(ancient, admin, NOW))).toContain('t5')
  })

  it('non-reporter, non-admin never gets T5', () => {
    const inc = incident({ status: 'RESOLVED', resolvedAt: '2026-06-15T06:00:00Z' })
    expect(keys(availableActions(inc, engineer, NOW))).not.toContain('t5')
  })

  it('multi-role ENGINEER+ADMIN gets T5 without the window', () => {
    const ancient = incident({ status: 'RESOLVED', resolvedAt: '2020-01-01T00:00:00Z' })
    expect(keys(availableActions(ancient, engineerAdmin, NOW))).toContain('t5')
  })
})

describe('T6 / T7 administrator transitions', () => {
  it('T6: only an administrator closes a RESOLVED incident', () => {
    const inc = incident({ status: 'RESOLVED', resolvedAt: '2026-06-15T06:00:00Z' })
    expect(keys(availableActions(inc, admin, NOW))).toContain('t6')
    expect(keys(availableActions(inc, engineerAdmin, NOW))).toContain('t6')
    expect(keys(availableActions(inc, engineer, NOW))).not.toContain('t6')
    expect(keys(availableActions(inc, employee, NOW))).not.toContain('t6')
  })

  it('T7: only an administrator reopens a CLOSED incident', () => {
    const inc = incident({ status: 'CLOSED', resolvedAt: '2026-06-15T06:00:00Z' })
    expect(keys(availableActions(inc, admin, NOW))).toContain('t7')
    expect(keys(availableActions(inc, engineer, NOW))).not.toContain('t7')
    expect(keys(availableActions(inc, employee, NOW))).not.toContain('t7')
  })

  it('CLOSED incidents expose no other actions to non-admins', () => {
    const inc = incident({ status: 'CLOSED', assigneeId: null })
    expect(keys(availableActions(inc, engineer, NOW))).toEqual([])
    expect(keys(availableActions(inc, employee, NOW))).toEqual([])
  })
})

describe('action descriptors', () => {
  it('are ordered assignment-first then T3…T7 and carry endpoint metadata', () => {
    const inc = incident({ status: 'ASSIGNED', assigneeId: 1, resolvedAt: null })
    const actions = availableActions(inc, admin, NOW)
    expect(keys(actions)).toEqual(['reassign', 't2', 't3'])
    for (const a of actions) {
      expect(a.label.length).toBeGreaterThan(0)
      expect(['assignee', 'transition']).toContain(a.via)
      expect(['primary', 'secondary', 'danger']).toContain(a.variant)
    }
    // T1/T2/REASSIGN go through the assignee endpoint, T3+ through transition.
    expect(actions.find((a) => a.rule === 'T3')?.via).toBe('transition')
    expect(actions.find((a) => a.rule === 'T2')?.via).toBe('assignee')
  })

  it('a RESOLVED incident for an in-window reporter yields exactly T5', () => {
    const inc = incident({ status: 'RESOLVED', resolvedAt: '2026-06-15T06:00:00Z' })
    expect(keys(availableActions(inc, employee, NOW))).toEqual(['t5'])
    const adminKeys = keys(availableActions(inc, admin, NOW))
    expect(adminKeys).toEqual(['t5', 't6'])
  })
})
