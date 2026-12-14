// Analytics API (FR-D1/FR-D2): server-side aggregates scoped to the caller's
// role. Date range parameters are ISO local dates (UTC bounds server-side).

import { apiFetch } from './api'
import type {
  AnalyticsRangeParams,
  AnalyticsSummary,
  AnalyticsTrends,
  BreachedIncident,
  DeadlinesResponse,
  PageResponse,
  WorkloadRow,
} from '../types/api'

function rangeParams(params: AnalyticsRangeParams = {}): string {
  const search = new URLSearchParams()
  if (params.from) search.set('from', params.from)
  if (params.to) search.set('to', params.to)
  const qs = search.toString()
  return qs ? `?${qs}` : ''
}

export function getSummary(params: AnalyticsRangeParams = {}): Promise<AnalyticsSummary> {
  return apiFetch(`/api/analytics/summary${rangeParams(params)}`)
}

export function getTrends(params: AnalyticsRangeParams = {}): Promise<AnalyticsTrends> {
  return apiFetch(`/api/analytics/trends${rangeParams(params)}`)
}

export function getDeadlines(horizonHours = 24): Promise<DeadlinesResponse> {
  return apiFetch(`/api/analytics/deadlines?horizonHours=${horizonHours}`)
}

export function getBreached(
  params: AnalyticsRangeParams & { limit?: number } = {},
): Promise<BreachedIncident[]> {
  const search = new URLSearchParams(rangeParams(params).replace(/^\?/, ''))
  if (params.limit) search.set('limit', String(params.limit))
  const qs = search.toString()
  return apiFetch(`/api/analytics/breached${qs ? `?${qs}` : ''}`)
}

/** ADMIN-only oversight metric (403 for other roles). */
export function getWorkload(params: AnalyticsRangeParams = {}): Promise<WorkloadRow[]> {
  return apiFetch(`/api/analytics/workload${rangeParams(params)}`)
}

export type { PageResponse }
