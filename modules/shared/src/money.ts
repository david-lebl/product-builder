import { z } from 'zod'
import { type Decimal, type DecimalInput, Decimals, dec } from './decimal.ts'
import { type Brand, decimalType, type Newtype } from './newtype.ts'
import { err, ok, type Result } from './result.ts'

/** A monetary amount (unrounded until [[Money.rounded]]: `HALF_UP` to 2 places). Combine only through [[Money]]. */
export type Money = Brand<Decimal, 'Money'>

const money = (d: Decimal): Money => d as Money
const round2 = (d: Decimal): Money => money(Decimals.round(d, 2))

export const Money = Object.assign(decimalType<Money>(ok), {
  zero: money(dec(0)),
  nonNegative: (value: DecimalInput): Result<Money, string> =>
    dec(value).gte(0) ? ok(money(dec(value))) : err(`Money must be non-negative, got ${dec(value)}`),
  add: (a: Money, b: Money): Money => money(a.plus(b)),
  sub: (a: Money, b: Money): Money => money(a.minus(b)),
  neg: (a: Money): Money => money(a.negated()),
  mul: (a: Money, factor: DecimalInput): Money => money(a.times(dec(factor))),
  div: (a: Money, divisor: DecimalInput): Money => money(a.dividedBy(dec(divisor))),
  sum: (ms: Iterable<Money>): Money => money(Decimals.sum(ms)),
  /** At least `floor`. */
  atLeast: (a: Money, floor: Money): Money => (a.gte(floor) ? a : floor),
  /** At most `cap`. */
  atMost: (a: Money, cap: Money): Money => (a.lte(cap) ? a : cap),
  rounded: (a: Decimal): Money => round2(a),
  isZero: (a: Money): boolean => a.isZero(),
  isPositive: (a: Money): boolean => a.gt(0),
  isNegative: (a: Money): boolean => a.lt(0),
}) satisfies Newtype<Money, DecimalInput>

export const Currency = z.enum(['CZK', 'EUR', 'USD', 'GBP'])
export type Currency = z.infer<typeof Currency>

/** Currency-tagged monetary amount. */
export type Price = { amount: Money; currency: Currency }
export const Price = Object.assign(z.object({ amount: Money, currency: Currency }), {
  make: (amount: Money, currency: Currency): Price => ({ amount, currency }),
  zero: (currency: Currency): Price => ({ amount: Money.zero, currency }),
  add: (a: Price, b: Price): Result<Price, string> =>
    a.currency === b.currency
      ? ok({ amount: Money.add(a.amount, b.amount), currency: a.currency })
      : err(`Cannot add prices in different currencies: ${a.currency} vs ${b.currency}`),
  mul: (p: Price, factor: DecimalInput): Price => ({ ...p, amount: round2(p.amount.times(dec(factor))) }),
  rounded: (p: Price): Price => ({ ...p, amount: round2(p.amount) }),
})

const percent = (name: string) => (d: Decimal) =>
  d.gte(0) && d.lte(100) ? ok(d) : err(`${name} must be between 0 and 100, got ${d}`)

/** Percentage in `[0, 100]`. */
export type Percentage = Brand<Decimal, 'Percentage'>
const percentageType = decimalType<Percentage>(percent('Percentage'))
export const Percentage = Object.assign(percentageType, {
  zero: percentageType.unsafe(0),
  hundred: percentageType.unsafe(100),
  /** Multiplier of a discount of `p`% (15% → 0.85). */
  discountMultiplier: (p: Percentage): Decimal => dec(1).minus(p.dividedBy(100)),
  /** `m` discounted by `p`%, rounded. */
  applyDiscount: (p: Percentage, m: Money): Money => round2(m.times(dec(1).minus(p.dividedBy(100)))),
  /** `p`% of `m`, rounded. */
  of100: (p: Percentage, m: Money): Money => round2(m.times(p.dividedBy(100))),
})

/** VAT / sales tax rate in `[0, 100]`. */
export type TaxRate = Brand<Decimal, 'TaxRate'>
const taxRateType = decimalType<TaxRate>(percent('TaxRate'))
export const TaxRate = Object.assign(taxRateType, {
  zero: taxRateType.unsafe(0),
  czStandard: taxRateType.unsafe(21),
  czReduced: taxRateType.unsafe(12),
  taxOnNet: (r: TaxRate, net: Money): Money => round2(net.times(r.dividedBy(100))),
  netToGross: (r: TaxRate, net: Money): Money => round2(net.plus(round2(net.times(r.dividedBy(100))))),
})
