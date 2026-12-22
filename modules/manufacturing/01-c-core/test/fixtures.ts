import {
  CategoryId,
  ComponentKey,
  EmployeeId,
  Instant,
  MachineId,
  NonEmptyString,
  OrderId,
  Quantity,
} from '@mpb/shared'
import type { Employee, Machine, ProductionSpec } from '../src/index.ts'

export const now = Instant.unsafe('2026-03-10T10:00:00Z')

/** A printed banner plus its unprinted stand. */
export const rollup: ProductionSpec = {
  orderId: OrderId.unsafe('ord-rollup'),
  orderLineIndex: 0,
  categoryId: CategoryId.unsafe('rollups'),
  productLabel: 'Roll-Up Banner 85×200',
  quantity: Quantity.unsafe(2),
  speed: 'Express',
  components: [
    {
      key: ComponentKey.Main,
      materialName: 'Roll-Up PP Film 220g',
      printJob: {
        stationKind: 'LargeFormatInkjet',
        inkNotation: '4/0',
        sheetsToPrint: 0,
        requiresGuillotineCut: false,
      },
      finishingOperations: ['Lamination'],
    },
    { key: ComponentKey.Stand, materialName: 'Aluminum Stand 85cm' },
  ],
}

export const anna: Employee = {
  id: EmployeeId.unsafe('emp-1'),
  name: NonEmptyString.unsafe('Anna'),
  stationCapabilities: ['Prepress', 'LargeFormatPrinter', 'Assembly'],
  isActive: true,
}
export const packer: Employee = {
  id: EmployeeId.unsafe('emp-2'),
  name: NonEmptyString.unsafe('Karel'),
  stationCapabilities: ['Packaging'],
  isActive: true,
}
export const printer: Machine = {
  id: MachineId.unsafe('m-lf-1'),
  name: NonEmptyString.unsafe('HP Latex 800'),
  stationType: 'LargeFormatPrinter',
  status: 'Online',
  notes: '',
}
