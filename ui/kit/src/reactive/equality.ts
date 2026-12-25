type Dict = Record<string, unknown>

const isPlain = (x: object) => {
  const proto = Object.getPrototypeOf(x)
  return proto === Object.prototype || proto === null
}
const isDecimalLike = (x: object): x is { eq(other: unknown): boolean } => 'eq' in x && typeof x.eq === 'function'

/** Structural equality of UI state: plain objects (`undefined` fields equal absent ones), arrays, maps, sets, and
 * decimals (anything with an `eq` method; the kit knows no decimal library). Everything else (files, DOM nodes,
 * functions, class instances) is equal by identity only.
 */
export function structurallyEqual(a: unknown, b: unknown): boolean {
  if (Object.is(a, b)) return true
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false
  if (Array.isArray(a) || Array.isArray(b))
    return (
      Array.isArray(a) && Array.isArray(b) && a.length === b.length && a.every((x, i) => structurallyEqual(x, b[i]))
    )
  if (a.constructor !== b.constructor) return false
  if (isDecimalLike(a)) return a.eq(b)
  if (a instanceof Set) return b instanceof Set && a.size === b.size && [...a].every(x => b.has(x))
  if (a instanceof Map)
    return b instanceof Map && a.size === b.size && [...a].every(([k, v]) => b.has(k) && structurallyEqual(v, b.get(k)))
  if (!isPlain(a) || !isPlain(b)) return false
  for (const k of new Set([...Object.keys(a), ...Object.keys(b)]))
    if (!structurallyEqual((a as Dict)[k], (b as Dict)[k])) return false
  return true
}
