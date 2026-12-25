import { batch, createComputed, createMemo, createRoot, getOwner, onCleanup } from 'solid-js'
import { structurallyEqual } from './equality.ts'
import { isAbort, isIdle, nextTask, run } from './run.ts'

/** What a load gets to stay harmless once a newer one superseded it. */
export type LoadContext = {
  /** Aborted when the load is superseded or its scope ends. Pass it to `fetch`, `sleep`, … */
  readonly signal: AbortSignal
  /** Awaits `work`, but ends the load (rejects with `AbortError`, which `Loaders` swallows) as soon as it is
   * superseded: `const quote = await ctx.wait(facade.quote(cmd))`.
   */
  wait<T>(work: PromiseLike<T> | T): Promise<T>
  /** Runs the state writes in `write` as one update, or does nothing when the load was superseded. */
  publish(write: () => void): void
}

export type Load = (ctx: LoadContext) => unknown
export type Stop = () => void

/** Waits `ms`; rejects with `AbortError` once `signal` aborts (debouncing: `await sleep(150, ctx.signal)`). */
export const sleep = (ms: number, signal?: AbortSignal): Promise<void> =>
  new Promise((resolve, reject) => {
    signal?.throwIfAborted()
    const abort = () => {
      clearTimeout(timer)
      reject(signal?.reason)
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', abort)
      resolve()
    }, ms)
    signal?.addEventListener('abort', abort, { once: true })
  })

function contextOf(signal: AbortSignal): LoadContext {
  return {
    signal,
    wait: work =>
      new Promise((resolve, reject) => {
        const abort = () => reject(signal.reason)
        signal.addEventListener('abort', abort, { once: true })
        Promise.resolve(work)
          .then(resolve, reject)
          .finally(() => signal.removeEventListener('abort', abort))
        if (signal.aborted) abort()
      }),
    publish: write => {
      if (!signal.aborted) batch(write)
    },
  }
}

/** Background loads derived from UI state.
 *
 * Event handlers never await network I/O: they only set state, and loads *observe* that state. The first value of a key
 * is set up at once. A change aborts the running load synchronously, inside the write, and starts the next one in a
 * microtask, so a handler writing several refs causes one load, for the final state.
 *
 * Observers and loads live until the reactive scope that started them ends (an enclosing `observe` value, a
 * component), their returned `Stop` is called, or `close()`. Started from a plain state class they live until `close()`.
 */
export class Loaders {
  readonly #stops = new Set<Stop>()
  readonly #active = new Set<object>()
  #started = 0

  /** Runs `setup` for the current value of `key` and again on every change (deep comparison), each time in a fresh
   * scope: whatever `setup` started synchronously through these loaders is stopped before the next value is set up.
   */
  observe<A>(key: () => A, setup: (value: A) => void): Stop {
    return this.#scope(() => {
      let current: A
      let stopCurrent: Stop | undefined
      let pending = false
      let closed = false
      const start = () => {
        pending = false
        this.#active.delete(start)
        if (closed) return
        this.#started++
        stopCurrent = createRoot(dispose => {
          run(() => setup(current))
          return dispose
        })
      }
      const value = createMemo(key, undefined, { equals: structurallyEqual })
      let first = true
      createComputed(() => {
        current = value()
        stopCurrent?.()
        stopCurrent = undefined
        if (first || pending) return
        pending = true
        this.#active.add(start)
        queueMicrotask(start)
      })
      onCleanup(() => {
        closed = true
        this.#active.delete(start)
        stopCurrent?.()
      })
      first = false
      start()
    })
  }

  /** Starts `load` for the current value of `key` and again on every change, which aborts the running load. */
  latest<A>(key: () => A, load: (value: A, ctx: LoadContext) => unknown): Stop {
    return this.observe(key, value => {
      this.fork(ctx => load(value, ctx))
    })
  }

  /** `latest` for every entry of a record, independently: when one entry's value changes or the entry disappears, only
   * its load is aborted; the other entries' loads keep running.
   */
  latestEach<K extends string, A>(
    entries: () => Readonly<Partial<Record<K, A>>>,
    load: (key: K, value: A, ctx: LoadContext) => unknown,
  ): Stop {
    return this.#scope(() => {
      const running = new Map<K, { value: A; stop: Stop }>()
      this.observe(entries, current => {
        const wanted = new Map(Object.entries(current).filter(([, v]) => v !== undefined) as [K, A][])
        for (const [key, { value, stop }] of running)
          if (!wanted.has(key) || !structurallyEqual(value, wanted.get(key))) {
            stop()
            running.delete(key)
          }
        for (const [key, value] of wanted)
          if (!running.has(key)) running.set(key, { value, stop: this.#start(ctx => load(key, value, ctx)) })
      })
      onCleanup(() => {
        for (const { stop } of running.values()) stop()
      })
    })
  }

  /** Starts `load` in the current scope (aborted when the scope ends). */
  fork(load: Load): Stop {
    const stop = this.#start(load)
    if (getOwner()) onCleanup(stop)
    return stop
  }

  /** Starts a one-off `load` from an event handler: it runs to completion, nothing supersedes it, and `settled` waits
   * for it. Prefer `latest` for anything a newer state should cancel.
   */
  spawn(load: Load): void {
    this.#track(load, new AbortController().signal)
  }

  /** Waits until every observer has set up its key's current value, every load has finished and no event handler is
   * still running; confirmed by a second pass, because a finished load may have changed another observer's key.
   * Never await it inside a load or a `run` program: it would wait for itself.
   */
  async settled(): Promise<void> {
    for (;;) {
      await nextTask()
      const started = this.#started
      if (!this.#quiet()) continue
      await nextTask()
      if (this.#quiet() && started === this.#started) return
    }
  }

  /** Stops every observer and aborts every running load except `spawn`ed ones (page unload, end of a test). */
  close(): void {
    for (const stop of [...this.#stops]) stop()
  }

  #quiet(): boolean {
    return this.#active.size === 0 && isIdle()
  }

  #scope(body: () => void): Stop {
    const stop = createRoot(dispose => {
      const end = () => {
        if (this.#stops.delete(end)) dispose()
      }
      this.#stops.add(end)
      body()
      return end
    })
    if (getOwner()) onCleanup(stop)
    return stop
  }

  #start(load: Load): Stop {
    const controller = new AbortController()
    const stop = () => {
      this.#stops.delete(stop)
      controller.abort()
    }
    this.#stops.add(stop)
    this.#track(load, controller.signal, () => this.#stops.delete(stop))
    return stop
  }

  /** Runs `load`; failures are logged unless it was aborted. An aborted load no longer counts as active, even if it
   * ignores its signal.
   */
  #track(load: Load, signal: AbortSignal, onDone: () => void = () => {}): void {
    this.#started++
    const entry = {}
    this.#active.add(entry)
    signal.addEventListener('abort', () => this.#active.delete(entry), { once: true })
    void (async () => {
      try {
        await load(contextOf(signal))
      } catch (e) {
        if (!signal.aborted && !isAbort(e)) console.error('Background load failed:', e)
      } finally {
        this.#active.delete(entry)
        onDone()
      }
    })()
  }
}
