import { useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { listCategories } from '../../services/incidents'
import type { IncidentPriority } from '../../types/api'
import { INCIDENT_PRIORITIES } from '../../types/api'
import { ApiError } from '../../services/api'
import { Button } from '../ui/Button'
import { Input, Select, Textarea } from '../ui/Form'
import { ErrorState, Spinner } from '../ui/States'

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

interface ValidationErrors {
  title?: string
  description?: string
  priority?: string
  categoryId?: string
}

function validate(values: IncidentFormValues): ValidationErrors {
  const errors: ValidationErrors = {}
  const title = values.title.trim()
  const description = values.description.trim()
  if (!title) errors.title = 'Title is required'
  else if (title.length > 200) errors.title = 'Title must be at most 200 characters'
  if (!description) errors.description = 'Description is required'
  else if (description.length > 5000) errors.description = 'Description must be at most 5000 characters'
  if (!values.priority) errors.priority = 'Priority is required'
  if (!values.categoryId) errors.categoryId = 'Category is required'
  return errors
}

function titleCase(v: string): string {
  return v.charAt(0) + v.slice(1).toLowerCase()
}

interface IncidentFormProps {
  initialValues?: IncidentFormValues
  submitLabel: string
  onSubmit: (values: IncidentFormValues) => Promise<void>
  submitting: boolean
  serverError: ApiError | null
}

export function IncidentForm({
  initialValues = EMPTY_INCIDENT_FORM,
  submitLabel,
  onSubmit,
  submitting,
  serverError,
}: IncidentFormProps) {
  const [values, setValues] = useState<IncidentFormValues>(initialValues)
  const [clientErrors, setClientErrors] = useState<ValidationErrors>({})

  const categories = useQuery({
    queryKey: ['categories'],
    queryFn: listCategories,
    staleTime: 5 * 60_000,
  })

  const set = (patch: Partial<IncidentFormValues>) => {
    setValues((v) => ({ ...v, ...patch }))
    // Clear the matching client error as soon as the user starts fixing it.
    setClientErrors((prev) => {
      const next = { ...prev }
      for (const key of Object.keys(patch)) {
        delete next[key as keyof ValidationErrors]
      }
      return next
    })
  }

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault()
    if (submitting) return // duplicate-click prevention
    const errors = validate(values)
    setClientErrors(errors)
    if (Object.keys(errors).length > 0) return
    await onSubmit({
      title: values.title.trim(),
      description: values.description.trim(),
      priority: values.priority,
      categoryId: values.categoryId,
    })
  }

  const fieldError = (field: keyof ValidationErrors): string | undefined =>
    clientErrors[field] ?? serverError?.fieldError(field)

  if (categories.isPending) return <Spinner label="Loading form" />
  if (categories.isError) {
    return <ErrorState message={(categories.error as Error).message} onRetry={() => void categories.refetch()} />
  }

  return (
    <form onSubmit={handleSubmit} noValidate className="space-y-4">
      {serverError && serverError.fieldErrors.length === 0 && (
        <div
          role="alert"
          className="rounded-md border border-red-200 bg-red-50 px-3 py-2 text-sm text-red-700 dark:border-red-900 dark:bg-red-950 dark:text-red-300"
        >
          {serverError.message}
        </div>
      )}
      <Input
        label="Title"
        name="title"
        required
        maxLength={200}
        value={values.title}
        onChange={(e) => set({ title: e.target.value })}
        error={fieldError('title')}
        placeholder="Brief summary of the issue"
      />
      <Textarea
        label="Description"
        name="description"
        required
        maxLength={5000}
        value={values.description}
        onChange={(e) => set({ description: e.target.value })}
        error={fieldError('description')}
        hint={`${values.description.length}/5000 characters`}
        placeholder="What happened? Include error messages, affected systems and steps to reproduce."
      />
      <div className="grid gap-4 sm:grid-cols-2">
        <Select
          label="Category"
          name="categoryId"
          required
          value={values.categoryId}
          onChange={(e) => set({ categoryId: e.target.value })}
          error={fieldError('categoryId')}
        >
          <option value="">Select a category…</option>
          {categories.data.map((c) => (
            <option key={c.id} value={String(c.id)}>
              {c.name}
            </option>
          ))}
        </Select>
        <Select
          label="Priority"
          name="priority"
          required
          value={values.priority}
          onChange={(e) => set({ priority: e.target.value as IncidentPriority })}
          error={fieldError('priority')}
          hint="Sets the SLA resolution window"
        >
          <option value="">Select a priority…</option>
          {INCIDENT_PRIORITIES.map((p) => (
            <option key={p} value={p}>
              {titleCase(p)}
            </option>
          ))}
        </Select>
      </div>
      <div className="flex justify-end gap-2 border-t border-slate-100 pt-4 dark:border-slate-800">
        <Button type="submit" loading={submitting}>
          {submitLabel}
        </Button>
      </div>
    </form>
  )
}
