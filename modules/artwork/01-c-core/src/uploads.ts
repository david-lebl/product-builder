import {
  type ArtworkId,
  type BlobKey,
  type Brand,
  ByteSize,
  type ComponentKey,
  EmployeeId,
  err,
  Instant,
  intType,
  NonEmptyString,
  ok,
  PresignedRequest,
  type Result,
  Shopper,
  stringType,
  tagged,
  VerifiedContent,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import type { ArtworkOwner, ArtworkSource, ExtractedFileSpecs, PreflightRequirement } from './artwork.ts'

/** Who uploads a file; picks the size limit and revision cap from the [[ArtworkStoragePolicy]]: guests and individual
 * customers, active business / agency customers, or prepress staff (largest limit, no revision cap).
 */
export type Uploader = 'Standard' | 'B2b' | 'Staff'

/** Opaque handle of one staged upload: `upl_` + 32 lowercase hex digits, so it cannot be guessed from another one.
 * (Defence in depth only: every use is also checked against the [[UploadOwner]].)
 */
export type UploadId = Brand<string, 'UploadId'>
const uploadId = stringType<UploadId>(raw =>
  /^upl_[0-9a-f]{32}$/.test(raw) ? ok(raw) : err(`Invalid upload id: '${raw}'`),
)
export const UploadId = Object.assign(uploadId, {
  /** A fresh unguessable id: 122 cryptographically random bits. */
  random: (): UploadId => uploadId.unsafe(`upl_${crypto.randomUUID().replaceAll('-', '')}`),
})

/** Who may send the bytes of a staged upload and later claim it for an artwork. */
const uploadOwner = tagged(variant('Shopper', { shopper: Shopper }), variant('Staff', { employee: EmployeeId }))
export type UploadOwner = z.infer<typeof uploadOwner>
export const UploadOwner = Object.assign(uploadOwner, {
  Shopper: (shopper: Shopper): UploadOwner => ({ _tag: 'Shopper', shopper }),
  Staff: (employee: EmployeeId): UploadOwner => ({ _tag: 'Staff', employee }),
})

/** What a staged upload will become; picks the allowed formats and size limit from the [[ArtworkStoragePolicy]]:
 * the print file itself, a lightweight image shown instead of it in lists, or a high-resolution customer photo from
 * Design Studio (claimed into `designs/assets/<sha256>`).
 */
export const UploadPurpose = z.enum(['Original', 'Preview', 'DesignAsset'])
export type UploadPurpose = z.infer<typeof UploadPurpose>

/** Announces an upload: what it is, who sends it and exactly how many bytes will follow. */
export type BeginUploadCmd = {
  owner: UploadOwner
  purpose: UploadPurpose
  fileName: NonEmptyString
  size: ByteSize
  uploader: Uploader
}

/** Zero-based number of one part of a staged upload sent through the API. */
export type PartNumber = Brand<number, 'PartNumber'>
const partNumber = intType<PartNumber>(raw => (raw >= 0 ? ok(raw) : err(`Invalid part number: ${raw}`)))
export const PartNumber = Object.assign(partNumber, {
  First: partNumber.unsafe(0),
  /** A part number in its decimal form (a URL path segment). */
  fromString: (raw: string): Result<PartNumber, string> =>
    /^\d+$/.test(raw) && Number(raw) <= 0x7fffffff ? partNumber.of(Number(raw)) : err(`Invalid part number: '${raw}'`),
  /** Parts `0 until count`. */
  below: (count: number): PartNumber[] => Array.from({ length: count }, (_, n) => partNumber.unsafe(n)),
  next: (p: PartNumber): PartNumber => partNumber.unsafe(p + 1),
})

/** How the `total` bytes of an upload are split into consecutive parts `0 until count`: every part holds exactly
 * `partSize` bytes except the last, which holds the (non-empty) rest. Shared by the server, which checks every part
 * against it, and the clients, which slice the file with it.
 */
export type UploadParts = { total: ByteSize; partSize: ByteSize }
const step = (p: UploadParts): number => Math.max(p.partSize, 1)
export const UploadParts = {
  make: (total: ByteSize, partSize: ByteSize): UploadParts => ({ total, partSize }),
  count: (p: UploadParts): number => Math.ceil(p.total / step(p)),
  all: (p: UploadParts): PartNumber[] => PartNumber.below(UploadParts.count(p)),
  isLast: (p: UploadParts, part: PartNumber): boolean => part === UploadParts.count(p) - 1,
  /** Byte offset of `part` in the whole file. */
  offsetOf: (p: UploadParts, part: PartNumber): number => part * step(p),
  /** Exact size of `part`; `undefined` when the upload has no such part. */
  sizeOf: (p: UploadParts, part: PartNumber): ByteSize | undefined =>
    part < UploadParts.count(p) ? ByteSize.bytes(Math.min(p.total - part * step(p), step(p))) : undefined,
}

/** Where the client sends the bytes of a staged upload. */
export const UploadTarget = tagged(
  /** Through the API itself, as the consecutive [[UploadParts]] of `partSize` bytes. Parts bound every request body,
   * whatever the file size.
   */
  variant('ThroughApi', { partSize: ByteSize }),
  /** Straight to the blob store with a pre-authorised request; verified when the upload is claimed. */
  variant('Direct', { request: PresignedRequest }),
)
export type UploadTarget = z.infer<typeof UploadTarget>

/** Permission to send exactly `size` bytes for upload `id` until `expiresAt`. */
export const UploadTicket = z.object({ id: UploadId, target: UploadTarget, size: ByteSize, expiresAt: Instant })
export type UploadTicket = z.infer<typeof UploadTicket>

/** Bytes that arrived through the API and passed verification. */
export const ReceivedUpload = z.object({ id: UploadId, fileName: NonEmptyString, content: VerifiedContent })
export type ReceivedUpload = z.infer<typeof ReceivedUpload>

/** What receiving one part achieved: the part was stored and `next` is the one to send next, or that was the last part
 * and the whole file was assembled and verified.
 */
export type UploadProgress =
  { _tag: 'PartStored'; id: UploadId; next: PartNumber } | { _tag: 'Complete'; upload: ReceivedUpload }

/** Blob-key layout of staged uploads. Everything under it is unverified client bytes, so it is never served. */
export const StagingArea = {
  Folder: 'staging',
  /** Whether `key` holds staged bytes, i.e. its first segment is the staging folder — ignoring case, since a
   * case-insensitive filesystem store resolves `Staging/…` to the same folder.
   */
  contains: (key: BlobKey): boolean => key.split('/')[0]!.toLowerCase() === StagingArea.Folder,
}

/** The staged uploads an artwork submission or revision claims. Names, formats and sizes come from the uploads and
 * their verified bytes, never from the client.
 */
const fileUpload = z.object({ original: UploadId, preview: UploadId.optional() })
export type FileUpload = z.infer<typeof fileUpload>
export const FileUpload = Object.assign(fileUpload, {
  uploadIds: (f: FileUpload): UploadId[] => (f.preview ? [f.original, f.preview] : [f.original]),
})

export type UploadArtworkCmd = {
  artworkId: ArtworkId
  owner: ArtworkOwner
  componentKey: ComponentKey
  file: FileUpload
  extractedSpecs: ExtractedFileSpecs
  requirement?: PreflightRequirement | undefined
  uploader: Uploader
  /** Who claims the staged uploads; must be their owner. */
  uploadedBy: UploadOwner
  /** Default 1. */
  versionIndex?: number | undefined
  /** Default `CustomerUpload`. */
  source?: ArtworkSource | undefined
}

export type UploadRevisionCmd = {
  artworkId: ArtworkId
  file: FileUpload
  extractedSpecs: ExtractedFileSpecs
  requirement?: PreflightRequirement | undefined
  uploader: Uploader
  /** Who claims the staged uploads; must be their owner. */
  uploadedBy: UploadOwner
}
