import { apiFetch } from './api'
import type {
  Category,
  CommentResponse,
  HistoryResponse,
  IncidentDetail,
  IncidentListParams,
  IncidentSummary,
  PageResponse,
} from '../types/api'

export function buildIncidentQuery(params: IncidentListParams): string {
  const q = new URLSearchParams()
  if (params.search) q.set('search', params.search)
  if (params.status) q.set('status', params.status)
  if (params.priority) q.set('priority', params.priority)
  if (params.categoryId !== undefined && params.categoryId !== '') {
    q.set('categoryId', String(params.categoryId))
  }
  q.set('sort', params.sort ?? 'CREATED')
  q.set('asc', String(params.asc ?? false))
  q.set('page', String(params.page ?? 0))
  q.set('size', String(params.size ?? 20))
  const s = q.toString()
  return s ? `?${s}` : ''
}

export function listIncidents(params: IncidentListParams): Promise<PageResponse<IncidentSummary>> {
  return apiFetch(`/api/incidents${buildIncidentQuery(params)}`)
}

export function getIncident(ticketNumber: string): Promise<IncidentDetail> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}`)
}

export function createIncident(
  body: {
    title: string
    description: string
    priority: string
    categoryId: number
  },
  idempotencyKey?: string,
): Promise<IncidentDetail> {
  return apiFetch('/api/incidents', {
    method: 'POST',
    body: JSON.stringify(body),
    headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
  })
}

export function updateIncident(
  ticketNumber: string,
  body: {
    title?: string
    description?: string
    priority?: string
    categoryId?: number
    expectedVersion: number
  },
): Promise<IncidentDetail> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}`, {
    method: 'PUT',
    body: JSON.stringify(body),
  })
}

export function assignIncident(
  ticketNumber: string,
  body: { assigneeId: number | null; expectedVersion: number },
): Promise<IncidentDetail> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}/assignee`, {
    method: 'PUT',
    body: JSON.stringify(body),
  })
}

export function transitionIncident(
  ticketNumber: string,
  body: {
    to: string
    assigneeId?: number
    resolutionNote?: string
    expectedVersion: number
  },
): Promise<IncidentDetail> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}/transition`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function listComments(ticketNumber: string): Promise<CommentResponse[]> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}/comments`)
}

export function addComment(
  ticketNumber: string,
  body: { body: string; kind?: 'NOTE' | 'TROUBLESHOOTING' },
): Promise<CommentResponse> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}/comments`, {
    method: 'POST',
    body: JSON.stringify(body),
  })
}

export function listHistory(ticketNumber: string): Promise<HistoryResponse[]> {
  return apiFetch(`/api/incidents/${encodeURIComponent(ticketNumber)}/history`)
}

export function listCategories(): Promise<Category[]> {
  return apiFetch('/api/categories')
}
