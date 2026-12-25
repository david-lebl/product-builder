import { Employee, Machine } from '@mpb/manufacturing-core'
import { EmployeeId, MachineId } from '@mpb/shared'
import employeesJson from './data/employees.json' with { type: 'json' }
import machinesJson from './data/machines.json' with { type: 'json' }

/** The demo shop floor. */
export const SampleManufacturing = {
  empPrepressId: EmployeeId.unsafe('emp-1'),
  empLargeFmtId: EmployeeId.unsafe('emp-3'),
  empLeadAllId: EmployeeId.unsafe('emp-5'),
  machMaintenanceId: MachineId.unsafe('mach-heidelberg-offline'),
  employees: employeesJson.map(e => Employee.parse(e)),
  machines: machinesJson.map(m => Machine.parse(m)),
}
