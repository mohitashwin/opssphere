import type { IncidentPriority } from '../../types/api'

export interface IncidentFormValues {
  title: string
  description: string
  priority: IncidentPriority | ''
  categoryId: string
}

export const EMPTY_INCIDENT_FORM: IncidentFormValues = {
  title: '',
  description: '',
  priority: '',
  categoryId: '',
}
