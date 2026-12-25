import { z } from 'zod'

/** One case of a tagged union: `{ _tag: 'Name', ...fields }`. */
export function variant<const Tag extends string>(tag: Tag): z.ZodObject<{ _tag: z.ZodLiteral<Tag> }>
export function variant<const Tag extends string, S extends z.ZodRawShape>(
  tag: Tag,
  shape: S,
): z.ZodObject<{ _tag: z.ZodLiteral<Tag> } & S>
export function variant(tag: string, shape: z.ZodRawShape = {}) {
  return z.object({ _tag: z.literal(tag), ...shape })
}

type Variants = readonly [z.ZodObject, ...z.ZodObject[]]

/** A tagged union of [[variant]]s (the Scala stacks' `enum` with payloads). */
export const tagged = <const V extends Variants>(...variants: V) =>
  z.discriminatedUnion('_tag', variants as never) as unknown as z.ZodDiscriminatedUnion<V, '_tag'>

/** A list field; a missing field decodes as empty. */
export const list = <S extends z.ZodType>(item: S) => z.array(item).default([])

/** An object used as a map from string-like keys; a missing field decodes as empty. */
export const dict = <V extends z.ZodType>(value: V) => z.record(z.string(), value).default({})

/** A map keyed by the cases of a string enum (any subset of the keys). */
export const enumDict = <K extends z.ZodEnum, V extends z.ZodType>(keys: K, value: V) => z.partialRecord(keys, value)

export type Tagged = { readonly _tag: string }
/** The member of a tagged union with tag `T`. */
export type Case<U extends Tagged, T extends U['_tag']> = Extract<U, { _tag: T }>
