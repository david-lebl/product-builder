import {
  createManufacturingService,
  type Employee,
  type Machine,
  type ManufacturingService,
  type SpeedAvailabilityPolicy,
} from '@mpb/manufacturing-core'
import { ProductionJob, type ProductionJobRepository, type ShopResourceRepository } from '@mpb/manufacturing-core/ports'
import type { EventBus, JobId } from '@mpb/shared'

/** In-memory manufacturing adapters (every runtime uses them: manufacturing has no database). */
export function createMemoryProductionJobRepository(): ProductionJobRepository {
  const jobs = new Map<JobId, ProductionJob>()
  return {
    findById: async id => jobs.get(id),
    listActive: async () => [...jobs.values()].filter(j => !ProductionJob.isAllWorkflowsCompleted(j)),
    save: async job => {
      jobs.set(job.id, job)
    },
  }
}

export type ShopResources = {
  readonly employees?: readonly Employee[]
  readonly machines?: readonly Machine[]
  readonly policies?: readonly SpeedAvailabilityPolicy[]
}

export const createMemoryShopResourceRepository = ({
  employees = [],
  machines = [],
  policies = [],
}: ShopResources = {}): ShopResourceRepository => ({
  findEmployee: async id => employees.find(e => e.id === id),
  findMachine: async id => machines.find(m => m.id === id),
  listMachines: async () => [...machines],
  findSpeedPolicy: async (categoryId, speed) => policies.find(p => p.categoryId === categoryId && p.speed === speed),
})

export const createMemoryManufacturingService = (
  eventBus: EventBus,
  resources: ShopResources = {},
): ManufacturingService =>
  createManufacturingService({
    jobs: createMemoryProductionJobRepository(),
    resources: createMemoryShopResourceRepository(resources),
    eventBus,
  })
