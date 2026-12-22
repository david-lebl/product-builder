/** What event handler props of the kit accept: sync or async, always started through `run`. */
export type Action = () => unknown

// Captured at load time, so tests that fake timers later do not stall `idle` / `settled`.
const realSetTimeout = globalThis.setTimeout

/** Lets every already queued microtask and event run. */
export const nextTask = (): Promise<void> => new Promise(resolve => realSetTimeout(resolve, 0))

const running = new Set<Promise<unknown>>()

const isPromise = (x: unknown): x is PromiseLike<unknown> =>
  typeof x === 'object' && x !== null && 'then' in x && typeof x.then === 'function'

/** Whether an error only says that the work was cancelled. */
export const isAbort = (e: unknown): boolean =>
  typeof e === 'object' && e !== null && 'name' in e && e.name === 'AbortError'

/** Starts an event handler's work. It runs synchronously up to its first `await` (so a click that only updates refs is
 * rendered before the browser paints); the rest is tracked by `idle`, and failures are logged, never lost silently.
 */
export function run(program: Action): void {
  const failed = (e: unknown) => {
    if (!isAbort(e)) console.error('UI program failed:', e)
  }
  try {
    const result = program()
    if (!isPromise(result)) return
    const tracked: Promise<unknown> = Promise.resolve(result)
      .catch(failed)
      .finally(() => running.delete(tracked))
    running.add(tracked)
  } catch (e) {
    failed(e)
  }
}

export const isIdle = (): boolean => running.size === 0

/** Waits until no program started by `run` is still running. */
export async function idle(): Promise<void> {
  do {
    await nextTask()
    await Promise.all(running)
  } while (!isIdle())
}
