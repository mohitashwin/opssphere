// SLA policy API: read-only list for any authenticated user, admin-only
// updates. Updates change future deadlines only (FR-S6) — never incidents
// that already have a computed deadline.

import { apiFetch } from './api'
import type { SlaPolicy } from '../types/api'

export function listSlaPolicies(): Promise<SlaPolicy[]> {
  return apiFetch('/api/sla-policies')
}

export function updateSlaPolicy(id: number, resolutionMinutes: number): Promise<SlaPolicy> {
  return apiFetch(`/api/admin/sla-policies/${id}`, {
    method: 'PUT',
    body: JSON.stringify({ resolutionMinutes }),
  })
}
