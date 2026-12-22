/** Fixed-window throttling of a group of routes. Behind a reverse proxy the peer address is the proxy's, so a per-client
 * budget needs a proxy that sets `X-Real-IP` / `X-Forwarded-For` (`trustProxyHeaders`; never enable it without one:
 * the headers are client-controlled otherwise). The global budget always applies.
 */
export type RateLimit = {
  readonly perClientMaxRequests: number
  readonly globalMaxRequests: number
  readonly windowSeconds: number
  readonly trustProxyHeaders: boolean
}

export const RateLimits = {
  /** Artwork uploads: announcements and parts alike. */
  uploads: { perClientMaxRequests: 200, globalMaxRequests: 6000, windowSeconds: 600, trustProxyHeaders: false },
  /** Guest sessions: every one is a database row until it expires. */
  guestSessions: { perClientMaxRequests: 30, globalMaxRequests: 3000, windowSeconds: 600, trustProxyHeaders: false },
} satisfies Record<string, RateLimit>

/** Clients tracked at once. Beyond it the one whose window started first is forgotten: it gets a fresh budget early, but
 * the global budget still holds, and a flood of made-up addresses cannot exhaust the memory.
 */
const MaxClients = 20_000

type Window = { readonly key: string; readonly start: number; seen: number }

class FixedWindowCounter {
  readonly #windows = new Map<string, Window>()
  /** The same windows in the order they started, from `#oldest` on. Not read off the map: finding its first key walks
   * over all recently deleted ones, which made every request of a flood expensive.
   */
  #started: Window[] = []
  #oldest = 0
  readonly #max: number
  readonly #windowMs: number
  constructor(max: number, windowMs: number) {
    this.#max = max
    this.#windowMs = windowMs
  }

  tryAcquire(key: string, now: number): boolean {
    while (this.#windows.size > 0 && now - this.#started[this.#oldest]!.start >= this.#windowMs) this.#forgetOldest()
    let window = this.#windows.get(key)
    if (!window) {
      if (this.#windows.size >= MaxClients) this.#forgetOldest()
      window = { key, start: now, seen: 0 }
      this.#windows.set(key, window)
      this.#started.push(window)
    }
    window.seen++
    return window.seen <= this.#max
  }

  get size(): number {
    return this.#windows.size
  }

  #forgetOldest(): void {
    this.#windows.delete(this.#started[this.#oldest++]!.key)
    if (this.#oldest >= MaxClients || this.#windows.size === 0) {
      this.#started = this.#started.slice(this.#oldest)
      this.#oldest = 0
    }
  }
}

type Headers = Readonly<Record<string, string | string[] | undefined>>
const first = (h: string | string[] | undefined): string | undefined => {
  const v = (Array.isArray(h) ? h[0] : h)?.split(',')[0]?.trim()
  // Longer than any address: made up, and not worth remembering.
  return v ? (v.length <= 64 ? v : 'invalid') : undefined
}

/** Counts requests against a [[RateLimit]]; a refused request is answered `429` with `Retry-After`. */
export class RateLimiter {
  readonly config: RateLimit
  readonly #perClient: FixedWindowCounter
  readonly #global: FixedWindowCounter
  readonly #clock: () => number

  constructor(config: RateLimit, clock: () => number = Date.now) {
    this.config = config
    this.#perClient = new FixedWindowCounter(config.perClientMaxRequests, config.windowSeconds * 1000)
    this.#global = new FixedWindowCounter(config.globalMaxRequests, config.windowSeconds * 1000)
    this.#clock = clock
  }

  /** The budget a request counts against besides the global one, when the proxy's headers name its client. */
  clientKey(headers: Headers): string | undefined {
    if (!this.config.trustProxyHeaders) return undefined
    return first(headers['x-real-ip']) ?? first(headers['x-forwarded-for'])
  }

  /** How many clients are being counted. */
  get trackedClients(): number {
    return this.#perClient.size
  }

  /** The per-client budget is checked first, so one client cannot drain the global one. */
  allow(headers: Headers): boolean {
    const now = this.#clock()
    const client = this.clientKey(headers)
    return (client === undefined || this.#perClient.tryAcquire(client, now)) && this.#global.tryAcquire('*', now)
  }
}
