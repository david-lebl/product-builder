import type { DomainEvent, JobId, NonEmptyString, OrderId } from '@mpb/shared'
import type { StepId, WorkflowId } from './production.ts'
import type { StationType } from './resources.ts'

export type ProductionJobCreated = DomainEvent & {
  readonly _tag: 'ProductionJobCreated'
  readonly jobId: JobId
  readonly orderId: OrderId
  readonly workflowCount: number
}
export type WorkflowStepCompleted = DomainEvent & {
  readonly _tag: 'WorkflowStepCompleted'
  readonly jobId: JobId
  readonly workflowId: WorkflowId
  readonly stepId: StepId
  readonly stationType: StationType
}
export type ProductionJobCompleted = DomainEvent & {
  readonly _tag: 'ProductionJobCompleted'
  readonly jobId: JobId
  readonly orderId: OrderId
}
export type OrderDispatched = DomainEvent & {
  readonly _tag: 'OrderDispatched'
  readonly jobId: JobId
  readonly orderId: OrderId
  readonly trackingNumber: NonEmptyString
}
export type ManufacturingEvent = ProductionJobCreated | WorkflowStepCompleted | ProductionJobCompleted | OrderDispatched
