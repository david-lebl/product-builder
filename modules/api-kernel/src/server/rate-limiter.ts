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

class FixedWindowCounter {
  readonly #windows = new Map<string, { start: number; seen: number }>()
  readonly #max: number
  readonly #windowMs: number
  constructor(max: number, windowMs: number) {
    this.#max = max
    this.#windowMs = windowMs
  }

  tryAcquire(key: string, now: number): boolean {
    if (this.#windows.size > 50_000)
      for (const [k, w] of this.#windows) if (now - w.start >= this.#windowMs) this.#windows.delete(k)
    const existing = this.#windows.get(key)
    const current = existing && now - existing.start < this.#windowMs ? existing : { start: now, seen: 0 }
    current.seen++
    this.#windows.set(key, current)
    return current.seen <= this.#max
  }
}

type Headers = Readonly<Record<string, string | string[] | undefined>>
const first = (h: string | string[] | undefined): string | undefined => {
  const v = (Array.isArray(h) ? h[0] : h)?.split(',')[0]?.trim()
  return v || undefined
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

  /** The per-client budget is checked first, so one client cannot drain the global one. */
  allow(headers: Headers): boolean {
    const now = this.#clock()
    const client = this.config.trustProxyHeaders
      ? (first(headers['x-real-ip']) ?? first(headers['x-forwarded-for']))
      : undefined
    return (client === undefined || this.#perClient.tryAcquire(client, now)) && this.#global.tryAcquire('*', now)
  }
}
