import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { Decimals } from '@mpb/shared'
import type { z } from 'zod'

/** Golden values and HTTP exchanges recorded from the Scala (`zio`) stack, with its `{"Case": {…}}` unions rewritten to
 * this stack's `{_tag: 'Case', …}`. They pin the wire format, the domain results and the error texts across stacks.
 */
const root = join(import.meta.dirname, '../golden')
const read = (path: string) => readFileSync(join(root, path), 'utf8')

/** The recorded JSON of `golden/<path>.json` (usually an array of values). */
export const golden = <T = unknown>(path: string): T => JSON.parse(read(`${path}.json`)) as T
/** Names (without extension) of every golden file of a context. */
export const goldenFiles = (dir: string): string[] =>
  readdirSync(join(root, dir))
    .filter(f => f.endsWith('.json'))
    .map(f => f.slice(0, -5))

export type HttpExchange = {
  name: string
  note?: string
  method: string
  path: string
  requestHeaders: Record<string, string>
  requestBody: unknown
  requestBodyBytes?: { length: number; sha256: string; base64?: string }
  status: number
  responseHeaders: Record<string, string>
  responseBody: unknown
  responseBodyBytes?: { length: number; sha256: string; base64?: string }
}
export const httpExchanges = (bff: 'storefront' | 'backoffice' | 'system'): HttpExchange[] =>
  read(`http/${bff}.jsonl`)
    .trim()
    .split('\n')
    .map(l => JSON.parse(l) as HttpExchange)

const DECIMAL = /^-?\d+(\.\d+)?([eE][+-]?\d+)?$/
const INSTANT = /^\d{4}-\d\d-\d\dT\d\d:\d\d(:\d\d(\.\d+)?)?Z$/

/** JSON as this stack writes it: decimals without trailing zeros, instants with milliseconds, sorted keys. */
export function normalize(value: unknown): unknown {
  if (typeof value === 'string') {
    if (INSTANT.test(value)) return new Date(value).toISOString()
    if (DECIMAL.test(value) && value.includes('.')) return value.replace(/0+$/, '').replace(/\.$/, '')
    return value
  }
  if (Decimals.isDecimal(value)) return normalize(value.toString())
  if (Array.isArray(value)) return value.map(normalize)
  if (value && typeof value === 'object')
    return Object.fromEntries(
      Object.entries(value)
        .filter(([, v]) => v !== undefined)
        .sort(([a], [b]) => (a < b ? -1 : 1))
        .map(([k, v]) => [k, normalize(v)]),
    )
  return value
}

/** Asserts that `schema` decodes every golden value of `path` and that re-encoding gives the same JSON. */
export function checkRoundTrip(path: string, schema: z.ZodType): { decoded: unknown[]; mismatches: string[] } {
  const values = golden<unknown[]>(path)
  const mismatches: string[] = []
  const decoded = values.map((raw, i) => {
    const r = schema.safeParse(raw)
    if (!r.success) {
      mismatches.push(`${path}[${i}] does not decode: ${r.error.message}`)
      return undefined
    }
    const again = JSON.stringify(normalize(JSON.parse(JSON.stringify(r.data))))
    const expected = JSON.stringify(normalize(raw))
    if (again !== expected) mismatches.push(`${path}[${i}]\n  expected ${expected}\n  actual   ${again}`)
    return r.data
  })
  return { decoded, mismatches }
}
