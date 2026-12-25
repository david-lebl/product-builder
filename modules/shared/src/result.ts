/** The outcome of an operation with typed, expected failures. Defects (bugs, infrastructure) are thrown instead. */
export type Result<A, E> = Ok<A> | Err<E>
export type Ok<A> = { readonly ok: true; readonly value: A }
export type Err<E> = { readonly ok: false; readonly error: E }

/** An asynchronous operation with typed failures (the `IO[E, A]` of the Scala stacks). */
export type AsyncResult<A, E> = Promise<Result<A, E>>

export function ok(): Ok<void>
export function ok<A>(value: A): Ok<A>
export function ok<A>(value?: A): Ok<A | undefined> {
  return { ok: true, value }
}

export const err = <E>(error: E): Err<E> => ({ ok: false, error })

export const Result = {
  map: <A, E, B>(r: Result<A, E>, f: (a: A) => B): Result<B, E> => (r.ok ? ok(f(r.value)) : r),
  mapError: <A, E, F>(r: Result<A, E>, f: (e: E) => F): Result<A, F> => (r.ok ? r : err(f(r.error))),
  flatMap: <A, E, B, F>(r: Result<A, E>, f: (a: A) => Result<B, F>): Result<B, E | F> => (r.ok ? f(r.value) : r),
  /** The value, or `undefined` on failure. */
  toOption: <A, E>(r: Result<A, E>): A | undefined => (r.ok ? r.value : undefined),
  getOrElse: <A, E>(r: Result<A, E>, fallback: A): A => (r.ok ? r.value : fallback),
  /** Lifts an optional value, failing with `error` when absent. */
  fromOption: <A, E>(a: A | undefined | null, error: () => E): Result<A, E> =>
    a === undefined || a === null ? err(error()) : ok(a),
  /** Every value, or the first failure. */
  all: <A, E>(rs: Iterable<Result<A, E>>): Result<A[], E> => {
    const out: A[] = []
    for (const r of rs) {
      if (!r.ok) return r
      out.push(r.value)
    }
    return ok(out)
  },
  /** Every value, or ALL failures (error-accumulating validation). */
  accumulate: <A, E>(rs: Iterable<Result<A, E | readonly E[]>>): Result<A[], NonEmpty<E>> => {
    const out: A[] = []
    const errors: E[] = []
    for (const r of rs) {
      if (r.ok) out.push(r.value)
      else if (Array.isArray(r.error)) errors.push(...(r.error as E[]))
      else errors.push(r.error as E)
    }
    return isNonEmpty(errors) ? err(errors) : ok(out)
  },
  /** The value; a failure becomes a thrown defect (seeding, wiring and tests only). */
  orThrow: <A, E>(r: Result<A, E>): A => {
    if (r.ok) return r.value
    throw r.error instanceof Error ? r.error : new Error(`Unexpected failure: ${JSON.stringify(r.error)}`)
  },
}

export type NonEmpty<A> = readonly [A, ...A[]]
export const isNonEmpty = <A>(as: readonly A[]): as is NonEmpty<A> => as.length > 0

/** Compile-time exhaustiveness check for `switch` defaults. */
export function absurd(x: never): never {
  throw new Error(`Unhandled case: ${JSON.stringify(x)}`)
}
