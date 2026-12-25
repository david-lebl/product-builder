import { Decimals } from '@mpb/shared'

/** Compact technical rendering of a domain value for the read-only inspectors: a tagged case prints as
 * `Tag(field, …)`, a list as `[a, b]`, any other object as `{key: value, …}`. Absent fields are left out.
 */
export function describeValue(value: unknown): string {
  if (typeof value !== 'object' || value === null || Decimals.isDecimal(value)) return String(value)
  if (Array.isArray(value)) return `[${value.map(describeValue).join(', ')}]`
  const { _tag, ...fields } = value as Record<string, unknown>
  const present = Object.entries(fields).filter(([, v]) => v !== undefined)
  if (typeof _tag !== 'string') return `{${present.map(([k, v]) => `${k}: ${describeValue(v)}`).join(', ')}}`
  return present.length > 0 ? `${_tag}(${present.map(([, v]) => describeValue(v)).join(', ')})` : _tag
}
