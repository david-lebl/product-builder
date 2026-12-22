import type { DesignDocument } from '@mpb/design-core'

export const MaxHistory = 100
/** Edits of the same field closer together than this are one undo step. */
const CoalesceWindow = 1500

/** Undo/redo stacks of immutable document snapshots (cheap thanks to structural sharing), newest first. */
export type History = {
  past: readonly DesignDocument[]
  future: readonly DesignDocument[]
  lastKey?: string | undefined
  lastAt: number
}

export const History = {
  empty: { past: [], future: [], lastAt: 0 } as History,

  /** Records that `current` is about to be replaced; `coalesce` merges rapid edits of the same field. */
  push: (h: History, current: DesignDocument, coalesce: string | undefined, now: number): History =>
    coalesce !== undefined && h.lastKey === coalesce && now - h.lastAt < CoalesceWindow
      ? { ...h, lastAt: now, future: [] }
      : { past: [current, ...h.past].slice(0, MaxHistory), future: [], lastKey: coalesce, lastAt: now },

  undo: (h: History, current: DesignDocument): [History, DesignDocument] | undefined => {
    const [previous, ...past] = h.past
    return previous && [{ past, future: [current, ...h.future], lastAt: 0 }, previous]
  },
  redo: (h: History, current: DesignDocument): [History, DesignDocument] | undefined => {
    const [next, ...future] = h.future
    return next && [{ past: [current, ...h.past], future, lastAt: 0 }, next]
  },
}
