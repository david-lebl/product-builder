/** Source of unique, increasing numbers for human-friendly ids (`ord-N`, `ORD-YYYY-NNNN`). In memory for the demo,
 * a PostgreSQL `SEQUENCE` in persistent runtimes.
 */
export type IdSequence = { next(): Promise<number> }

export const inMemoryIdSequence = (start = 0): IdSequence => {
  let n = start
  return { next: async () => ++n }
}
