import {
  ArtworkId,
  BlobKey,
  ByteSize,
  CategoryId,
  ComponentKey,
  DesignId,
  DesignSnapshotId,
  FileFormat,
  Instant,
  NonEmptyString,
  OrderId,
  type Result,
  Sha256Digest,
  Shopper,
  tagged,
  variant,
} from '@mpb/shared'
import { z } from 'zod'
import { DesignDocument, DesignProductKind } from './document.ts'
import { AssetId } from './ids.ts'

// ── Design projects (persistence & sync envelope) ───────────────────────────

const designStatus = tagged(
  /** Being edited. */
  variant('Draft'),
  /** Frozen: attached to a cart/order line as artwork. Further edits happen on a copy. */
  variant('Submitted', { artworkId: ArtworkId, submittedAt: Instant }),
  variant('Archived'),
)
export type DesignStatus = z.infer<typeof designStatus>
export const DesignStatus = Object.assign(designStatus, {
  Draft: { _tag: 'Draft' } as DesignStatus,
  Submitted: (artworkId: ArtworkId, submittedAt: Instant): DesignStatus => ({
    _tag: 'Submitted',
    artworkId,
    submittedAt,
  }),
  Archived: { _tag: 'Archived' } as DesignStatus,
})

/** Lightweight listing row ("My designs"). */
export const DesignSummary = z.object({
  id: DesignId,
  name: z.string(),
  productKind: DesignProductKind,
  categoryId: CategoryId.optional(),
  trimWidthMm: z.number(),
  trimHeightMm: z.number(),
  pageCount: z.int(),
  revision: z.int(),
  status: designStatus,
  createdAt: Instant,
  updatedAt: Instant,
})
export type DesignSummary = z.infer<typeof DesignSummary>

const designProject = z.object({
  id: DesignId,
  name: z.string(),
  owner: Shopper,
  document: DesignDocument,
  revision: z.int(),
  status: designStatus,
  createdAt: Instant,
  updatedAt: Instant,
})
export type DesignProject = z.infer<typeof designProject>
export const DesignProject = Object.assign(designProject, {
  isEditable: (p: DesignProject): boolean => p.status._tag === 'Draft',
  summary: (p: DesignProject): DesignSummary => ({
    id: p.id,
    name: p.name,
    productKind: p.document.product.kind,
    categoryId: p.document.product.categoryId,
    trimWidthMm: p.document.format.trimWidthMm,
    trimHeightMm: p.document.format.trimHeightMm,
    pageCount: p.document.pages.length,
    revision: p.revision,
    status: p.status,
    createdAt: p.createdAt,
    updatedAt: p.updatedAt,
  }),
})

// ── Photo assets ────────────────────────────────────────────────────────────

const areaOf = (key: BlobKey): string => key.split('/')[0]!.toLowerCase()

/** Private storage namespace of customer photo originals (`designs/assets/<sha256>`). Never served through the
 * unauthenticated `/api/v1/blobs/` endpoint.
 */
export const DesignAssetArea = {
  Folder: 'designs',
  contains: (key: BlobKey): boolean => areaOf(key) === 'designs',
  assetKey: (sha256: Sha256Digest): Result<BlobKey, string> => BlobKey.of(`designs/assets/${sha256}`),
}

/** One uploaded Design Studio photo original stored privately in `BlobStorage` under `designs/assets/<sha256>`. */
const designAssetRecord = z.object({
  id: AssetId,
  sha256: Sha256Digest,
  storageKey: BlobKey,
  fileName: NonEmptyString,
  format: FileFormat,
  pixelWidth: z.int(),
  pixelHeight: z.int(),
  size: ByteSize,
  createdAt: Instant,
})
export type DesignAssetRecord = z.infer<typeof designAssetRecord>
export const DesignAssetRecord = Object.assign(designAssetRecord, {
  /** Deterministic content-addressed id (the browser editor derives the same one). */
  idForSha256: (sha256: Sha256Digest): AssetId => AssetId.unsafe(`img-${sha256.slice(0, 24)}`),
})

/** Immutable frozen snapshot of a design captured at checkout for manufacturing PDF generation.
 *
 * Keeping snapshots separate from the editable [[DesignProject]] guarantees placed orders never drift if the customer
 * later edits or reuses the same design, and allows multiple cart lines to share one source design.
 */
export const DesignSnapshot = z.object({
  id: DesignSnapshotId,
  designId: DesignId,
  sourceRevision: z.int(),
  name: z.string(),
  document: DesignDocument,
  orderId: OrderId,
  lineIndex: z.int(),
  componentKey: ComponentKey,
  artworkId: ArtworkId,
  createdAt: Instant,
})
export type DesignSnapshot = z.infer<typeof DesignSnapshot>
