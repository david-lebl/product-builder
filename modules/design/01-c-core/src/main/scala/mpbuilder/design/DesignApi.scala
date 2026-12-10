package mpbuilder.design

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Design projects (persistence & sync envelope) ───────────────────────────

enum DesignStatus derives CanEqual:
  /** Being edited. */
  case Draft

  /** Frozen: attached to a cart/order line as artwork. Further edits happen on a copy. */
  case Submitted(artworkId: ArtworkId, submittedAt: Instant)
  case Archived

final case class DesignProject(
    id: DesignId,
    name: String,
    owner: Shopper,
    document: DesignDocument,
    revision: Long,
    status: DesignStatus,
    createdAt: Instant,
    updatedAt: Instant
):
  def isEditable: Boolean    = status == DesignStatus.Draft
  def summary: DesignSummary =
    DesignSummary(
      id = id,
      name = name,
      productKind = document.product.kind,
      categoryId = document.product.categoryId,
      trimWidthMm = document.format.trimWidthMm,
      trimHeightMm = document.format.trimHeightMm,
      pageCount = document.pages.size,
      revision = revision,
      status = status,
      createdAt = createdAt,
      updatedAt = updatedAt
    )

/** Lightweight listing row ("My designs"). */
final case class DesignSummary(
    id: DesignId,
    name: String,
    productKind: DesignProductKind,
    categoryId: Option[CategoryId],
    trimWidthMm: Double,
    trimHeightMm: Double,
    pageCount: Int,
    revision: Long,
    status: DesignStatus,
    createdAt: Instant,
    updatedAt: Instant
)

/** One uploaded Design Studio photo original stored privately in [[BlobStorage]] under `designs/assets/<sha256>`. */
final case class DesignAssetRecord(
    id: AssetId,
    sha256: Sha256Digest,
    storageKey: BlobKey,
    fileName: NonEmptyString,
    format: FileFormat,
    pixelWidth: Int,
    pixelHeight: Int,
    size: ByteSize,
    createdAt: Instant
) derives CanEqual

object DesignAssetRecord:
  /** Deterministic content-addressed id matching the browser editor's `img-<sha256.take(24)>` convention. */
  def idForSha256(sha256: Sha256Digest): AssetId =
    AssetId.unsafe("img-" + sha256.value.take(24))

/** Immutable frozen snapshot of a design captured at checkout for manufacturing PDF generation.
  *
  * Keeping snapshots separate from the editable [[DesignProject]] guarantees placed orders never drift if the
  * customer later edits or reuses the same design, and allows multiple cart lines to share one source design.
  */
final case class DesignSnapshot(
    id: DesignSnapshotId,
    designId: DesignId,
    sourceRevision: Long,
    name: String,
    document: DesignDocument,
    orderId: OrderId,
    lineIndex: Int,
    componentKey: ComponentKey,
    artworkId: ArtworkId,
    createdAt: Instant
) derives CanEqual

// ── Commands ────────────────────────────────────────────────────────────────

final case class CreateDesignCmd(id: DesignId, owner: Shopper, name: String, document: DesignDocument)

/** Optimistic-concurrency save: succeeds only when `expectedRevision` equals the stored revision. */
final case class SaveDesignCmd(
    id: DesignId,
    requester: Shopper,
    expectedRevision: Long,
    name: String,
    document: DesignDocument
)

final case class RegisterDesignAssetCmd(
    owner: Shopper,
    fileName: NonEmptyString,
    storageKey: BlobKey,
    format: FileFormat,
    size: ByteSize,
    sha256: Sha256Digest,
    pixelWidth: Int,
    pixelHeight: Int
)

final case class CreateSnapshotCmd(
    snapshotId: DesignSnapshotId,
    designId: DesignId,
    requester: Shopper,
    orderId: OrderId,
    lineIndex: Int,
    componentKey: ComponentKey,
    artworkId: ArtworkId
)

final case class GenerateProductionPdfCmd(
    outputId: ProductionOutputId,
    snapshotId: DesignSnapshotId,
    profileId: ProductionProfileId,
    requestedBy: Option[EmployeeId] = None,
    includeWhiteUnderprint: Boolean = false
)

// ── Errors ──────────────────────────────────────────────────────────────────

enum DesignError(val message: String) derives CanEqual:
  case NotFound(id: DesignId)      extends DesignError(s"Design '${id.value}' not found")
  case AlreadyExists(id: DesignId) extends DesignError(s"Design '${id.value}' already exists")
  case AccessDenied(id: DesignId)  extends DesignError(s"Design '${id.value}' belongs to someone else")
  case RevisionConflict(id: DesignId, expected: Long, actual: Long)
      extends DesignError(s"Design '${id.value}' was changed elsewhere (expected revision $expected, found $actual)")
  case NotEditable(id: DesignId)
      extends DesignError(s"Design '${id.value}' was already submitted and can no longer be edited")
  case InvalidDocument(errors: List[String]) extends DesignError(s"Invalid design: ${errors.mkString("; ")}")
  case InvalidName(name: String)             extends DesignError("Design name must be 1–120 characters")
  case PendingAssetUploads(designId: DesignId, assetIds: List[AssetId])
      extends DesignError(
        s"Design '${designId.value}' still has ${assetIds.size} photo(s) not uploaded to the server"
      )
  case AssetNotFound(assetId: AssetId) extends DesignError(s"Design asset '${assetId.value}' not found")
  case SnapshotNotFound(snapshotId: DesignSnapshotId)
      extends DesignError(s"Design snapshot '${snapshotId.value}' not found")
  case ProfileNotFound(profileId: ProductionProfileId)
      extends DesignError(s"Production profile '${profileId.value}' not found")
  case OutputNotFound(outputId: ProductionOutputId)
      extends DesignError(s"Production output '${outputId.value}' not found")
  case OutputFileNotFound(outputId: ProductionOutputId, role: ProductionFileRole)
      extends DesignError(s"Production output '${outputId.value}' has no ${role.fileSlug} file")
  case StorageUnavailable(detail: String) extends DesignError(s"Design storage is unavailable: $detail")

