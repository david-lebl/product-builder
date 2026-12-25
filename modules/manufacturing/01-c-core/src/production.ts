import {
  type Brand,
  type CategoryId,
  type ComponentKey,
  type Decimal,
  type EmployeeId,
  type Instant,
  idType,
  type JobId,
  type MachineId,
  type ManufacturingSpeed,
  type NonEmptyString,
  type OrderId,
  type Quantity,
} from '@mpb/shared'
import { z } from 'zod'
import type { FinishingOperation, StationType } from './resources.ts'

export type WorkflowId = Brand<string, 'WorkflowId'>
export const WorkflowId = idType<WorkflowId>('WorkflowId')

export type StepId = Brand<string, 'StepId'>
export const StepId = idType<StepId>('StepId')

export const PrintStationKind = z.enum([
  'Digital',
  'Offset',
  'Letterpress',
  'LargeFormatInkjet',
  'ScreenPrint',
  'DTG',
  'Sublimation',
])
export type PrintStationKind = z.infer<typeof PrintStationKind>

/** Printing work of a printable component. */
export type ComponentPrintJob = {
  readonly stationKind: PrintStationKind
  readonly inkNotation: string
  readonly sheetsToPrint: number
  readonly requiresGuillotineCut: boolean
}

export type ProductionComponentSpec = {
  readonly key: ComponentKey
  readonly materialName: string
  /** Absent for unprinted parts (stands, boxes, hardware). */
  readonly printJob?: ComponentPrintJob | undefined
  readonly finishingOperations?: readonly FinishingOperation[] | undefined
}

/** What to produce for one order line, in this context's own terms (translated by the callers). */
export type ProductionSpec = {
  readonly orderId: OrderId
  readonly orderLineIndex: number
  readonly categoryId: CategoryId
  readonly productLabel: string
  readonly quantity: Quantity
  readonly speed: ManufacturingSpeed
  readonly components: readonly ProductionComponentSpec[]
  readonly hasFolding?: boolean | undefined
  readonly bindingLabel?: string | undefined
  /** The customer's production instructions for this line, surfaced on the prepress step. */
  readonly customerInstructions?: string | undefined
}

export const StepStatus = z.enum(['Waiting', 'Ready', 'InProgress', 'Completed', 'Skipped', 'Failed'])
export type StepStatus = z.infer<typeof StepStatus>

export const WorkflowStatus = z.enum(['Pending', 'InProgress', 'Completed', 'OnHold', 'Cancelled'])
export type WorkflowStatus = z.infer<typeof WorkflowStatus>

const priority = z.enum(['Rush', 'Normal', 'Low'])
export type Priority = z.infer<typeof priority>
const sortWeights: Record<Priority, number> = { Rush: 2, Normal: 1, Low: 0 }
const priorityOfSpeed: Record<ManufacturingSpeed, Priority> = { Express: 'Rush', Standard: 'Normal', Economy: 'Low' }
export const Priority = Object.assign(priority, {
  sortWeight: (p: Priority): number => sortWeights[p],
  fromSpeed: (speed: ManufacturingSpeed): Priority => priorityOfSpeed[speed],
})

export type WorkflowStep = {
  readonly id: StepId
  readonly stationType: StationType
  /** Absent for steps on the whole product (prepress, binding, quality control, packaging). */
  readonly componentKey?: ComponentKey | undefined
  readonly dependsOn: readonly StepId[]
  readonly status: StepStatus
  readonly assignedTo?: EmployeeId | undefined
  readonly assignedMachine?: MachineId | undefined
  readonly startedAt?: Instant | undefined
  readonly completedAt?: Instant | undefined
  readonly notes: string
  readonly isRework: boolean
}

/** The production steps (a DAG through `dependsOn`) of one order line. */
export type Workflow = {
  readonly id: WorkflowId
  readonly orderId: OrderId
  readonly orderLineIndex: number
  readonly steps: readonly WorkflowStep[]
  readonly status: WorkflowStatus
  readonly priority: Priority
  readonly deadline?: Instant | undefined
  readonly createdAt: Instant
}
export const Workflow = {
  readySteps: (w: Workflow): WorkflowStep[] => w.steps.filter(s => s.status === 'Ready'),
  completionRatio: (w: Workflow): number => {
    const actionable = w.steps.filter(s => s.status !== 'Skipped')
    return actionable.length === 0 ? 1 : actionable.filter(s => s.status === 'Completed').length / actionable.length
  },
}

export const PackagingType = z.enum(['Box', 'Envelope', 'Roll', 'Tube', 'Custom'])
export type PackagingType = z.infer<typeof PackagingType>

export type DispatchRecord = {
  readonly trackingNumber: NonEmptyString
  readonly dispatchedAt: Instant
  readonly dispatchedBy: EmployeeId
}

export type FulfilmentChecklist = {
  readonly collectedLineIndices: readonly number[]
  readonly totalLineCount: number
  readonly qualitySignedBy?: EmployeeId | undefined
  readonly packagingType?: PackagingType | undefined
  readonly dispatch?: DispatchRecord | undefined
}
export const FulfilmentChecklist = {
  isReadyToDispatch: (f: FulfilmentChecklist): boolean =>
    f.collectedLineIndices.length === f.totalLineCount &&
    f.qualitySignedBy !== undefined &&
    f.packagingType !== undefined,
  isDispatched: (f: FulfilmentChecklist): boolean => f.dispatch !== undefined,
}

export type ProductionJobView = {
  readonly id: JobId
  readonly orderId: OrderId
  readonly speed: ManufacturingSpeed
  readonly priority: Priority
  readonly workflows: readonly Workflow[]
  readonly fulfilment: FulfilmentChecklist
  readonly deadline?: Instant | undefined
  readonly createdAt: Instant
}

export type StationUtilisation = {
  readonly stationType: StationType
  readonly activeSteps: number
  readonly queuedSteps: number
  readonly onlineMachines: number
  /** 0 to 1, two decimal places. */
  readonly utilisationRatio: Decimal
}

/** Shop-floor load, consumed by `pricing` for the express surcharge. */
export type CapacitySnapshot = {
  /** Average over the stations with an online machine, 0 to 1. */
  readonly globalUtilisation: Decimal
  readonly byStation: Readonly<Record<StationType, StationUtilisation>>
  readonly capturedAt: Instant
}
