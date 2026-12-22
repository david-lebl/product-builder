import DecimalLight, { type Numeric } from 'decimal.js-light'
import { z } from 'zod'

/** Arbitrary-precision decimal with the semantics of the JVM's `BigDecimal` + `MathContext.DECIMAL128`: 34 significant
 * digits, half-even; explicit roundings pass their own mode. Never use `number` for money or measurements.
 */
const D = DecimalLight.clone({ precision: 34, rounding: DecimalLight.ROUND_HALF_EVEN, toExpNeg: -40, toExpPos: 40 })

export type Decimal = DecimalLight
export type DecimalInput = Decimal | number | string

export const dec = (value: DecimalInput): Decimal => new D(value as Numeric)

const HALF_UP = DecimalLight.ROUND_HALF_UP
const CEILING = DecimalLight.ROUND_CEIL
const FLOOR = DecimalLight.ROUND_FLOOR

export const Decimals = {
  zero: dec(0),
  one: dec(1),
  hundred: dec(100),
  /** `setScale(dp, HALF_UP)`. */
  round: (d: Decimal, dp: number): Decimal => d.toDecimalPlaces(dp, HALF_UP),
  ceil: (d: Decimal): Decimal => d.toDecimalPlaces(0, CEILING),
  floor: (d: Decimal): Decimal => d.toDecimalPlaces(0, FLOOR),
  min: (a: Decimal, b: Decimal): Decimal => (a.lte(b) ? a : b),
  max: (a: Decimal, b: Decimal): Decimal => (a.gte(b) ? a : b),
  sum: (ds: Iterable<Decimal>): Decimal => {
    let total = dec(0)
    for (const d of ds) total = total.plus(d)
    return total
  },
  isDecimal: (x: unknown): x is Decimal => x instanceof DecimalLight || x instanceof D,
}

const NUMERIC = /^[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?$/

/** Wire form: a JSON string (`"12.5"`), as `JSON.stringify` writes a decimal. */
export const DecimalSchema = z.string().regex(NUMERIC, 'expected a decimal number').transform(dec)
