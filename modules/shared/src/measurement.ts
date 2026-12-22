import { z } from 'zod'
import { type Decimal, dec } from './decimal.ts'
import { type Brand, decimalType, intType } from './newtype.ts'
import { err, ok, type Result } from './result.ts'

export type PositiveMm = Brand<Decimal, 'PositiveMm'>
export const PositiveMm = decimalType<PositiveMm>(d =>
  d.gt(0) ? ok(d) : err(`Measurement must be positive (> 0 mm), got ${d}`),
)

export type NonNegativeMm = Brand<Decimal, 'NonNegativeMm'>
const nonNegativeMm = decimalType<NonNegativeMm>(d =>
  d.gte(0) ? ok(d) : err(`Measurement must be non-negative (>= 0 mm), got ${d}`),
)
export const NonNegativeMm = Object.assign(nonNegativeMm, { zero: nonNegativeMm.unsafe(0) })

export type SquareMeters = Brand<Decimal, 'SquareMeters'>
const squareMeters = decimalType<SquareMeters>(d => (d.gte(0) ? ok(d) : err(`Area must be non-negative, got ${d} m²`)))
export const SquareMeters = Object.assign(squareMeters, {
  zero: squareMeters.unsafe(0),
  add: (a: SquareMeters, b: SquareMeters): SquareMeters => a.plus(b) as SquareMeters,
  mul: (a: SquareMeters, count: number): SquareMeters => a.times(count) as SquareMeters,
})

export type Grams = Brand<Decimal, 'Grams'>
const grams = decimalType<Grams>(d => (d.gte(0) ? ok(d) : err(`Weight must be non-negative, got ${d} g`)))
export const Grams = Object.assign(grams, {
  zero: grams.unsafe(0),
  add: (a: Grams, b: Grams): Grams => a.plus(b) as Grams,
  mul: (a: Grams, count: number): Grams => a.times(count) as Grams,
  toKilograms: (g: Grams): Decimal => g.dividedBy(1000),
})

/** Paper grammage in g/m². */
export type PaperWeight = Brand<number, 'PaperWeight'>
export const PaperWeight = intType<PaperWeight>(gsm =>
  gsm > 0 && gsm <= 2000 ? ok(gsm) : err(`PaperWeight must be between 1 and 2000 gsm, got ${gsm}`),
)

export type Dimension2D = { width: PositiveMm; height: PositiveMm }
const mm2 = (width: number, height: number): Dimension2D => ({
  width: PositiveMm.unsafe(width),
  height: PositiveMm.unsafe(height),
})
export const Dimension2D = Object.assign(z.object({ width: PositiveMm, height: PositiveMm }), {
  mm: (width: number, height: number): Result<Dimension2D, string[]> => {
    const w = PositiveMm.of(width)
    const h = PositiveMm.of(height)
    if (w.ok && h.ok) return ok({ width: w.value, height: h.value })
    return err([w, h].flatMap(r => (r.ok ? [] : [r.error])))
  },
  unsafeMm: mm2,
  areaSqM: (d: Dimension2D): SquareMeters => SquareMeters.unsafe(d.width.times(d.height).dividedBy(1_000_000)),
  perimeterMeters: (d: Dimension2D): Decimal => dec(2).times(d.width.plus(d.height)).dividedBy(1000),
  isSquare: (d: Dimension2D): boolean => d.width.eq(d.height),
  fitsInside: (d: Dimension2D, container: Dimension2D): boolean =>
    (d.width.lte(container.width) && d.height.lte(container.height)) ||
    (d.height.lte(container.width) && d.width.lte(container.height)),
  rotated: (d: Dimension2D): Dimension2D => ({ width: d.height, height: d.width }),
  A6: mm2(105, 148),
  A5: mm2(148, 210),
  A4: mm2(210, 297),
  A3: mm2(297, 420),
  DL: mm2(99, 210),
  SRA3: mm2(320, 450),
  B2: mm2(500, 707),
})

/** Three-dimensional box / packaging specification (e.g. FEFCO folding carton). */
export type Dimension3D = { length: PositiveMm; width: PositiveMm; height: PositiveMm }
export const Dimension3D = Object.assign(z.object({ length: PositiveMm, width: PositiveMm, height: PositiveMm }), {
  /** Approximate flat die-cut blank footprint if no custom dieline is provided. */
  approximateBlank2D: (d: Dimension3D): Dimension2D => ({
    width: PositiveMm.unsafe(dec(2).times(d.length.plus(d.width)).plus(30)),
    height: PositiveMm.unsafe(d.height.plus(d.width.times(2)).plus(30)),
  }),
})

/** Positive order quantity (number of finished items). */
export type Quantity = Brand<number, 'Quantity'>
const quantity = intType<Quantity>(v => (v > 0 ? ok(v) : err(`Quantity must be positive, got ${v}`)))
export const Quantity = Object.assign(quantity, { one: quantity.unsafe(1) })

/** Number of distinct artwork versions sharing a print run (5 employees × 100 cards = 500 pcs, 5 versions). */
export type VersionCount = Brand<number, 'VersionCount'>
const versionCount = intType<VersionCount>(v => (v > 0 ? ok(v) : err(`VersionCount must be positive, got ${v}`)))
export const VersionCount = Object.assign(versionCount, {
  single: versionCount.unsafe(1),
  extraVersions: (v: VersionCount): number => Math.max(0, v - 1),
})
