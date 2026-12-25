/** A lazily loaded, invalidatable in-process copy of one value (read-through cache).
 *
 * Concurrent callers share one in-flight load; `invalidate` drops the slot, and a load already running then still
 * answers its waiters but never overwrites a newer entry; a failed load is not cached. Per process: coherent only
 * while every write goes through the same instance.
 */
export class CachedValue<A> {
  #slot: Promise<A> | undefined
  readonly #load: () => Promise<A>

  constructor(load: () => Promise<A>) {
    this.#load = load
  }

  get(): Promise<A> {
    if (this.#slot) return this.#slot
    const fresh: Promise<A> = this.#load()
    this.#slot = fresh
    fresh.catch(() => {
      if (this.#slot === fresh) this.#slot = undefined
    })
    return fresh
  }

  /** Drops the cached value (call after every write of the underlying data). */
  invalidate(): void {
    this.#slot = undefined
  }
}
