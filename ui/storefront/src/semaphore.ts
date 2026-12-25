import type { LoadContext } from '@mpb/ui-kit'

/** Bounds how many requests of a page run at once. A superseded load gives its permit back at once. */
export class Semaphore {
  #free: number
  readonly #waiting: (() => void)[] = []

  constructor(permits: number) {
    this.#free = permits
  }

  /** Runs `task` for the load `ctx` once a permit is free. */
  async withPermit<A>(ctx: LoadContext, task: () => Promise<A>): Promise<A> {
    if (this.#free > 0) this.#free--
    else await new Promise<void>(resolve => this.#waiting.push(resolve))
    try {
      ctx.signal.throwIfAborted()
      return await ctx.wait(task())
    } finally {
      // Hand the permit straight to the next in line.
      const next = this.#waiting.shift()
      if (next) next()
      else this.#free++
    }
  }
}
