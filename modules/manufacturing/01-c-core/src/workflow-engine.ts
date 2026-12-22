import { err, type Instant, type NonEmptyString, ok, type Result } from '@mpb/shared'
import type { ManufacturingError } from './errors.ts'
import { StepId, type StepStatus, type Workflow, type WorkflowStatus, type WorkflowStep } from './production.ts'
import type { Employee, Machine } from './resources.ts'

type Changed = Result<Workflow, ManufacturingError>

const findStep = (wf: Workflow, stepId: StepId): Result<WorkflowStep, ManufacturingError> => {
  const step = wf.steps.find(s => s.id === stepId)
  return step ? ok(step) : err({ _tag: 'StepNotFound', stepId })
}
const isDone = (s: { status: StepStatus }) => s.status === 'Completed' || s.status === 'Skipped'

const deriveStatus = (steps: readonly WorkflowStep[]): WorkflowStatus => {
  if (steps.every(isDone)) return 'Completed'
  if (steps.some(s => s.status === 'InProgress' || s.status === 'Completed')) return 'InProgress'
  return steps.some(s => s.status === 'Failed') ? 'OnHold' : 'Pending'
}
const withSteps = (wf: Workflow, steps: readonly WorkflowStep[]): Workflow => ({
  ...wf,
  steps,
  status: deriveStatus(steps),
})
const updateStep = (wf: Workflow, stepId: StepId, f: (s: WorkflowStep) => WorkflowStep): WorkflowStep[] =>
  wf.steps.map(s => (s.id === stepId ? f(s) : s))

/** Pure state transitions of a workflow's step DAG. */
export const WorkflowEngine = {
  /** An employee (on a machine) starts a ready step. */
  claimStep(wf: Workflow, stepId: StepId, employee: Employee, machine: Machine | undefined, now: Instant): Changed {
    const found = findStep(wf, stepId)
    if (!found.ok) return found
    const { status, stationType } = found.value
    if (status !== 'Ready') return err({ _tag: 'StepNotReady', stepId, actualStatus: status })
    if (!employee.isActive) return err({ _tag: 'EmployeeInactive', employeeId: employee.id })
    if (!employee.stationCapabilities.includes(stationType))
      return err({ _tag: 'EmployeeNotCapable', employeeId: employee.id, stationType })
    if (machine && machine.status !== 'Online')
      return err({ _tag: 'MachineUnavailable', machineId: machine.id, status: machine.status })
    if (machine && machine.stationType !== stationType)
      return err({
        _tag: 'MachineStationMismatch',
        machineId: machine.id,
        expected: stationType,
        actual: machine.stationType,
      })
    return ok(
      withSteps(
        wf,
        updateStep(wf, stepId, s => ({
          ...s,
          status: 'InProgress',
          assignedTo: employee.id,
          assignedMachine: machine?.id,
          startedAt: now,
        })),
      ),
    )
  },

  /** Finishes a running step and makes the steps waiting only for it ready. */
  completeStep(wf: Workflow, stepId: StepId, notes: string, now: Instant): Changed {
    const found = findStep(wf, stepId)
    if (!found.ok) return found
    if (found.value.status !== 'InProgress')
      return err({ _tag: 'StepNotInProgress', stepId, actualStatus: found.value.status })
    const marked = updateStep(wf, stepId, s => ({
      ...s,
      status: 'Completed',
      completedAt: now,
      notes: notes || s.notes,
    }))
    const done = new Set(marked.filter(isDone).map(s => s.id))
    return ok(
      withSteps(
        wf,
        marked.map(s =>
          s.status === 'Waiting' && s.dependsOn.every(d => done.has(d)) ? { ...s, status: 'Ready' as const } : s,
        ),
      ),
    )
  },

  /** Fails a running step and schedules its rework, which the downstream steps then wait for instead. */
  failAndScheduleRework(wf: Workflow, stepId: StepId, reason: NonEmptyString): Changed {
    const found = findStep(wf, stepId)
    if (!found.ok) return found
    const step = found.value
    if (step.status !== 'InProgress') return err({ _tag: 'StepNotInProgress', stepId, actualStatus: step.status })
    const rework: WorkflowStep = {
      id: StepId.unsafe(`${step.id}-rework-${wf.steps.length + 1}`),
      stationType: step.stationType,
      componentKey: step.componentKey,
      dependsOn: step.dependsOn,
      status: 'Ready',
      notes: `Rework for ${step.id}: ${reason}`,
      isRework: true,
    }
    const rewired = wf.steps.map((s): WorkflowStep => {
      if (s.id === stepId) return { ...s, status: 'Failed', notes: reason }
      return { ...s, dependsOn: s.dependsOn.map(d => (d === stepId ? rework.id : d)) }
    })
    return ok({ ...wf, steps: [...rewired, rework], status: 'OnHold' })
  },
}