// ── Domain events ───────────────────────────────────────────────────────────

final case class DesignSubmitted(designId: DesignId, artworkId: ArtworkId, revision: Long, occurredAt: Instant)
    extends DomainEvent

final case class DesignSnapshotCreated(
    snapshotId: DesignSnapshotId,
    designId: DesignId,
    orderId: OrderId,
    lineIndex: Int,
    componentKey: ComponentKey,
    artworkId: ArtworkId,
    occurredAt: Instant
) extends DomainEvent

final case class ProductionPdfGenerated(
    outputId: ProductionOutputId,
    orderId: OrderId,
    snapshotId: DesignSnapshotId,
    profileId: ProductionProfileId,
    occurredAt: Instant
) extends DomainEvent

// ── Inbound ports ───────────────────────────────────────────────────────────

trait DesignService:
  def create(cmd: CreateDesignCmd): DesignProject < (Async & Abort[DesignError])
  def save(cmd: SaveDesignCmd): DesignProject < (Async & Abort[DesignError])
  def get(id: DesignId, requester: Shopper): DesignProject < (Async & Abort[DesignError])
  def listByOwner(owner: Shopper): List[DesignSummary] < Async
  def rename(id: DesignId, requester: Shopper, name: String): DesignProject < (Async & Abort[DesignError])
  def duplicate(
      id: DesignId,
      newId: DesignId,
      requester: Shopper,
      name: String
  ): DesignProject < (Async & Abort[DesignError])
  def delete(id: DesignId, requester: Shopper): Unit < (Async & Abort[DesignError])

  /** Freezes the design as the artwork of a cart/order line. */
  def markSubmitted(
      id: DesignId,
      requester: Shopper,
      artworkId: ArtworkId
  ): DesignProject < (Async & Abort[DesignError])

  /** Moves every design and owned design asset from `from` (guest) to `to` (signed-in customer). Returns designs moved. */
  def transferDesigns(from: Shopper, to: Shopper): Int < Async

  /** Staff / production read access (no owner check). */
  def getForProduction(id: DesignId): DesignProject < (Async & Abort[DesignError.NotFound])

  // ── Content-addressed Design Studio photo assets ──────────────────────────

  /** Returns which of `sha256s` are already owned by `owner`, allowing instant deduplication without re-uploading. */
  def checkAssets(owner: Shopper, sha256s: List[Sha256Digest]): Map[Sha256Digest, DesignAssetRecord] < Async

  /** Records an uploaded photo asset (bytes already verified & moved to `designs/assets/<sha256>`) and links it to `owner`. */
  def registerAsset(cmd: RegisterDesignAssetCmd): DesignAssetRecord < (Async & Abort[DesignError])

  /** Looks up an asset owned by `requester` (for cross-device editor loading). */
  def getAsset(assetId: AssetId, requester: Shopper): DesignAssetRecord < (Async & Abort[DesignError])

  /** Opens an asset's binary stream for `requester` (owner-checked; never served via public `/api/v1/blobs/`). */
  def openAsset(assetId: AssetId, requester: Shopper): (DesignAssetRecord, BlobContent) < (Async & Abort[DesignError])

  // ── Immutable production snapshots (frozen at checkout) ───────────────────

  /** Freezes an immutable snapshot of `cmd.designId` for an order line. Rejects if any used photo is still `DeviceOnly`. */
  def createSnapshot(cmd: CreateSnapshotCmd): DesignSnapshot < (Async & Abort[DesignError])

  def getSnapshot(snapshotId: DesignSnapshotId): DesignSnapshot < (Async & Abort[DesignError])
  def listSnapshotsByOrder(orderId: OrderId): List[DesignSnapshot] < Async

/** Backoffice-only manufacturing PDF orchestration service.
  *
  * Never exposed on the customer-facing `StorefrontFacade`: customers only ever receive low-res preview proofs,
  * while backoffice staff can inspect snapshots, switch target RIP profiles, generate outputs, and download PDFs.
  */
trait DesignProductionService:
  def listProfiles: List[ProductionProfile]
  def recommendProfile(snapshotId: DesignSnapshotId): ProductionProfile < (Async & Abort[DesignError])

  /** Enqueues a manufacturing PDF generation job (`Queued`) without blocking on rendering.
    * Picked up asynchronously by [[mpbuilder.design.core.ProductionPdfDispatcher]].
    */
  def enqueue(cmd: GenerateProductionPdfCmd): ProductionOutput < (Async & Abort[DesignError])

  /** Generates a manufacturing PDF synchronously (used for on-demand Backoffice RIP generation). */
  def generate(cmd: GenerateProductionPdfCmd): ProductionOutput < (Async & Abort[DesignError])

  /** Claims up to `limit` `Queued` jobs and renders them (transitioning each to `Ready` or `Failed`). */
  def processQueued(limit: Int = 8): ProductionDispatchReport < Async

  /** Resets `Generating` jobs started before `olderThan` back to `Queued` (crash recovery on restart). */
  def recoverStaleGenerating(olderThan: Instant): Int < Async

  def listByOrder(orderId: OrderId): List[ProductionOutput] < Async
  def getOutput(outputId: ProductionOutputId): ProductionOutput < (Async & Abort[DesignError])
  def openFile(
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): (ProductionFile, BlobContent) < (Async & Abort[DesignError])

/** The design services built over one adapter family (in-memory or PostgreSQL). */
final case class DesignServices(designs: DesignService, production: DesignProductionService)
