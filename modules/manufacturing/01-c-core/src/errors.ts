import { absurd, CategoryId, EmployeeId, JobId, MachineId, ManufacturingSpeed, tagged, variant } from '@mpb/shared'
import { z } from 'zod'
import { StepId, StepStatus, WorkflowId } from './production.ts'
import { MachineStatus, StationType } from './resources.ts'

const error = tagged(
  variant('JobNotFound', { jobId: JobId }),
  variant('WorkflowNotFound', { workflowId: WorkflowId }),
  variant('StepNotFound', { stepId: StepId }),
  variant('StepNotReady', { stepId: StepId, actualStatus: StepStatus }),
  variant('StepNotInProgress', { stepId: StepId, actualStatus: StepStatus }),
  variant('EmployeeNotCapable', { employeeId: EmployeeId, stationType: StationType }),
  variant('EmployeeInactive', { employeeId: EmployeeId }),
  variant('MachineUnavailable', { machineId: MachineId, status: MachineStatus }),
  variant('MachineStationMismatch', { machineId: MachineId, expected: StationType, actual: StationType }),
  variant('SpeedTierUnavailable', { categoryId: CategoryId, speed: ManufacturingSpeed, reason: z.string() }),
  variant('NotReadyForDispatch', { jobId: JobId }),
)
export type ManufacturingError = z.infer<typeof error>
export const ManufacturingError = Object.assign(error, {
  message: (e: ManufacturingError): string => {
    switch (e._tag) {
      case 'JobNotFound':
        return `Production job '${e.jobId}' not found`
      case 'WorkflowNotFound':
        return `Workflow '${e.workflowId}' not found`
      case 'StepNotFound':
        return `Step '${e.stepId}' not found`
      case 'StepNotReady':
        return `Step '${e.stepId}' is in status ${e.actualStatus}, expected Ready`
      case 'StepNotInProgress':
        return `Step '${e.stepId}' is in status ${e.actualStatus}, expected InProgress`
      case 'EmployeeNotCapable':
        return `Employee '${e.employeeId}' is not qualified for station ${e.stationType}`
      case 'EmployeeInactive':
        return `Employee '${e.employeeId}' is inactive`
      case 'MachineUnavailable':
        return `Machine '${e.machineId}' is unavailable (${e.status})`
      case 'MachineStationMismatch':
        return `Machine '${e.machineId}' is for ${e.actual}, step requires ${e.expected}`
      case 'SpeedTierUnavailable':
        return `Speed ${e.speed} unavailable for '${e.categoryId}': ${e.reason}`
      case 'NotReadyForDispatch':
        return `Production job '${e.jobId}' is not ready for dispatch`
      default:
        return absurd(e)
    }
  },
})
