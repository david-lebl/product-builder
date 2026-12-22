import { z } from 'zod'
import { type Decimal, type DecimalInput, DecimalSchema, dec } from './decimal.ts'
import { err, ok, type Result } from './result.ts'

declare const brand: unique symbol
/** A nominal type over `A`; values are made by smart constructors (`X.of`) or, for trusted input, `X.unsafe`. */
export type Brand<A, Name extends string> = A & { readonly [brand]: { readonly [K in Name]: true } }

/** A branded type's companion: its Zod schema (usable directly in `z.object`) plus constructors. */
export type Newtype<T, Raw> = z.ZodType<T, string | number> & {
  /** Validates (and normalises) `raw`. */
  of(raw: Raw): Result<T, string>
  /** Wraps a trusted value without validation. */
  unsafe(raw: Raw): T
}

type Check<A> = (raw: A) => Result<A, string>

const make = <T, Raw>(wire: z.ZodType, check: Check<Raw>, wrap: (raw: Raw) => unknown = x => x): Newtype<T, Raw> => {
  const schema = wire.transform((raw, ctx) => {
    const r = check(raw as Raw)
    if (r.ok) return r.value as unknown as T
    ctx.addIssue({ code: 'custom', message: r.error })
    return z.NEVER
  })
  return Object.assign(schema, {
    of: (raw: Raw) => check(wrap(raw) as Raw) as unknown as Result<T, string>,
    unsafe: (raw: Raw) => wrap(raw) as T,
  }) as unknown as Newtype<T, Raw>
}

/** A branded string with a custom check (which may normalise). */
export const stringType = <T>(check: Check<string>): Newtype<T, string> => make<T, string>(z.string(), check)

/** A trimmed, non-empty branded string: every identifier. */
export const idType = <T>(name: string): Newtype<T, string> =>
  stringType<T>(raw => {
    const trimmed = raw.trim()
    return trimmed ? ok(trimmed) : err(`${name} must not be empty`)
  })

/** A branded integer. */
export const intType = <T>(check: Check<number>): Newtype<T, number> => make<T, number>(z.int(), check)

/** A branded [[Decimal]] (accepts numbers and strings in constructors, a string on the wire). */
export const decimalType = <T>(check: Check<Decimal>): Newtype<T, DecimalInput> =>
  make<T, Decimal>(DecimalSchema, check, dec as never) as unknown as Newtype<T, DecimalInput>
