import {
  ArtworkId,
  Currency,
  type CustomerId,
  type Decimal,
  DecimalSchema,
  DiscountCodeId,
  dict,
  Instant,
  list,
  ManufacturingSpeed,
  Money,
  NonEmptyString,
  PricelistId,
  Quantity,
  QuoteId,
  Shopper,
  TaxRate,
  Version,
  VersionCount,
} from '@mpb/shared'
import { z } from 'zod'
import { OrderLineId } from './ids.ts'
import { ProductSnapshot } from './product-snapshot.ts'

/** Frozen commercial valuation persisted with a line (per 1 copy / set). */
export const LinePriceSnapshot = z.object({
  quoteId: QuoteId,
  pricelistId: PricelistId,
  pricelistVersion: Version,
  currency: Currency,
  netAmount: Money,
  taxRate: TaxRate,
  taxAmount: Money,
  grossAmount: Money,
})
export type LinePriceSnapshot = z.infer<typeof LinePriceSnapshot>

/** Frozen cart / order-level promo code discount (validated by `pricing`). */
export const AppliedPromoSnapshot = z.object({
  codeId: DiscountCodeId,
  code: NonEmptyString,
  discountNet: Money,
  freeDelivery: z.boolean().default(false),
})
export type AppliedPromoSnapshot = z.infer<typeof AppliedPromoSnapshot>

const PRODUCTION_NOTE_MAX_LENGTH = 1000
/** Customer-authored, optional production instructions for one order line ("print the logo side first", …). A single
 * current value, not a conversation: a spec input for prepress / manufacturing, editable by the customer only until the
 * order is accepted.
 */
export const ProductionNote = {
  MaxLength: PRODUCTION_NOTE_MAX_LENGTH,
  /** Trims, maps blank to absent and caps the length. */
  normalize: (raw: string | undefined): string | undefined =>
    raw?.trim().slice(0, PRODUCTION_NOTE_MAX_LENGTH) || undefined,
}

const commonLine = {
  lineId: OrderLineId,
  product: ProductSnapshot,
  runQuantity: Quantity,
  versionCount: VersionCount,
  speed: ManufacturingSpeed,
  price: LinePriceSnapshot,
  /** Artwork per component key. */
  artworkIds: dict(ArtworkId),
  copies: Quantity.default(Quantity.one),
  weightGrams: DecimalSchema.optional(),
}

type PricedLine = {
  price: LinePriceSnapshot
  copies: Quantity
  weightGrams?: Decimal | undefined
}
const lineTotals = {
  lineNetTotal: (l: PricedLine): Money => Money.rounded(l.price.netAmount.times(l.copies)),
  lineTaxTotal: (l: PricedLine): Money => Money.rounded(l.price.taxAmount.times(l.copies)),
  lineGrossTotal: (l: PricedLine): Money => Money.rounded(l.price.grossAmount.times(l.copies)),
  totalWeightGrams: (l: PricedLine): Decimal | undefined => l.weightGrams?.times(l.copies),
}

const cartLine = z.object({ ...commonLine, productionNote: z.string().optional() })
export type CartLine = z.infer<typeof cartLine>
export const CartLine = Object.assign(cartLine, {
  ...lineTotals,
  toOrderLine: (l: CartLine): OrderLine => ({ ...l, productionNote: ProductionNote.normalize(l.productionNote) }),
})

const orderLine = z.object({
  ...commonLine,
  /** Internal specification note maintained by staff (not shown to the customer). */
  specNote: z.string().optional(),
  /** The customer's production instructions for this line (see [[ProductionNote]]). */
  productionNote: z.string().optional(),
})
export type OrderLine = z.infer<typeof orderLine>
export const OrderLine = Object.assign(orderLine, {
  ...lineTotals,
  estimatedDeadline: (l: OrderLine, placedAt: Instant): Instant => OrderPriority.deadlineFor(placedAt, l.speed),
})

const orderPriority = z.enum(['Urgent', 'Standard', 'Economy'])
export type OrderPriority = z.infer<typeof orderPriority>
const priorityOfSpeed: Record<ManufacturingSpeed, OrderPriority> = {
  Express: 'Urgent',
  Standard: 'Standard',
  Economy: 'Economy',
}
const turnaround: Record<ManufacturingSpeed, number> = { Express: 24, Standard: 72, Economy: 120 }
const deadlineFor = (placedAt: Instant, speed: ManufacturingSpeed): Instant =>
  Instant.plus(placedAt, turnaround[speed] * 3_600_000)
type Speedy = { readonly speed: ManufacturingSpeed }
export const OrderPriority = Object.assign(orderPriority, {
  /** 0 is the most urgent. */
  rank: (p: OrderPriority): number => orderPriority.options.indexOf(p),
  fromSpeed: (speed: ManufacturingSpeed): OrderPriority => priorityOfSpeed[speed],
  turnaroundHours: (speed: ManufacturingSpeed): number => turnaround[speed],
  /** The most urgent priority of the lines. */
  forLines: (lines: readonly Speedy[]): OrderPriority =>
    orderPriority.options.find(p => lines.some(l => priorityOfSpeed[l.speed] === p)) ?? 'Economy',
  deadlineFor,
  /** The earliest deadline of the lines. */
  orderDeadline: (placedAt: Instant, lines: readonly Speedy[]): Instant =>
    lines.map(l => deadlineFor(placedAt, l.speed)).reduce((a, b) => (Instant.isBefore(b, a) ? b : a)),
})

/** A shopper's cart: each shopper has at most one, and it exists only while it has lines. */
const cartView = z.object({
  owner: Shopper,
  currency: Currency,
  lines: list(CartLine),
  appliedPromo: AppliedPromoSnapshot.optional(),
  linesNetTotal: Money,
  promoDiscountNet: Money,
  netTotal: Money,
  taxTotal: Money,
  grossTotal: Money,
  totalWeightGrams: DecimalSchema.optional(),
})
export type CartView = z.infer<typeof cartView>
export const CartView = Object.assign(cartView, {
  appliedPromoCode: (c: CartView): string | undefined => c.appliedPromo?.code,
  customerId: (c: CartView): CustomerId | undefined => Shopper.customerIdOpt(c.owner),
})
