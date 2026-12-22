import { Currency, DecimalSchema, ManufacturingSpeed, Money, Quantity } from '@mpb/shared'
import { z } from 'zod'

/** One (quantity, speed) cell of a [[PriceMatrix]]. */
export const PriceMatrixCell = z.object({
  speed: ManufacturingSpeed,
  available: z.boolean(),
  unavailableReason: z.string().optional(),
  netTotal: Money,
  grossTotal: Money,
  unitNet: Money,
  unitGross: Money,
})
export type PriceMatrixCell = z.infer<typeof PriceMatrixCell>

/** One quantity tier: a cell per speed, and the savings relative to the smallest tier's per-piece net price. */
export const PriceMatrixRow = z.object({
  quantity: Quantity,
  cells: z.array(PriceMatrixCell),
  volumeMultiplier: DecimalSchema,
  savingsVsSmallestPercent: DecimalSchema.optional(),
})
export type PriceMatrixRow = z.infer<typeof PriceMatrixRow>

/** Quantity × `ManufacturingSpeed` price comparison table of a product configuration. */
export const PriceMatrix = z.object({
  currency: Currency,
  speeds: z.array(ManufacturingSpeed),
  rows: z.array(PriceMatrixRow),
})
export type PriceMatrix = z.infer<typeof PriceMatrix>

/** Canonical print-run ladder, from single-piece large-format runs to high-volume offset runs. */
const Ladder: readonly number[] = [1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000]

const tiersFor = (anchor: number): number[] => {
  if (anchor >= 100 && anchor <= 1000) return [100, 250, 500, 1000, 2500]
  if (anchor <= 5) return [1, 2, 5, 10, 25]
  const distance = (q: number) => Math.abs(Math.log(q) - Math.log(anchor))
  return [...new Set([anchor, ...Ladder])]
    .sort((a, b) => distance(a) - distance(b))
    .slice(0, 5)
    .sort((a, b) => a - b)
}

export const PriceMatrixTiers = {
  Ladder,
  /** 5 stable quantity tiers suited to a product's typical run size:
   *   - sheet print (100–1,000 pcs): `100 / 250 / 500 / 1,000 / 2,500`
   *   - single-unit / large-format (1–5 pcs): `1 / 2 / 5 / 10 / 25`
   *   - otherwise the anchor and the ladder values nearest to it in log space, ascending
   */
  forAnchor: (anchorQty: number): Quantity[] => tiersFor(Math.max(1, anchorQty)).map(Quantity.unsafe),
}
