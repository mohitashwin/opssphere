import { useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useQueryClient } from '@tanstack/react-query'
import { IncidentForm, type IncidentFormValues } from '../components/incidents/IncidentForm'
import { Card, CardBody, CardHeader } from '../components/ui/Card'
import { useToast } from '../hooks/useToast'
import { ApiError } from '../services/api'
import { createIncident } from '../services/incidents'

export function IncidentCreatePage() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { toast } = useToast()
  const [submitting, setSubmitting] = useState(false)
  const [serverError, setServerError] = useState<ApiError | null>(null)

  const onSubmit = async (values: IncidentFormValues) => {
    setSubmitting(true)
    setServerError(null)
    try {
      const created = await createIncident({
        title: values.title,
        description: values.description,
        priority: values.priority as string,
        categoryId: Number(values.categoryId),
      })
      toast('success', `Incident ${created.ticketNumber} created`)
      await queryClient.invalidateQueries({ queryKey: ['incidents'] })
      navigate(`/incidents/${created.ticketNumber}`, { replace: true })
    } catch (e) {
      if (e instanceof ApiError) {
        setServerError(e)
        if (e.fieldErrors.length === 0) toast('error', e.message)
      } else {
        toast('error', 'Unable to create incident. Please try again.')
      }
      setSubmitting(false)
    }
  }

  return (
    <div className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex items-center gap-2 text-sm text-slate-500 dark:text-slate-400">
        <Link to="/incidents" className="hover:text-sky-600 dark:hover:text-sky-400">
          Incidents
        </Link>
        <span aria-hidden="true">/</span>
        <span className="text-slate-700 dark:text-slate-200">New incident</span>
      </div>
      <h1 className="mb-4 text-xl font-semibold text-slate-900 dark:text-slate-100">
        Report an incident
      </h1>
      <Card>
        <CardHeader
          title="Incident details"
          subtitle="Fields marked with * are required. Your organization's SLA clock starts on creation."
        />
        <CardBody>
          <IncidentForm
            submitLabel="Create incident"
            submitting={submitting}
            serverError={serverError}
            onSubmit={onSubmit}
          />
        </CardBody>
      </Card>
    </div>
  )
}

export default IncidentCreatePage
