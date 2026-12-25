import { derived, idle, Loaders, ref, run, sleep } from '@mpb/ui-kit'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const gate = () => Promise.withResolvers<void>()

describe('Loaders', () => {
  let loaders: Loaders
  beforeEach(() => {
    loaders = new Loaders()
  })
  afterEach(() => {
    loaders.close()
    vi.restoreAllMocks()
  })

  it('latest loads the current key and settled waits for the load', async () => {
    const key = ref(1)
    const out: number[] = []
    loaders.latest(key, async k => {
      await sleep(20)
      out.push(k)
    })
    await loaders.settled()
    expect(out).toEqual([1])
    key.set(2)
    await loaders.settled()
    expect(out).toEqual([1, 2])
  })

  it('a key change aborts the load still in flight, so its result is never published', async () => {
    const key = ref('stale')
    const { promise, resolve } = gate()
    const viaPublish: string[] = []
    const viaWait: string[] = []
    let staleSignal: AbortSignal | undefined
    loaders.latest(key, async (k, ctx) => {
      if (k === 'stale') {
        staleSignal = ctx.signal
        await promise
      }
      ctx.publish(() => viaPublish.push(k))
    })
    loaders.latest(key, async (k, ctx) => {
      if (k === 'stale') await ctx.wait(promise)
      viaWait.push(k)
    })
    key.set('fresh')
    expect(staleSignal?.aborted).toBe(true) // synchronously, inside the write
    await loaders.settled() // does not wait for the superseded load
    resolve()
    await sleep(5)
    expect(viaPublish).toEqual(['fresh'])
    expect(viaWait).toEqual(['fresh'])
  })

  it('several writes in one handler cause one load, for the final state', async () => {
    const a = ref(1)
    const b = ref(1)
    const seen: string[] = []
    loaders.latest(
      () => `${a()}/${b()}`,
      k => seen.push(k),
    )
    a.set(2)
    b.set(2)
    await loaders.settled()
    expect(seen).toEqual(['1/1', '2/2'])
  })

  it('an equal key restarts nothing', async () => {
    const key = ref({ id: 1, tags: ['a'] })
    const load = vi.fn()
    loaders.latest(() => ({ id: key().id }), load)
    key.set({ id: 1, tags: ['b'] })
    await loaders.settled()
    expect(load).toHaveBeenCalledTimes(1)
  })

  it('loads die with the loaders and with a stopped observer', async () => {
    const key = ref(1)
    const out: number[] = []
    const load = async (k: number, ctx: { signal: AbortSignal }) => {
      await sleep(20, ctx.signal)
      out.push(k)
    }
    const stop = loaders.latest(key, load)
    stop()
    loaders.latest(key, load)
    loaders.close()
    key.set(2)
    await sleep(40)
    await loaders.settled() // nothing is left registered
    expect(out).toEqual([])
  })

  it("work observed inside a value's scope stops when that value is superseded", async () => {
    const outer = ref('a')
    const inner = ref(0)
    const seen: string[] = []
    loaders.observe(outer, o => {
      loaders.latest(inner, i => seen.push(`${o}${i}`))
    })
    await loaders.settled()
    outer.set('b')
    await loaders.settled()
    inner.set(1)
    await loaders.settled()
    // "a" stopped observing `inner` once "b" took over: only "b" reacts to the inner change
    expect(seen).toEqual(['a0', 'b0', 'b1'])
  })

  it('a failing load is logged and the next value still loads', async () => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    const key = ref(0)
    let out = 0
    loaders.latest(key, k => {
      if (k === 0) throw new Error('boom')
      out = k
    })
    await loaders.settled()
    expect(log).toHaveBeenCalledTimes(1)
    key.set(1)
    await loaders.settled()
    expect(out).toBe(1)
  })

  it('latestEach restarts only the entries that changed', async () => {
    const entries = ref<Record<string, number>>({ a: 1, b: 1 })
    const started: string[] = []
    const aborted: string[] = []
    const finished: string[] = []
    loaders.latestEach(entries, async (k, v, ctx) => {
      started.push(`${k}${v}`)
      ctx.signal.addEventListener('abort', () => aborted.push(`${k}${v}`))
      await sleep(20, ctx.signal)
      finished.push(`${k}${v}`)
    })
    await sleep(5)
    entries.set({ a: 1, b: 2, c: 1 })
    await loaders.settled()
    expect(started).toEqual(['a1', 'b1', 'b2', 'c1'])
    expect(aborted).toEqual(['b1'])
    expect(finished).toEqual(['a1', 'b2', 'c1'])
    entries.set({ a: 1 })
    await loaders.settled()
    expect(started).toHaveLength(4)
  })

  it('a load that supersedes itself stops publishing; the load for the new key finishes', async () => {
    const key = ref(0)
    const out: string[] = []
    loaders.latest(key, async (k, ctx) => {
      await ctx.wait(sleep(1))
      ctx.publish(() => key.update(n => (n < 2 ? n + 1 : n)))
      ctx.publish(() => out.push(`done ${k}`))
    })
    await loaders.settled()
    expect(out).toEqual(['done 2'])
  })

  it('spawn runs to completion and settled waits for it and for running handlers', async () => {
    const out: string[] = []
    loaders.spawn(async () => {
      await sleep(10)
      out.push('spawned')
    })
    run(async () => {
      await sleep(20)
      out.push('handled')
    })
    await loaders.settled()
    expect(out).toEqual(['spawned', 'handled'])
  })
})

describe('ref, derived and run', () => {
  it('skips structurally equal writes, asking decimals through eq', () => {
    class Dec {
      n: number
      constructor(n: number) {
        this.n = n
      }
      eq(o: unknown) {
        return o instanceof Dec && o.n === this.n
      }
    }
    const state = ref({ price: new Dec(1), note: undefined as string | undefined })
    const before = state()
    state.set({ price: new Dec(1), note: undefined })
    expect(state()).toBe(before)
    state.set({ price: new Dec(2), note: undefined })
    expect(state().price.n).toBe(2)
    const file = ref(new File(['a'], 'a.txt'))
    const other = new File(['b'], 'b.txt')
    file.set(other) // class instances compare by identity
    expect(file.peek()).toBe(other)
  })

  it('holds functions as plain values', () => {
    const f = ref<() => number>(() => 1)
    f.set(() => 2)
    expect(f()()).toBe(2)
  })

  it('derived follows its refs outside components', () => {
    const n = ref(1)
    const double = derived(() => n() * 2)
    n.set(4)
    expect(double()).toBe(8)
  })

  it('run logs failures and idle waits for async programs', async () => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    let done = false
    run(async () => {
      await sleep(10)
      done = true
    })
    run(() => Promise.reject(new Error('boom')))
    run(() => {
      throw new Error('sync boom')
    })
    await idle()
    expect(done).toBe(true)
    expect(log).toHaveBeenCalledTimes(2)
    log.mockRestore()
  })
})
