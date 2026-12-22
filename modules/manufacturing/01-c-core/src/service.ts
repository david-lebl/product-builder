import {
  type AsyncResult,
  type Case,
  type CategoryId,
  Decimals,
  dec,
  type EmployeeId,
  type EventBus,
  err,
  Instant,
  type JobId,
  type MachineId,
  type ManufacturingSpeed,
  type MaterialId,
  type NonEmpty,
  type NonEmptyString,
  ok,
  type Quantity,
  type Result,
} from '@mpb/shared'
import type { ManufacturingError } from './errors.ts'
import type { ManufacturingEvent } from './events.ts'
import { ProductionJob, type ProductionJobRepository, type ShopResourceRepository } from './ports.ts'
import {
  type CapacitySnapshot,
  Priority,
  type ProductionJobView,
  type ProductionSpec,
  type StationUtilisation,
  type StepId,
  type Workflow,
  WorkflowId,
} from './production.ts'
import { type FinishingOperation, StationType } from './resources.ts'
import { WorkflowEngine } from './workflow-engine.ts'
import { generateWorkflow } from './workflow-generator.ts'

type JobResult = AsyncResult<ProductionJobView, ManufacturingError>

export type ManufacturingService = {
  /** Plans the production of one order: one workflow per spec (order line). */
  createJob(jobId: JobId, specs: NonEmpty<ProductionSpec>, deadline?: Instant): JobResult
  claimStep(
    jobId: JobId,
    workflowId: WorkflowId,
    stepId: StepId,
    employeeId: EmployeeId,
    machineId?: MachineId,
  ): JobResult
  completeStep(jobId: JobId, workflowId: WorkflowId, stepId: StepId, notes?: string): JobResult
  failStepAndScheduleRework(jobId: JobId, workflowId: WorkflowId, stepId: StepId, reason: NonEmptyString): JobResult
  currentCapacity(): Promise<CapacitySnapshot>
  checkSpeedAvailability(
    categoryId: CategoryId,
    speed: ManufacturingSpeed,
    quantity: Quantity,
    componentCount: number,
    materialIds: readonly MaterialId[],
    finishingOps: readonly FinishingOperation[],
  ): AsyncResult<void, Case<ManufacturingError, 'SpeedTierUnavailable'>>
}

/** Steps one online machine can hold before its station counts as fully used. */
const STEPS_PER_MACHINE = 4

