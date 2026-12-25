import type {
  ArtworkId,
  AsyncResult,
  BlobContent,
  BlobKey,
  ByteSize,
  Case,
  ComponentKey,
  DesignId,
  DesignSnapshotId,
  EmployeeId,
  FileFormat,
  Instant,
  NonEmptyString,
  OrderId,
  Sha256Digest,
  Shopper,
} from '@mpb/shared'
import type { DesignError } from './design-error.ts'
import type { DesignDocument } from './document.ts'
import type { AssetId, ProductionOutputId, ProductionProfileId } from './ids.ts'
import type {
  ProductionDispatchReport,
  ProductionFile,
  ProductionFileRole,
  ProductionOutput,
  ProductionProfile,
} from './production.ts'
import type { DesignAssetRecord, DesignProject, DesignSnapshot, DesignSummary } from './project.ts'

// ── Commands ────────────────────────────────────────────────────────────────

export type CreateDesignCmd = { id: DesignId; owner: Shopper; name: string; document: DesignDocument }

/** Optimistic-concurrency save: succeeds only when `expectedRevision` equals the stored revision. */
export type SaveDesignCmd = {
  id: DesignId
  requester: Shopper
  expectedRevision: number
  name: string
  document: DesignDocument
}

export type RegisterDesignAssetCmd = {
  owner: Shopper
  fileName: NonEmptyString
  storageKey: BlobKey
  format: FileFormat
  size: ByteSize
  sha256: Sha256Digest
  pixelWidth: number
  pixelHeight: number
}

export type CreateSnapshotCmd = {
  snapshotId: DesignSnapshotId
  designId: DesignId
  requester: Shopper
  orderId: OrderId
  lineIndex: number
  componentKey: ComponentKey
  artworkId: ArtworkId
}

export type GenerateProductionPdfCmd = {
  outputId: ProductionOutputId
  snapshotId: DesignSnapshotId
  profileId: ProductionProfileId
  requestedBy?: EmployeeId | undefined
  includeWhiteUnderprint?: boolean
}

// ── Domain events ───────────────────────────────────────────────────────────

export type DesignSubmitted = {
  _tag: 'DesignSubmitted'
  designId: DesignId
  artworkId: ArtworkId
  revision: number
  occurredAt: Instant
}

export type DesignSnapshotCreated = {
  _tag: 'DesignSnapshotCreated'
  snapshotId: DesignSnapshotId
  designId: DesignId
  orderId: OrderId
  lineIndex: number
  componentKey: ComponentKey
  artworkId: ArtworkId
  occurredAt: Instant
}

export type ProductionPdfGenerated = {
  _tag: 'ProductionPdfGenerated'
  outputId: ProductionOutputId
  orderId: OrderId
  snapshotId: DesignSnapshotId
  profileId: ProductionProfileId
  occurredAt: Instant
}

export type DesignEvent = DesignSubmitted | DesignSnapshotCreated | ProductionPdfGenerated

// ── Inbound ports ───────────────────────────────────────────────────────────

export type DesignService = {
  create(cmd: CreateDesignCmd): AsyncResult<DesignProject, DesignError>
  save(cmd: SaveDesignCmd): AsyncResult<DesignProject, DesignError>
  get(id: DesignId, requester: Shopper): AsyncResult<DesignProject, DesignError>
  /** Most recently changed first, without archived designs. */
  listByOwner(owner: Shopper): Promise<DesignSummary[]>
  rename(id: DesignId, requester: Shopper, name: string): AsyncResult<DesignProject, DesignError>
  duplicate(id: DesignId, newId: DesignId, requester: Shopper, name: string): AsyncResult<DesignProject, DesignError>
  delete(id: DesignId, requester: Shopper): AsyncResult<void, DesignError>
  /** Freezes the design as the artwork of a cart/order line. */
  markSubmitted(id: DesignId, requester: Shopper, artworkId: ArtworkId): AsyncResult<DesignProject, DesignError>
  /** Moves every design and owned asset from `from` (guest) to `to` (signed-in customer). Returns designs moved. */
  transferDesigns(from: Shopper, to: Shopper): Promise<number>
  /** Staff / production read access (no owner check). */
  getForProduction(id: DesignId): AsyncResult<DesignProject, Case<DesignError, 'NotFound'>>

  // ── Content-addressed photo assets ──
  /** Which of `sha256s` `owner` already has, so the browser can skip uploading them again. */
  checkAssets(owner: Shopper, sha256s: readonly Sha256Digest[]): Promise<Record<Sha256Digest, DesignAssetRecord>>
  /** Records an uploaded photo (bytes already verified & moved to `designs/assets/<sha256>`) and links it to `owner`. */
  registerAsset(cmd: RegisterDesignAssetCmd): AsyncResult<DesignAssetRecord, DesignError>
  /** Looks up an asset owned by `requester` (for cross-device editor loading). */
  getAsset(assetId: AssetId, requester: Shopper): AsyncResult<DesignAssetRecord, DesignError>
  /** Opens an asset's bytes for `requester` (owner-checked; never served via public `/api/v1/blobs/`). */
  openAsset(assetId: AssetId, requester: Shopper): AsyncResult<[DesignAssetRecord, BlobContent], DesignError>

  // ── Immutable production snapshots (frozen at checkout) ──
  /** Freezes `cmd.designId` for an order line. Rejects if any used photo is still `DeviceOnly`. */
  createSnapshot(cmd: CreateSnapshotCmd): AsyncResult<DesignSnapshot, DesignError>
  getSnapshot(snapshotId: DesignSnapshotId): AsyncResult<DesignSnapshot, DesignError>
  listSnapshotsByOrder(orderId: OrderId): Promise<DesignSnapshot[]>
}

/** Backoffice-only manufacturing PDF orchestration. Never exposed on the customer-facing facade: customers only ever
 * receive low-res preview proofs, while staff can inspect snapshots, switch RIP profiles, generate and download PDFs.
 */
export type DesignProductionService = {
  listProfiles(): ProductionProfile[]
  recommendProfile(snapshotId: DesignSnapshotId): AsyncResult<ProductionProfile, DesignError>
  /** Enqueues a generation job (`Queued`) without rendering; picked up by `ProductionPdfDispatcher`. */
  enqueue(cmd: GenerateProductionPdfCmd): AsyncResult<ProductionOutput, DesignError>
  /** Generates right away (on-demand backoffice RIP generation). A renderer failure is a `Failed` output. */
  generate(cmd: GenerateProductionPdfCmd): AsyncResult<ProductionOutput, DesignError>
  /** Claims up to `limit` (default 8) `Queued` jobs and renders them (each becomes `Ready` or `Failed`). */
  processQueued(limit?: number): Promise<ProductionDispatchReport>
  /** Resets `Generating` jobs started before `olderThan` to `Queued` (crash recovery on restart). */
  recoverStaleGenerating(olderThan: Instant): Promise<number>
  /** Newest first. */
  listByOrder(orderId: OrderId): Promise<ProductionOutput[]>
  getOutput(outputId: ProductionOutputId): AsyncResult<ProductionOutput, DesignError>
  openFile(
    outputId: ProductionOutputId,
    role: ProductionFileRole,
  ): AsyncResult<[ProductionFile, BlobContent], DesignError>
}

/** The design services built over one adapter family (in-memory or PostgreSQL). */
export type DesignServices = { designs: DesignService; production: DesignProductionService }
