import { Decimals } from './decimal.ts'

/** Structural equality of domain values (plain objects, arrays, decimals); `undefined` fields equal absent ones. */
export function deepEqual(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false
  if (Decimals.isDecimal(a)) return Decimals.isDecimal(b) && a.eq(b)
  if (Decimals.isDecimal(b)) return false
  if (Array.isArray(a)) return Array.isArray(b) && a.length === b.length && a.every((x, i) => deepEqual(x, b[i]))
  if (Array.isArray(b)) return false
  const ao = a as Record<string, unknown>
  const bo = b as Record<string, unknown>
  for (const k of new Set([...Object.keys(ao), ...Object.keys(bo)])) if (!deepEqual(ao[k], bo[k])) return false
  return true
}
