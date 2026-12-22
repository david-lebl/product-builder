import {
  Employee,
  Machine,
  type ProductionSpec,
  type SpeedAvailabilityPolicy,
  StationType,
} from '@mpb/manufacturing-core'
import {
  CategoryId,
  ComponentKey,
  createEventBus,
  EmployeeId,
  JobId,
  MachineId,
  MaterialId,
  NonEmptyString,
  OrderId,
  Quantity,
  Result,
} from '@mpb/shared'
import { describe, expect, it } from 'vitest'
import { createMemoryManufacturingService } from '../src/index.ts'

const booklets = CategoryId.unsafe('booklets')
const policy: SpeedAvailabilityPolicy = {
  categoryId: booklets,
  speed: 'Express',
  enabled: true,
  maxQuantity: 200,
  maxComponents: 3,
  blockedFinishOps: ['EmbossingOrFoil'],
  blockedMaterialIds: [MaterialId.unsafe('mat-slow')],
  additionalLeadTimeDays: 0,
}
const lead = Employee.parse({ id: 'emp-1', name: 'Lead', stationCapabilities: StationType.options, isActive: true })
const printer = Machine.parse({
  id: 'm-1',
  name: 'HP Latex 800',
  stationType: 'LargeFormatPrinter',
  status: 'Online',
})
const banner: ProductionSpec = {
  orderId: OrderId.unsafe('ord-1'),
  orderLineIndex: 0,
  categoryId: CategoryId.unsafe('banners'),
  productLabel: 'Banner',
  quantity: Quantity.one,
  speed: 'Express',
  components: [
    {
      key: ComponentKey.Main,
      materialName: 'PP Film',
      printJob: {
        stationKind: 'LargeFormatInkjet',
        inkNotation: '4/0',
        sheetsToPrint: 0,
        requiresGuillotineCut: false,
      },
    },
  ],
}
const jobId = JobId.unsafe('job-1')

const setup = () => {
  const bus = createEventBus()
  const events = bus.subscribe()
  const service = createMemoryManufacturingService(bus, {
    employees: [lead],
    machines: [printer],
    policies: [policy],
  })
  return { service, events }
}

describe('manufacturing service', () => {
  it('enforces the speed availability policy', async () => {
    const { service } = setup()
    const check = async (
      quantity: number,
      components = 2,
      materials: string[] = [],
      ops: Parameters<typeof service.checkSpeedAvailability>[5] = [],
    ) => {
      const r = await service.checkSpeedAvailability(
        booklets,
        'Express',
        Quantity.unsafe(quantity),
        components,
        materials.map(m => MaterialId.unsafe(m)),
        ops,
      )
      return r.ok ? undefined : r.error.reason
    }
    expect(await check(100)).toBeUndefined()
    expect(await check(500)).toBe('Quantity 500 exceeds max 200')
    expect(await check(100, 4)).toBe('Component count 4 exceeds max 3')
    expect(await check(100, 2, ['mat-slow'])).toBe('Selected material is not eligible for this speed tier')
    expect(await check(100, 2, [], ['EmbossingOrFoil'])).toBe('Selected finishing operation cannot be rushed')
    const unrestricted = service.checkSpeedAvailability(booklets, 'Standard', Quantity.unsafe(9999), 9, [], [])
    expect((await unrestricted).ok).toBe(true)
    const off = createMemoryManufacturingService(createEventBus(), { policies: [{ ...policy, enabled: false }] })
    expect(await off.checkSpeedAvailability(booklets, 'Express', Quantity.one, 1, [], [])).toMatchObject({
      error: { reason: 'Express tier is disabled for this category' },
    })
  })

  it('runs a job to completion, reporting capacity and events on the way', async () => {
    const { service, events } = setup()
    const job = Result.orThrow(await service.createJob(jobId, [banner]))
    const wf = job.workflows[0]!
    expect(wf.id).toBe('job-1-wf-0')
    const [prepress, print] = wf.steps
    const idle = await service.currentCapacity()
    expect(Object.keys(idle.byStation)).toEqual(StationType.options)
    expect(idle.globalUtilisation.toString()).toBe('0')

    Result.orThrow(await service.claimStep(jobId, wf.id, prepress!.id, lead.id))
    Result.orThrow(await service.completeStep(jobId, wf.id, prepress!.id))
    const busy = await service.currentCapacity()
    // One queued step on one machine holding four.
    expect(busy.byStation.LargeFormatPrinter).toMatchObject({ queuedSteps: 1, activeSteps: 0, onlineMachines: 1 })
    expect(busy.globalUtilisation.toString()).toBe('0.25')

    Result.orThrow(await service.claimStep(jobId, wf.id, print!.id, lead.id, printer.id))
    for (const [i, step] of wf.steps.slice(1).entries()) {
      if (i > 0) Result.orThrow(await service.claimStep(jobId, wf.id, step.id, lead.id))
      Result.orThrow(await service.completeStep(jobId, wf.id, step.id, 'done'))
    }
    expect(events.drain().map(e => e._tag)).toEqual([
      'ProductionJobCreated',
      ...wf.steps.map(() => 'WorkflowStepCompleted'),
      'ProductionJobCompleted',
    ])
  })

  it('reports unknown jobs, workflows, steps, employees and machines', async () => {
    const { service } = setup()
    const wf = Result.orThrow(await service.createJob(jobId, [banner])).workflows[0]!
    const step = wf.steps[0]!.id
    const error = async (r: Promise<Result<unknown, { _tag: string }>>) => {
      const result = await r
      return result.ok ? undefined : result.error._tag
    }
    const ghost = EmployeeId.unsafe('ghost')
    expect(await error(service.claimStep(JobId.unsafe('x'), wf.id, step, lead.id))).toBe('JobNotFound')
    expect(await error(service.claimStep(jobId, 'x' as typeof wf.id, step, lead.id))).toBe('WorkflowNotFound')
    expect(await error(service.completeStep(jobId, wf.id, 'x' as typeof step))).toBe('StepNotFound')
    expect(await error(service.claimStep(jobId, wf.id, step, ghost))).toBe('EmployeeInactive')
    expect(await error(service.claimStep(jobId, wf.id, step, lead.id, MachineId.unsafe('x')))).toBe(
      'MachineUnavailable',
    )
    const failed = service.failStepAndScheduleRework(jobId, wf.id, step, NonEmptyString.unsafe('Smudged'))
    expect(await error(failed)).toBe('StepNotInProgress')
  })
})
