/** Runs the given tasks one at a time, in the order they were submitted. */
export function createSerial(): <A>(task: () => Promise<A>) => Promise<A> {
  let last: Promise<unknown> = Promise.resolve()
  return task => {
    const result = last.then(task)
    last = result.catch(() => {})
    return result
  }
}
