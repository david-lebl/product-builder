import { type Accessor, createMemo, createRoot, createSignal, getOwner, untrack } from 'solid-js'
import { structurallyEqual } from './equality.ts'

/** Reactive state shared by state classes and views. Writing a value equal to the current one (deep comparison)
 * notifies nobody, so re-setting a form field or a route re-renders nothing and restarts no `Loaders` load.
 */
export type Ref<T> = {
  /** The current value; tracked when read in JSX, `derived` or a `Loaders` key. */
  (): T
  set(value: T): void
  update(f: (current: T) => T): void
  /** The current value without tracking it. */
  peek(): T
}

export function ref<T>(initial: T, equals: (a: T, b: T) => boolean = structurallyEqual): Ref<T> {
  const [value, setValue] = createSignal(initial, { equals })
  const peek = () => untrack(value)
  const set = (next: T) => void setValue(() => next)
  return Object.assign(() => value(), { set, peek, update: (f: (current: T) => T) => set(f(peek())) })
}

/** A memoized value derived from refs; notifies only when it really changes (deep comparison). Usable outside
 * components (state classes), where it lives as long as the page.
 */
export function derived<T>(f: () => T): Accessor<T> {
  const memo = () => createMemo(f, undefined, { equals: structurallyEqual })
  return getOwner() ? memo() : createRoot(memo)
}
