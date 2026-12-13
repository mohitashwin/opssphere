// Shared types mirroring the backend DTO contracts (Phase 3 + Phase 4).

export type Role = 'ADMIN' | 'ENGINEER' | 'EMPLOYEE'

export interface MeResponse {
  id: number
  email: string
  firstName: string
  lastName: string
  enabled: boolean
  roles: string[]
  lastLoginAt: string | null
}

export interface AuthResponse {
  accessToken: string
  expiresIn: number
}

export interface PageResponse<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export type IncidentStatus = 'OPEN' | 'ASSIGNED' | 'IN_PROGRESS' | 'RESOLVED' | 'CLOSED'
export type IncidentPriority = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW'

export interface IncidentSummary {
  id: number
  ticketNumber: string
  title: string
  status: IncidentStatus
  priority: IncidentPriority
  categoryId: number | null
  categoryName: string | null
  reporterId: number
  reporterName: string
  assigneeId: number | null
  assigneeName: string | null
  slaDeadline: string
  originalSlaDeadline: string
  createdAt: string
  updatedAt: string
  version: number
}

export interface IncidentDetail {
  id: number
  ticketNumber: string
  title: string
  description: string
  status: IncidentStatus
  priority: IncidentPriority
  categoryId: number
  categoryName: string
  reporterId: number
  reporterName: string
  assigneeId: number | null
  assigneeName: string | null
  slaPolicyId: number
  slaResolutionMinutes: number
  originalSlaDeadline: string
  slaDeadline: string
  resolvedAt: string | null
  closedAt: string | null
  createdAt: string
  updatedAt: string
  version: number
}

export interface CommentResponse {
  id: number
  authorId: number
  authorName: string
  kind: 'NOTE' | 'TROUBLESHOOTING'
  body: string
  createdAt: string
}

export interface HistoryResponse {
  id: number
  action: 'CREATE' | 'STATUS' | 'ASSIGN' | 'UPDATE'
  actorId: number | null
  actorName: string | null
  fromStatus: string | null
  toStatus: string | null
  details: string | null
  createdAt: string
}

export interface Category {
  id: number
  name: string
  description: string | null
}

export interface UserResponse {
  id: number
  email: string
  firstName: string
  lastName: string
  enabled: boolean
  roles: string[]
  lastLoginAt: string | null
  createdAt: string
}

export interface FieldError {
  field: string
  message: string
}

export interface ApiErrorBody {
  timestamp?: string
  status?: number
  error?: string
  code: string
  message: string
  path?: string
  fieldErrors?: FieldError[]
}

export interface IncidentListParams {
  search?: string
  status?: IncidentStatus | ''
  priority?: IncidentPriority | ''
  categoryId?: number | ''
  sort?: string
  asc?: boolean
  page?: number
  size?: number
}

export const INCIDENT_STATUSES: IncidentStatus[] = [
  'OPEN',
  'ASSIGNED',
  'IN_PROGRESS',
  'RESOLVED',
  'CLOSED',
]

export const INCIDENT_PRIORITIES: IncidentPriority[] = [
  'CRITICAL',
  'HIGH',
  'MEDIUM',
  'LOW',
]

export const SORT_FIELDS = ['CREATED', 'UPDATED', 'SLA_DEADLINE', 'TICKET', 'PRIORITY'] as const
