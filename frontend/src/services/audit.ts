// Audit log viewer API (FR-L3): ADMIN-only, read-only, paginated with
// optional filters. The backend has no write mappings on this resource.

import { apiFetch } from './api'
import type { AuditListParams, AuditEntry, PageResponse } from '../types/api'

export function listAuditLogs(params: AuditListParams = {}): Promise<PageResponse<AuditEntry>> {
  const search = new URLSearchParams()
  if (params.action) search.set('action', params.action)
  if (params.actorId !== undefined) search.set('actorId', String(params.actorId))
  if (params.entityType) search.set('entityType', params.entityType)
  if (params.entityId !== undefined) search.set('entityId', String(params.entityId))
  if (params.from) search.set('from', params.from)
  if (params.to) search.set('to', params.to)
  if (params.search) search.set('search', params.search)
  if (params.sort) search.set('sort', params.sort)
  if (params.page !== undefined) search.set('page', String(params.page))
  if (params.size !== undefined) search.set('size', String(params.size))
  const qs = search.toString()
  return apiFetch(`/api/admin/audit-logs${qs ? `?${qs}` : ''}`)
}

/** Distinct action values offered by the filter dropdown (keep in sync with backend AuditActions). */
export const AUDIT_ACTIONS = [
  'AUTH_LOGIN_SUCCESS',
  'AUTH_LOGIN_FAILURE',
  'AUTH_LOGOUT',
  'USER_CREATED',
  'USER_ROLES_CHANGED',
  'USER_ENABLED',
  'USER_DISABLED',
  'INCIDENT_CREATED',
  'INCIDENT_UPDATED',
  'INCIDENT_ASSIGNED',
  'INCIDENT_STATUS_CHANGED',
  'COMMENT_ADDED',
  'SLA_POLICY_UPDATED',
  'SLA_BREACHED',
  'DEMO_DATA_CREATED',
] as const
