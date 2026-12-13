import { apiFetch } from './api'
import type { PageResponse, UserResponse } from '../types/api'

export function listUsers(params: {
  search?: string
  page?: number
  size?: number
}): Promise<PageResponse<UserResponse>> {
  const q = new URLSearchParams()
  if (params.search) q.set('search', params.search)
  q.set('page', String(params.page ?? 0))
  q.set('size', String(params.size ?? 20))
  return apiFetch(`/api/admin/users?${q.toString()}`)
}

export function createUser(body: {
  email: string
  firstName: string
  lastName: string
  password: string
  roles: string[]
}): Promise<UserResponse> {
  return apiFetch('/api/admin/users', { method: 'POST', body: JSON.stringify(body) })
}

export function setUserEnabled(id: number, enabled: boolean): Promise<UserResponse> {
  return apiFetch(`/api/admin/users/${id}/enabled`, {
    method: 'PATCH',
    body: JSON.stringify({ enabled }),
  })
}

export function setUserRoles(id: number, roles: string[]): Promise<UserResponse> {
  return apiFetch(`/api/admin/users/${id}/roles`, {
    method: 'PUT',
    body: JSON.stringify({ roles }),
  })
}
