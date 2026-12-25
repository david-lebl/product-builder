import type { Case } from '@mpb/shared'

/** `value` when it is the `tag` case, for `<Show when>` / `<Match when>` over a sum type. */
export const caseOf = <U extends { _tag: string }, Tag extends U['_tag']>(
  value: U,
  tag: Tag,
): Case<U, Tag> | undefined => (value._tag === tag ? (value as Case<U, Tag>) : undefined)
