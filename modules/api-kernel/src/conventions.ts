import type { BlobKey } from '@mpb/shared'

/** Transport-neutral HTTP conventions shared by the server routes and the clients. */

export const API_VERSION = 'v1'

/** Error envelope on the wire: a human-readable `message` plus the typed `error`. */
export type ApiError<E> = { message: string; error: E }

/** Percent-encodes one path segment. */
export const segment = (raw: string): string => encodeURIComponent(raw)

const has = (name: string, parts: readonly string[]) => parts.some(p => name.includes(p))

/** The HTTP status of a typed error, from its tag. Wrappers of exactly one error (`{_tag: 'OrderFailure', error: {…}}`)
 * are unwrapped to the innermost cause first.
 */
export function statusOf(error: { readonly _tag: string }): number {
  const fields = Object.entries(error).filter(([k, v]) => k !== '_tag' && v !== undefined)
  if (fields.length === 1) {
    const inner = fields[0]![1] as unknown
    const wraps = fields[0]![0] === 'error' || fields[0]![0] === 'reason' || fields[0]![0] === 'cause'
    if (wraps && typeof inner === 'object' && inner !== null && '_tag' in inner)
      return statusOf(inner as { _tag: string })
  }
  const name = error._tag
  if (has(name, ['Unauthenticated', 'InvalidCredentials', 'SessionExpired', 'SessionNotFound', 'SessionRevoked']))
    return 401
  if (
    has(name, [
      'Forbidden',
      'AccessDenied',
      'NotOwned',
      'NotACustomerSession',
      'NotAShopperSession',
      'NotAnEmployeeSession',
      'AccountNotActive',
    ])
  )
    return 403
  if (name === 'UploadExpired') return 410
  if (name === 'TooManyOpenUploads') return 429
  if (name.includes('NotFound')) return 404
  if (name.includes('TooLarge')) return 413
  if (name === 'UnsupportedFormat') return 415
  if (name === 'UnsafeContent') return 422
  if (
    has(name, [
      'Already',
      'InUse',
      'Conflict',
      'Exists',
      'Locked',
      'NotEditable',
      'PendingAssetUploads',
      'UploadNotReceived',
      'PurposeMismatch',
      'UnexpectedPart',
      'TransferMismatch',
    ])
  )
    return 409
  if (name === 'StorageUnavailable' || name === 'RegistryUnavailable') return 503
  return 400
}

/** URL layout of stored file downloads; links are always derived from a [[BlobKey]], never persisted. */
export const BlobPaths = {
  base: `/api/${API_VERSION}/blobs`,
  download: (key: BlobKey): string => `/api/${API_VERSION}/blobs/${key.split('/').map(segment).join('/')}`,
}
