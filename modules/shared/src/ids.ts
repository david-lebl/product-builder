import { type Brand, idType } from './newtype.ts'

/** Cross-context identifiers and component keys. Only ids referenced across bounded contexts live here;
 * context-local ids stay in their owning context.
 */

export type CategoryId = Brand<string, 'CategoryId'>
export const CategoryId = idType<CategoryId>('CategoryId')

export type MaterialId = Brand<string, 'MaterialId'>
export const MaterialId = idType<MaterialId>('MaterialId')

export type FinishId = Brand<string, 'FinishId'>
export const FinishId = idType<FinishId>('FinishId')

export type PrintingMethodId = Brand<string, 'PrintingMethodId'>
export const PrintingMethodId = idType<PrintingMethodId>('PrintingMethodId')

export type StockFormatId = Brand<string, 'StockFormatId'>
export const StockFormatId = idType<StockFormatId>('StockFormatId')

export type PricelistId = Brand<string, 'PricelistId'>
export const PricelistId = idType<PricelistId>('PricelistId')

export type QuoteId = Brand<string, 'QuoteId'>
export const QuoteId = idType<QuoteId>('QuoteId')

export type CustomerId = Brand<string, 'CustomerId'>
export const CustomerId = idType<CustomerId>('CustomerId')

/** Anonymous storefront visitor, issued by the identity context with a guest session (not a secret). */
export type GuestId = Brand<string, 'GuestId'>
export const GuestId = idType<GuestId>('GuestId')

export type OrderId = Brand<string, 'OrderId'>
export const OrderId = idType<OrderId>('OrderId')

export type ArtworkId = Brand<string, 'ArtworkId'>
export const ArtworkId = idType<ArtworkId>('ArtworkId')

/** A customer design project created in the Visual Editor (owned by `design`, referenced by cart / order lines). */
export type DesignId = Brand<string, 'DesignId'>
export const DesignId = idType<DesignId>('DesignId')

/** An immutable design snapshot frozen at checkout for manufacturing PDF generation. */
export type DesignSnapshotId = Brand<string, 'DesignSnapshotId'>
export const DesignSnapshotId = idType<DesignSnapshotId>('DesignSnapshotId')

export type DiscountCodeId = Brand<string, 'DiscountCodeId'>
export const DiscountCodeId = idType<DiscountCodeId>('DiscountCodeId')

export type JobId = Brand<string, 'JobId'>
export const JobId = idType<JobId>('JobId')

export type EmployeeId = Brand<string, 'EmployeeId'>
export const EmployeeId = idType<EmployeeId>('EmployeeId')

export type MachineId = Brand<string, 'MachineId'>
export const MachineId = idType<MachineId>('MachineId')

/** Extensible key identifying a physical part of a product (cover, body, stand, lid, …). */
export type ComponentKey = Brand<string, 'ComponentKey'>
const componentKey = idType<ComponentKey>('ComponentKey')
export const ComponentKey = Object.assign(componentKey, {
  Main: componentKey.unsafe('main'),
  Cover: componentKey.unsafe('cover'),
  Body: componentKey.unsafe('body'),
  Stand: componentKey.unsafe('stand'),
  Insert: componentKey.unsafe('insert'),
  BoxBase: componentKey.unsafe('box-base'),
  BoxLid: componentKey.unsafe('box-lid'),
  FrontPrint: componentKey.unsafe('front-print'),
  BackPrint: componentKey.unsafe('back-print'),
})
