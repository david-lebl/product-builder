import {
  ArtworkId,
  BlobKey,
  ByteSize,
  ComponentKey,
  DesignId,
  DesignSnapshotId,
  Dimension2D,
  EmployeeId,
  FileFormat,
  Instant,
  list,
  NonEmptyString,
  NonNegativeMm,
  OrderId,
  Sha256Digest,
  Shopper,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'

/** A draft belongs to the shopper who uploaded it until checkout moves it to the order line it was ordered with. */
const artworkOwner = tagged(
  variant('Draft', { shopper: Shopper }),
  variant('OrderLineRef', { orderId: OrderId, lineIndex: z.int() }),
)
export type ArtworkOwner = z.infer<typeof artworkOwner>
export const ArtworkOwner = Object.assign(artworkOwner, {
  Draft: (shopper: Shopper): ArtworkOwner => ({ _tag: 'Draft', shopper }),
  OrderLineRef: (orderId: OrderId, lineIndex: number): ArtworkOwner => ({ _tag: 'OrderLineRef', orderId, lineIndex }),
  isDraft: (o: ArtworkOwner): boolean => o._tag === 'Draft',
})

export const ColorSpace = z.enum(['CMYK', 'RGB', 'Grayscale', 'SpotPantone', 'CMYKWithSpot'])
export type ColorSpace = z.infer<typeof ColorSpace>

/** One verified file in `BlobStorage`: the format detected from its content (never the client's claim), its exact size
 * and SHA-256. Never a URL — download links are derived from `key` at read time by the HTTP / UI layers.
 */
export const StoredFile = z.object({ key: BlobKey, format: FileFormat, size: ByteSize, sha256: Sha256Digest })
export type StoredFile = z.infer<typeof StoredFile>

/** The files of one revision: the print original and an optional separate (lightweight) preview image. */
const assetFileMetadata = z.object({
  fileName: NonEmptyString,
  original: StoredFile,
  preview: StoredFile.optional(),
})
export type AssetFileMetadata = z.infer<typeof assetFileMetadata>
export const AssetFileMetadata = Object.assign(assetFileMetadata, {
  /** What to show as a thumbnail: the dedicated preview, else the original itself. */
  previewOrOriginal: (f: AssetFileMetadata): StoredFile => f.preview ?? f.original,
  /** Every stored object of this revision. */
  storedFiles: (f: AssetFileMetadata): StoredFile[] => (f.preview ? [f.original, f.preview] : [f.original]),
})

export const ExtractedFileSpecs = z.object({
  resolutionDpi: z.int(),
  trimSize: Dimension2D,
  bleed: NonNegativeMm,
  colorSpace: ColorSpace,
  pageCount: z.int(),
  fontsEmbedded: z.boolean(),
  hasUnflattenedTransparency: z.boolean().default(false),
})
export type ExtractedFileSpecs = z.infer<typeof ExtractedFileSpecs>

/** Print-readiness contract owned by `artwork` (decoupled from `catalog` via ACL translation). */
const preflightRequirement = z.object({
  expectedTrimSize: Dimension2D,
  dimensionToleranceMm: NonNegativeMm.default(NonNegativeMm.unsafe(1)),
  requiredBleed: NonNegativeMm,
  minResolutionDpi: z.int().default(300),
  expectedPageCount: z.int().optional(),
  allowedColorSpaces: z.array(ColorSpace).default(['CMYK', 'Grayscale', 'CMYKWithSpot']),
  requireEmbeddedFonts: z.boolean().default(true),
})
export type PreflightRequirement = z.infer<typeof preflightRequirement>
export const PreflightRequirement = Object.assign(preflightRequirement, {
  /** A requirement with the standard tolerance (1 mm), 300 DPI, CMYK / greyscale and embedded fonts unless given. */
  make: (
    r: Pick<PreflightRequirement, 'expectedTrimSize' | 'requiredBleed'> & Partial<PreflightRequirement>,
  ): PreflightRequirement => ({
    dimensionToleranceMm: NonNegativeMm.unsafe(1),
    minResolutionDpi: 300,
    allowedColorSpaces: ['CMYK', 'Grayscale', 'CMYKWithSpot'],
    requireEmbeddedFonts: true,
    ...r,
  }),
})

export const PreflightCheckKind = z.enum([
  'Resolution',
  'Bleed',
  'TrimDimensions',
  'ColorSpace',
  'PageCount',
  'FontEmbedding',
  'Transparency',
])
export type PreflightCheckKind = z.infer<typeof PreflightCheckKind>

export const CheckOutcome = tagged(
  variant('Passed'),
  variant('Warning', { detail: z.string() }),
  variant('Failed', { detail: z.string() }),
)
export type CheckOutcome = z.infer<typeof CheckOutcome>

export const PreflightCheckResult = z.object({ kind: PreflightCheckKind, outcome: CheckOutcome })
export type PreflightCheckResult = z.infer<typeof PreflightCheckResult>

const preflightReport = z.object({ checks: list(PreflightCheckResult), evaluatedAt: Instant })
export type PreflightReport = z.infer<typeof preflightReport>
export const PreflightReport = Object.assign(preflightReport, {
  hasFailures: (r: PreflightReport): boolean => r.checks.some(c => c.outcome._tag === 'Failed'),
  /** Warnings only: `false` when something also failed. */
  hasWarnings: (r: PreflightReport): boolean =>
    !PreflightReport.hasFailures(r) && r.checks.some(c => c.outcome._tag === 'Warning'),
  isCleanPass: (r: PreflightReport): boolean => r.checks.every(c => c.outcome._tag === 'Passed'),
})

export const ArtworkStatus = tagged(
  variant('Uploaded'),
  variant('PreflightPassed'),
  variant('PreflightFailed'),
  variant('ChangesRequested', { notes: NonEmptyString }),
  variant('OperatorApproved', { approvedBy: EmployeeId, approvedAt: Instant }),
  variant('Rejected', { reason: NonEmptyString }),
)
export type ArtworkStatus = z.infer<typeof ArtworkStatus>

/** Where this artwork originated.
 *   - `CustomerUpload`: the customer uploaded their own print file.
 *   - `DesignStudio`: created in Design Studio; the artwork's file is only a low-res customer proof, while backoffice
 *     generates the manufacturing PDFs from the frozen `snapshotId`.
 */
export const ArtworkSource = tagged(
  variant('CustomerUpload'),
  variant('DesignStudio', { designId: DesignId, snapshotId: DesignSnapshotId.optional() }),
)
export type ArtworkSource = z.infer<typeof ArtworkSource>

export const ArtworkRevision = z.object({
  revisionNumber: z.int(),
  file: AssetFileMetadata,
  extractedSpecs: ExtractedFileSpecs,
  preflight: PreflightReport.optional(),
  uploadedAt: Instant,
})
export type ArtworkRevision = z.infer<typeof ArtworkRevision>

const artworkSubmissionView = z.object({
  id: ArtworkId,
  owner: ArtworkOwner,
  componentKey: ComponentKey,
  versionIndex: z.int(),
  status: ArtworkStatus,
  latestRevision: ArtworkRevision,
  revisionCount: z.int(),
  revisions: list(ArtworkRevision),
  createdAt: Instant.default(Instant.fromMillis(0)),
  source: ArtworkSource.default({ _tag: 'CustomerUpload' }),
})
export type ArtworkSubmissionView = z.infer<typeof artworkSubmissionView>
export const ArtworkSubmissionView = Object.assign(artworkSubmissionView, {
  allRevisions: (v: ArtworkSubmissionView): readonly ArtworkRevision[] =>
    v.revisions.length > 0 ? v.revisions : [v.latestRevision],
})
