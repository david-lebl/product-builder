import type { CategoryId, EmployeeId, JobId, MachineId, ManufacturingSpeed } from '@mpb/shared'
import type { ProductionJobView } from './production.ts'
import type { Employee, Machine, SpeedAvailabilityPolicy } from './resources.ts'

/** A production job as stored: all the lines of one order. */
export type ProductionJob = ProductionJobView
export const ProductionJob = {
  isAllWorkflowsCompleted: (j: ProductionJob): boolean => j.workflows.every(w => w.status === 'Completed'),
}

export type ProductionJobRepository = {
  findById(id: JobId): Promise<ProductionJob | undefined>
  /** Jobs with unfinished workflows. */
  listActive(): Promise<ProductionJob[]>
  save(job: ProductionJob): Promise<void>
}

export type ShopResourceRepository = {
  findEmployee(id: EmployeeId): Promise<Employee | undefined>
  findMachine(id: MachineId): Promise<Machine | undefined>
  listMachines(): Promise<Machine[]>
  findSpeedPolicy(categoryId: CategoryId, speed: ManufacturingSpeed): Promise<SpeedAvailabilityPolicy | undefined>
}
