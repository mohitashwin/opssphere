import { useEffect, useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { IncidentForm, EMPTY_INCIDENT_FORM, type IncidentFormValues } from '../components/incidents/IncidentForm'
import { Card, CardBody, CardHeader } from '../components/ui/Card'
import { ErrorState, Spinner } from '../components/ui/States'
import { useToast } from '../hooks/useToast'
import { ApiError } from '../services/api'
import { getIncident, updateIncident } from '../services/incidents'
import type { IncidentDetail } from '../types/api'

export function IncidentEditPage() {
  const { ticket = '' } = useParams()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const { toast } = useToast()
  const [submitting, setSubmitting] = useState(false)
  const [serverError, setServerError] = useState<ApiError | null>(null)
  const [initial, setInitial] = useState<typeof EMPTY_INCIDENT_FORM | null>(null)

  const incident = useQuery({
    queryKey: ['incident', ticket],
    queryFn: () => getIncident(ticket),
  })

  useEffect(() => {
    const data: IncidentDetail | undefined = incident.data
    if (data) {
      setInitial({
        title: data.title,
        description: data.description,
        priority: data.priority,
        categoryId: String(data.categoryId),
      })
    }
  }, [incident.data])

  const onSubmit = async (values: IncidentFormValues) => {
    const current = incident.data
    if (!current) return
    setSubmitting(true)
    setServerError(null)
    try {
      await updateIncident(ticket, {
        title: values.title,
        description: values.description,
        priority: values.priority as string,
        categoryId: Number(values.categoryId),
        expectedVersion: current.version,
      })
      toast('success', 'Incident updated')
      await queryClient.invalidateQueries({ queryKey: ['incident', ticket] })
      await queryClient.invalidateQueries({ queryKey: ['incidents'] })
      navigate(`/incidents/${ticket}`, { replace: true })
    } catch (e) {
      if (e instanceof ApiError) {
        if (e.code === 'CONFLICT') {
          // Optimistic-lock conflict: refresh the latest version so the
          // user can re-apply their edit (refresh-and-retry workflow).
          toast('error', 'This incident changed while you were editing — the latest version was loaded. Please review and save again.')
          await queryClient.invalidateQueries({ queryKey: ['incident', ticket] })
          await incident.refetch()
        } else if (e.code === 'INCIDENT_NOT_EDITABLE') {
          toast('error', 'This incident can no longer be edited in its current status.')
          navigate(`/incidents/${ticket}`, { replace: true })
        } else {
          setServerError(e)
          if (e.fieldErrors.length === 0) toast('error', e.message)
        }
      } else {
        toast('error', 'Unable to update incident. Please try again.')
      }
      setSubmitting(false)
    }
  }

  if (incident.isPending) return <Spinner label="Loading incident" />
  if (incident.isError) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-6">
        <Card>
          <ErrorState
            message={(incident.error as Error).message}
            onRetry={() => void incident.refetch()}
          />
        </Card>
      </div>
    )
  }

  const editable = ['OPEN', 'ASSIGNED', 'IN_PROGRESS'].includes(incident.data.status)
  const canEdit =
    editable &&
    initial !== null

  return (
    <div className="mx-auto max-w-3xl px-4 py-6 sm:px-6">
      <div className="mb-4 flex items-center gap-2 text-sm text-slate-500 dark:text-slate-400">
        <Link to="/incidents" className="hover:text-sky-600 dark:hover:text-sky-400">
          Incidents
        </Link>
        <span aria-hidden="true">/</span>
        <Link
          to={`/incidents/${ticket}`}
          className="hover:text-sky-600 dark:hover:text-sky-400"
        >
          {ticket}
        </Link>
        <span aria-hidden="true">/</span>
        <span className="text-slate-700 dark:text-slate-200">Edit</span>
      </div>
      <h1 className="mb-1 text-xl font-semibold text-slate-900 dark:text-slate-100">
        Edit {ticket}
      </h1>
      <p className="mb-4 text-sm text-slate-500 dark:text-slate-400">
        Reporter and administrators can edit open, assigned or in-progress incidents.
      </p>

      <Card>
        <CardHeader
          title="Incident details"
          subtitle={`Version ${incident.data.version} — saved with optimistic locking`}
        />
        <CardBody>
          {!editable ? (
            <div
              role="alert"
              className="rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-800 dark:border-amber-900 dark:bg-amber-950 dark:text-amber-200"
            >
              This incident is {incident.data.status.toLowerCase().replace('_', ' ')} and can no
              longer be edited.{' '}
              <Link to={`/incidents/${ticket}`} className="font-medium underline">
                Back to details
              </Link>
            </div>
          ) : canEdit && initial ? (
            <IncidentForm
              key={`${ticket}-v${incident.data.version}`}
              initialValues={initial}
              submitLabel="Save changes"
              submitting={submitting}
              serverError={serverError}
              onSubmit={onSubmit}
            />
          ) : (
            <Spinner label="Preparing form" />
          )}
        </CardBody>
      </Card>
    </div>
  )
}

export default IncidentEditPage
