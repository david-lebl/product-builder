import type { BlobKey } from '@mpb/shared'

/** Download links for stored blobs. Synchronous, so views can ask while rendering; `undefined` = this host cannot link
 * the object (then the UI shows a generated placeholder and hides download actions).
 *
 * Implementations: the static demo's browser blob store (`blob:` object URLs, `@mpb/ui-shared`); the HTTP client
 * (`apiBase + BlobPaths.download(key)`, `@mpb/ui-http-client`).
 */
export type BlobLinks = { url(key: BlobKey): string | undefined }
