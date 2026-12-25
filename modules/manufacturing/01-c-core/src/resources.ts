import {
  type Brand,
  CategoryId,
  EmployeeId,
  err,
  list,
  MachineId,
  ManufacturingSpeed,
  MaterialId,
  NonEmptyString,
  ok,
  stringType,
} from '@mpb/shared'
import { z } from 'zod'

export const StationType = z.enum([
  'Prepress',
  'DigitalPrinter',
  'OffsetPress',
  'LargeFormatPrinter',
  'Letterpress',
  'ScreenPrinter',
  'GarmentPrinter',
  'Cutter',
  'Laminator',
  'UVCoater',
  'EmbossingFoil',
  'Embroidery',
  'Folder',
  'Binder',
  'LargeFormatFinishing',
  'Assembly',
  'QualityControl',
  'Packaging',
])
export type StationType = z.infer<typeof StationType>

export const MachineStatus = z.enum(['Online', 'Offline', 'Maintenance'])
export type MachineStatus = z.infer<typeof MachineStatus>

export const Employee = z.object({
  id: EmployeeId,
  name: NonEmptyString,
  stationCapabilities: list(StationType),
  isActive: z.boolean(),
})
export type Employee = z.infer<typeof Employee>

export const Machine = z.object({
  id: MachineId,
  name: NonEmptyString,
  stationType: StationType,
  status: MachineStatus,
  notes: z.string().default(''),
})
export type Machine = z.infer<typeof Machine>

export const DayOfWeek = z.enum(['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'])
export type DayOfWeek = z.infer<typeof DayOfWeek>

/** Wall-clock time `HH:mm`, compares as a string. */
export type LocalTime = Brand<string, 'LocalTime'>
export const LocalTime = stringType<LocalTime>(raw =>
  /^([01]\d|2[0-3]):[0-5]\d$/.test(raw) ? ok(raw) : err(`Invalid time: '${raw}'`),
)

export const WorkingHours = z.object({
  workingDays: list(DayOfWeek),
  openTime: LocalTime,
  closeTime: LocalTime,
})
export type WorkingHours = z.infer<typeof WorkingHours>

export const FinishingOperation = z.enum([
  'Lamination',
  'UVOrAqueousCoating',
  'EmbossingOrFoil',
  'Embroidery',
  'DieOrContourCut',
  'ScoringOrPerforation',
  'LargeFormatHardware',
  'HardwareAssembly',
])
export type FinishingOperation = z.infer<typeof FinishingOperation>

/** Which orders of a category qualify for a production speed. */
export const SpeedAvailabilityPolicy = z.object({
  categoryId: CategoryId,
  speed: ManufacturingSpeed,
  enabled: z.boolean().default(true),
  maxQuantity: z.int().optional(),
  maxComponents: z.int().optional(),
  blockedFinishOps: list(FinishingOperation),
  blockedMaterialIds: list(MaterialId),
  additionalLeadTimeDays: z.int().default(0),
})
export type SpeedAvailabilityPolicy = z.infer<typeof SpeedAvailabilityPolicy>
