import { ByteSize, type ContentRules, Durations, type FileFormat } from '@mpb/shared'
import type { Uploader, UploadPurpose } from './uploads.ts'

/** Per-customer-class limits. */
export type ArtworkTierLimits = {
  /** Max size of one original print file. */
  maxFileBytes: ByteSize
  /** Max revisions one artwork submission may accumulate (customer uploads only; staff are not capped). */
  maxRevisionsPerArtwork: number
}

/** Artwork storage rules. The values in use are [[ArtworkStoragePolicy.default]]: changing a limit means editing it
 * there and redeploying (one source for the API server and the static demo).
 *
 * Formats are content-sniffed, so a format listed here is accepted only when the bytes really are that format.
 * Archives are not a `FileFormat` at all and therefore can never be enabled.
 */
export type ArtworkStoragePolicy = {
  allowedFormats: readonly FileFormat[]
  previewFormats: readonly FileFormat[]
  maxPreviewBytes: ByteSize
  /** SVG is checked as a whole document, so it is buffered while verified — up to this size. */
  maxSvgBytes: ByteSize
  /** Milliseconds a staged upload may wait for its bytes and its claim before it is purged. */
  uploadTtl: number
  /** How many open (unexpired) staged uploads one owner may have at a time. */
  maxOpenUploads: number
  /** Size of the parts uploads are sent through the API in; bounds every HTTP request body. At least
   * `FileFormat.SniffBytes`, so that the first part alone reveals the file's format.
   */
  uploadPartSize: ByteSize
  /** Individuals and anonymous visitors. */
  standard: ArtworkTierLimits
  /** Active Business / Agency customers. */
  b2b: ArtworkTierLimits
}

const defaultPolicy: ArtworkStoragePolicy = {
  allowedFormats: ['pdf', 'tiff', 'png', 'jpeg', 'svg'],
  previewFormats: ['png', 'jpeg', 'webp', 'svg'],
  maxPreviewBytes: ByteSize.mib(2),
  maxSvgBytes: ByteSize.mib(5),
  uploadTtl: Durations.hours(24),
  maxOpenUploads: 20,
  uploadPartSize: ByteSize.mib(8),
  standard: { maxFileBytes: ByteSize.mib(50), maxRevisionsPerArtwork: 10 },
  b2b: { maxFileBytes: ByteSize.mib(100), maxRevisionsPerArtwork: 25 },
}

export const ArtworkStoragePolicy = {
  default: defaultPolicy,
  /** Largest file `uploader` may upload for `purpose` (staff get the largest original limit). */
  maxFileBytes: (p: ArtworkStoragePolicy, purpose: UploadPurpose, uploader: Uploader): ByteSize => {
    if (purpose === 'Preview') return p.maxPreviewBytes
    if (uploader === 'Standard') return p.standard.maxFileBytes
    if (uploader === 'B2b') return p.b2b.maxFileBytes
    return ByteSize.max(p.standard.maxFileBytes, p.b2b.maxFileBytes)
  },
  /** Max revisions an artwork may hold after an upload by `uploader`; `undefined` = not capped. */
  revisionCap: (p: ArtworkStoragePolicy, uploader: Uploader): number | undefined => {
    if (uploader === 'Staff') return undefined
    return (uploader === 'B2b' ? p.b2b : p.standard).maxRevisionsPerArtwork
  },
  /** What the bytes of an upload announced as `declared` bytes for `purpose` must satisfy (the size limit itself was
   * enforced when the upload began).
   */
  contentRules: (p: ArtworkStoragePolicy, purpose: UploadPurpose, declared: ByteSize): ContentRules => ({
    allowedFormats: purpose === 'Original' ? p.allowedFormats : p.previewFormats,
    maxSize: declared,
    declaredSize: declared,
    maxSvgSize: p.maxSvgBytes,
  }),
}