export function createManufacturingService(deps: {
  readonly jobs: ProductionJobRepository
  readonly resources: ShopResourceRepository
  readonly eventBus: EventBus
}): ManufacturingService {
  const { jobs, resources, eventBus } = deps
  const publish = (event: ManufacturingEvent) => eventBus.publish(event)

  const load = async (
    jobId: JobId,
    workflowId: WorkflowId,
  ): AsyncResult<{ job: ProductionJob; workflow: Workflow }, ManufacturingError> => {
    const job = await jobs.findById(jobId)
    if (!job) return err({ _tag: 'JobNotFound', jobId })
    const workflow = job.workflows.find(w => w.id === workflowId)
    return workflow ? ok({ job, workflow }) : err({ _tag: 'WorkflowNotFound', workflowId })
  }
  const saveWorkflow = async (job: ProductionJob, r: Result<Workflow, ManufacturingError>): JobResult => {
    if (!r.ok) return r
    const updated = { ...job, workflows: job.workflows.map(w => (w.id === r.value.id ? r.value : w)) }
    await jobs.save(updated)
    return ok(updated)
  }

  return {
    async createJob(jobId, specs, deadline) {
      const now = Instant.now()
      const [head] = specs
      const job: ProductionJob = {
        id: jobId,
        orderId: head.orderId,
        speed: head.speed,
        priority: Priority.fromSpeed(head.speed),
        workflows: specs.map((s, i) => generateWorkflow(s, WorkflowId.unsafe(`${jobId}-wf-${i}`), deadline, now)),
        fulfilment: { collectedLineIndices: [], totalLineCount: specs.length },
        deadline,
        createdAt: now,
      }
      await jobs.save(job)
      await publish({
        _tag: 'ProductionJobCreated',
        jobId,
        orderId: job.orderId,
        workflowCount: job.workflows.length,
        occurredAt: now,
      })
      return ok(job)
    },

    async claimStep(jobId, workflowId, stepId, employeeId, machineId) {
      const found = await load(jobId, workflowId)
      if (!found.ok) return found
      const { job, workflow } = found.value
      const employee = await resources.findEmployee(employeeId)
      if (!employee) return err({ _tag: 'EmployeeInactive', employeeId })
      const machine = machineId && (await resources.findMachine(machineId))
      if (machineId && !machine) return err({ _tag: 'MachineUnavailable', machineId, status: 'Offline' })
      return saveWorkflow(
        job,
        WorkflowEngine.claimStep(workflow, stepId, employee, machine || undefined, Instant.now()),
      )
    },

    async completeStep(jobId, workflowId, stepId, notes = '') {
      const now = Instant.now()
      const found = await load(jobId, workflowId)
      if (!found.ok) return found
      const { job, workflow } = found.value
      const saved = await saveWorkflow(job, WorkflowEngine.completeStep(workflow, stepId, notes, now))
      if (!saved.ok) return saved
      const { stationType } = workflow.steps.find(s => s.id === stepId)!
      await publish({ _tag: 'WorkflowStepCompleted', jobId, workflowId, stepId, stationType, occurredAt: now })
      if (ProductionJob.isAllWorkflowsCompleted(saved.value))
        await publish({ _tag: 'ProductionJobCompleted', jobId, orderId: job.orderId, occurredAt: now })
      return saved
    },

    async failStepAndScheduleRework(jobId, workflowId, stepId, reason) {
      const found = await load(jobId, workflowId)
      if (!found.ok) return found
      const { job, workflow } = found.value
      return saveWorkflow(job, WorkflowEngine.failAndScheduleRework(workflow, stepId, reason))
    },

    async currentCapacity() {
      const capturedAt = Instant.now()
      const steps = (await jobs.listActive()).flatMap(j => j.workflows).flatMap(w => w.steps)
      const machines = await resources.listMachines()
      const stations = StationType.options.map((stationType): StationUtilisation => {
        const count = (status: string) => steps.filter(s => s.stationType === stationType && s.status === status).length
        const activeSteps = count('InProgress')
        const queuedSteps = count('Ready')
        const onlineMachines = machines.filter(m => m.stationType === stationType && m.status === 'Online').length
        const utilisationRatio =
          onlineMachines === 0
            ? dec(0)
            : Decimals.round(
                Decimals.min(
                  dec(activeSteps + queuedSteps).dividedBy(onlineMachines * STEPS_PER_MACHINE),
                  Decimals.one,
                ),
                2,
              )
        return { stationType, activeSteps, queuedSteps, onlineMachines, utilisationRatio }
      })
      const online = stations.filter(s => s.onlineMachines > 0)
      return {
        globalUtilisation:
          online.length === 0
            ? dec(0)
            : Decimals.round(Decimals.sum(online.map(s => s.utilisationRatio)).dividedBy(online.length), 2),
        byStation: Object.fromEntries(stations.map(s => [s.stationType, s])) as CapacitySnapshot['byStation'],
        capturedAt,
      }
    },

    async checkSpeedAvailability(categoryId, speed, quantity, componentCount, materialIds, finishingOps) {
      const p = await resources.findSpeedPolicy(categoryId, speed)
      if (!p) return ok()
      const refuse = (reason: string) => err({ _tag: 'SpeedTierUnavailable' as const, categoryId, speed, reason })
      if (!p.enabled) return refuse(`${speed} tier is disabled for this category`)
      if (p.maxQuantity !== undefined && quantity > p.maxQuantity)
        return refuse(`Quantity ${quantity} exceeds max ${p.maxQuantity}`)
      if (p.maxComponents !== undefined && componentCount > p.maxComponents)
        return refuse(`Component count ${componentCount} exceeds max ${p.maxComponents}`)
      if (materialIds.some(m => p.blockedMaterialIds.includes(m)))
        return refuse('Selected material is not eligible for this speed tier')
      if (finishingOps.some(o => p.blockedFinishOps.includes(o)))
        return refuse('Selected finishing operation cannot be rushed')
      return ok()
    },
  }
}
