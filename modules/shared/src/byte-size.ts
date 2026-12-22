import { type Brand, intType } from './newtype.ts'
import { ok } from './result.ts'

/** A non-negative number of bytes (upload limits, part sizes, stored object sizes). */
export type ByteSize = Brand<number, 'ByteSize'>
const clamp = (n: number): ByteSize => Math.max(0, n) as ByteSize
const type = intType<ByteSize>(n => ok(Math.max(0, n)))
const units: [number, string][] = [
  [2 ** 40, 'tib'],
  [2 ** 30, 'gib'],
  [2 ** 20, 'mib'],
  [2 ** 10, 'kib'],
]
export const ByteSize = Object.assign(type, {
  zero: clamp(0),
  bytes: clamp,
  kib: (n: number): ByteSize => clamp(n * 2 ** 10),
  mib: (n: number): ByteSize => clamp(n * 2 ** 20),
  gib: (n: number): ByteSize => clamp(n * 2 ** 30),
  add: (a: ByteSize, b: ByteSize): ByteSize => clamp(a + b),
  sub: (a: ByteSize, b: ByteSize): ByteSize => clamp(a - b),
  min: (a: ByteSize, b: ByteSize): ByteSize => (a <= b ? a : b),
  max: (a: ByteSize, b: ByteSize): ByteSize => (a >= b ? a : b),
  /** The coarsest lossless binary unit: `64.mib`, `1000.bytes`, `ByteSize.Zero`. */
  show: (s: ByteSize): string => {
    if (s === 0) return 'ByteSize.Zero'
    const u = units.find(([n]) => s % n === 0)
    return u ? `${s / u[0]}.${u[1]}` : `${s}.bytes`
  },
})
