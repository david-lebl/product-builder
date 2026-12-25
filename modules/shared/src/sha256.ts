import { type Brand, stringType } from './newtype.ts'
import { err, ok } from './result.ts'

/** A lowercase hex SHA-256 digest (64 characters). */
export type Sha256Digest = Brand<string, 'Sha256Digest'>
export const Sha256Digest = stringType<Sha256Digest>(raw => {
  const normalized = raw.trim().toLowerCase()
  return /^[0-9a-f]{64}$/.test(normalized) ? ok(normalized) : err(`Invalid SHA-256 digest: '${raw}'`)
})

/** Mutable incremental hasher. */
export type Sha256Hasher = {
  update(bytes: Uint8Array): void
  /** Ends the hash; the hasher must not be used afterwards. */
  digest(): Sha256Digest
}

const K = new Uint32Array(64)
const INITIAL = new Uint32Array(8)
{
  // FIPS 180-4: fractional parts of the cube/square roots of the first primes, computed exactly with BigInt.
  const root = (n: bigint, k: bigint): bigint => {
    let lo = 0n
    let hi = n
    while (lo < hi) {
      const mid = (lo + hi + 1n) >> 1n
      if (mid ** k <= n) lo = mid
      else hi = mid - 1n
    }
    return lo
  }
  let found = 0
  for (let n = 2; found < 64; n++) {
    let prime = true
    for (let d = 2; d * d <= n; d++) if (n % d === 0) prime = false
    if (!prime) continue
    if (found < 8) INITIAL[found] = Number(root(BigInt(n) << 64n, 2n) & 0xffffffffn)
    K[found++] = Number(root(BigInt(n) << 96n, 3n) & 0xffffffffn)
  }
}

const rotr = (x: number, n: number) => (x >>> n) | (x << (32 - n))

/** Portable SHA-256: Web Crypto cannot hash incrementally, and domain code must run in the browser. */
class PortableSha256 implements Sha256Hasher {
  readonly #h = INITIAL.slice()
  readonly #w = new Uint32Array(64)
  readonly #block = new Uint8Array(64)
  #fill = 0
  #length = 0

  update(bytes: Uint8Array): void {
    this.#length += bytes.length
    let pos = 0
    if (this.#fill > 0) {
      pos = Math.min(64 - this.#fill, bytes.length)
      this.#block.set(bytes.subarray(0, pos), this.#fill)
      this.#fill += pos
      if (this.#fill < 64) return
      this.#compress(this.#block, 0)
      this.#fill = 0
    }
    for (; pos + 64 <= bytes.length; pos += 64) this.#compress(bytes, pos)
    this.#block.set(bytes.subarray(pos))
    this.#fill = bytes.length - pos
  }

  digest(): Sha256Digest {
    const bits = BigInt(this.#length) * 8n
    const padding = new Uint8Array((this.#fill < 56 ? 56 : 120) - this.#fill + 8)
    padding[0] = 0x80
    new DataView(padding.buffer).setBigUint64(padding.length - 8, bits)
    this.update(padding)
    return Array.from(this.#h, x => x.toString(16).padStart(8, '0')).join('') as Sha256Digest
  }

  #compress(b: Uint8Array, at: number): void {
    const w = this.#w
    const H = this.#h
    for (let j = 0, i = at; j < 16; j++, i += 4) w[j] = (b[i]! << 24) | (b[i + 1]! << 16) | (b[i + 2]! << 8) | b[i + 3]!
    for (let j = 16; j < 64; j++) {
      const x = w[j - 15]!
      const y = w[j - 2]!
      const s0 = rotr(x, 7) ^ rotr(x, 18) ^ (x >>> 3)
      const s1 = rotr(y, 17) ^ rotr(y, 19) ^ (y >>> 10)
      w[j] = (w[j - 16]! + s0 + w[j - 7]! + s1) | 0
    }
    let [a, b1, c, d, e, f, g, h] = H as unknown as [number, number, number, number, number, number, number, number]
    for (let t = 0; t < 64; t++) {
      const s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)
      const t1 = (h + s1 + ((e & f) ^ (~e & g)) + K[t]! + w[t]!) | 0
      const s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)
      const t2 = (s0 + ((a & b1) ^ (a & c) ^ (b1 & c))) | 0
      h = g
      g = f
      f = e
      e = (d + t1) | 0
      d = c
      c = b1
      b1 = a
      a = (t1 + t2) | 0
    }
    H[0]! += a
    H[1]! += b1
    H[2]! += c
    H[3]! += d
    H[4]! += e
    H[5]! += f
    H[6]! += g
    H[7]! += h
  }
}

let factory: () => Sha256Hasher = () => new PortableSha256()

export const Sha256 = {
  hasher: (): Sha256Hasher => factory(),
  digest: (bytes: Uint8Array): Sha256Digest => {
    const h = factory()
    h.update(bytes)
    return h.digest()
  },
  ofText: (text: string): Sha256Digest => Sha256.digest(new TextEncoder().encode(text)),
  portable: (): Sha256Hasher => new PortableSha256(),
  /** Servers install the platform's native hasher at start-up. */
  use: (native: () => Sha256Hasher): void => {
    factory = native
  },
}
