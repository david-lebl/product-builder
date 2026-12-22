import { type Brand, err, ok, stringType } from '@mpb/shared'

/** Ids travel in URLs and blob paths, so only letters, digits, `-`, `_` and `.` are allowed. */
const tokenType = <T>(name: string) =>
  stringType<T>(raw => {
    const trimmed = raw.trim()
    if (!trimmed) return err(`${name} must not be empty`)
    if (trimmed.length > 64) return err(`${name} must be at most 64 characters`)
    if (!/^[\p{L}\p{Nd}\-_.]+$/u.test(trimmed)) return err(`${name} may only contain letters, digits, '-', '_' and '.'`)
    return ok(trimmed)
  })

export type ElementId = Brand<string, 'ElementId'>
export const ElementId = tokenType<ElementId>('ElementId')

export type PageId = Brand<string, 'PageId'>
export const PageId = tokenType<PageId>('PageId')

/** Identifies an image used by a design. Content-addressed (`sha256`-derived) when known, so the same photo uploaded
 * twice is stored once — locally and on the server.
 */
export type AssetId = Brand<string, 'AssetId'>
export const AssetId = tokenType<AssetId>('AssetId')

export type ProductionProfileId = Brand<string, 'ProductionProfileId'>
export const ProductionProfileId = tokenType<ProductionProfileId>('ProductionProfileId')

export type ProductionOutputId = Brand<string, 'ProductionOutputId'>
export const ProductionOutputId = tokenType<ProductionOutputId>('ProductionOutputId')
