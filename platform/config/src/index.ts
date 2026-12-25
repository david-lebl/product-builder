import { err, isNonEmpty, type NonEmpty, ok, Result } from '@mpb/shared'
import { z } from 'zod'

/** Environment variables (`process.env`). */
export type Env = Readonly<Record<string, string | undefined>>

/** Reads one typed value out of the environment, reporting every problem it finds. Combine readers with [[struct]]. */
export type EnvReader<A> = (env: Env) => Result<A, NonEmpty<string>>

const fail = (message: string): Result<never, NonEmpty<string>> => err([message])

const TRUE = ['true', 'yes', 'on', '1']
const FALSE = ['false', 'no', 'off', '0']
const UNITS: [RegExp, number][] = [
  [/^(ms|millis?|milliseconds?)$/, 1],
  [/^(s|secs?|seconds?)$/, 1000],
  [/^(m|mins?|minutes?)$/, 60_000],
  [/^(h|hours?)$/, 3_600_000],
  [/^(d|days?)$/, 86_400_000],
]

/** Zod types decoding the text of a variable; any string-input schema works (e.g. a branded domain type). */
export const EnvType = {
  string: z.string(),
  int: z
    .string()
    .regex(/^[+-]?\d+$/)
    .transform(Number)
    .pipe(z.int()),
  port: z.string().regex(/^\d+$/).transform(Number).pipe(z.int().min(0).max(65_535)),
  /** `true/false`, `yes/no`, `on/off`, `1/0`, in any case. */
  boolean: z
    .string()
    .toLowerCase()
    .pipe(z.enum([...TRUE, ...FALSE]))
    .transform(s => TRUE.includes(s)),
  /** `500ms`, `30s`, `5 minutes`, `24h`, `7d` → milliseconds. */
  duration: z.string().transform((raw, ctx) => {
    const [, amount, unit] = /^(\d+)\s*([a-z]+)$/.exec(raw.toLowerCase()) ?? []
    const factor = UNITS.find(([names]) => names.test(unit ?? ''))?.[1]
    if (factor !== undefined) return Number(amount) * factor
    ctx.addIssue({ code: 'custom', message: 'expected a duration' })
    return z.NEVER
  }),
  url: z.url(),
}

/** Typed optional variable; missing or blank (docker-compose's `VAR: ${VAR:-}`) is `undefined`. */
export function optional(key: string): EnvReader<string | undefined>
export function optional<S extends z.ZodType>(key: string, type: S): EnvReader<z.output<S> | undefined>
export function optional(key: string, type: z.ZodType = EnvType.string): EnvReader<unknown> {
  return env => {
    const raw = env[key]?.trim()
    if (!raw) return ok(undefined)
    const parsed = type.safeParse(raw)
    return parsed.success ? ok(parsed.data) : fail(`Invalid ${key} '${raw}'`)
  }
}

/** Typed required variable; `hint` is appended to the "not set" message. */
export function required(key: string, hint?: string): EnvReader<string>
export function required<S extends z.ZodType>(key: string, type: S, hint?: string): EnvReader<z.output<S>>
export function required(key: string, typeOrHint?: z.ZodType | string, hint?: string): EnvReader<unknown> {
  const [type, note] = typeof typeOrHint === 'object' ? [typeOrHint, hint] : [EnvType.string, typeOrHint]
  const read = optional(key, type)
  return env => {
    const value = read(env)
    return value.ok && value.value === undefined ? fail(`${key} is not set${note ? ` (${note})` : ''}`) : value
  }
}

/** Typed variable with a fallback when missing or blank. */
export function withDefault(key: string, fallback: string): EnvReader<string>
export function withDefault<S extends z.ZodType>(key: string, fallback: z.output<S>, type: S): EnvReader<z.output<S>>
export function withDefault(key: string, fallback: unknown, type: z.ZodType = EnvType.string): EnvReader<unknown> {
  const read = optional(key, type)
  return env => Result.map(read(env), value => value ?? fallback)
}

/** Comma-separated list: trims items and drops blanks. */
export const csv =
  (key: string): EnvReader<string[]> =>
  env =>
    ok(
      (env[key] ?? '')
        .split(',')
        .map(s => s.trim())
        .filter(Boolean),
    )

/** Reads the variables of the branch that `key` names (case-insensitive; `fallback` when unset), e.g. `SMTP_*` only when
 * `MAIL=smtp`. For a plain choice between values, use [[oneOf]].
 */
export const branch =
  <const B extends Record<string, EnvReader<unknown>>>(
    key: string,
    fallback: keyof B & string,
    branches: B,
  ): EnvReader<{ [K in keyof B]: B[K] extends EnvReader<infer A> ? A : never }[keyof B]> =>
  env => {
    const raw = env[key]?.trim() || fallback
    const chosen = Object.entries(branches).find(([name]) => name.toLowerCase() === raw.toLowerCase())
    return chosen
      ? (chosen[1](env) as Result<never, NonEmpty<string>>)
      : fail(`Unknown ${key} '${raw}' (expected one of: ${Object.keys(branches).join(', ')})`)
  }

/** A value that depends on no variable. */
export const always =
  <const A>(value: A): EnvReader<A> =>
  () =>
    ok(value)

/** Case-insensitive choice between names. */
export const oneOf = <const Name extends string>(
  key: string,
  fallback: NoInfer<Name>,
  names: readonly Name[],
): EnvReader<Name> =>
  branch<Record<string, EnvReader<Name>>>(key, fallback, Object.fromEntries(names.map(n => [n, always(n)])))

/** An object from one reader per field, accumulating the errors of all of them. */
export const struct =
  <A extends object>(fields: { [K in keyof A]-?: EnvReader<A[K]> }): EnvReader<A> =>
  env => {
    const errors: string[] = []
    const values: Partial<A> = {}
    for (const name of Object.keys(fields) as (keyof A)[]) {
      const field = fields[name](env)
      if (field.ok) values[name] = field.value
      else errors.push(...field.error)
    }
    return isNonEmpty(errors) ? err(errors) : ok(values as A)
  }

/** Evaluates a configuration against the environment; the error lists every invalid variable. */
export const readEnv = <A>(reader: EnvReader<A>, env: Env = process.env): Result<A, string> =>
  Result.mapError(reader(env), errors => errors.join('; '))
