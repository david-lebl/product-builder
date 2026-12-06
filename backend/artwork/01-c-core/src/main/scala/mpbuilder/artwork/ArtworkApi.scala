package mpbuilder.artwork

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

// ── Public Models, Commands, Errors & Events ─────────────────────────────────

/** A draft belongs to the shopper who uploaded it until checkout moves it to the order line it was ordered with. */
enum ArtworkOwner derives CanEqual:
  case Draft(shopper: Shopper)
  case OrderLineRef(orderId: OrderId, lineIndex: Int)

  def isDraft: Boolean = this match
    case Draft(_)           => true
    case OrderLineRef(_, _) => false

enum ColorSpace:
  case CMYK, RGB, Grayscale, SpotPantone, CMYKWithSpot

final case class AssetFileMetadata(
    fileName: NonEmptyString,
    mimeType: NonEmptyString,
    sizeBytes: Long,
    storageKey: NonEmptyString,
    checksumSha256: Option[NonEmptyString] = None,
    downloadUrl: Option[NonEmptyString] = None,
    previewUrl: Option[NonEmptyString] = None,
):
  /** Shareable/copyable URL representing future cloud blob / S3 presigned link or active in-memory URL. */
  def shareableUrl: String =
    downloadUrl
      .map(_.value)
      .filter(u =>
        u.startsWith("http://") || u.startsWith("https://") || u.startsWith("blob:") || (u.startsWith("/") && !u.startsWith("//"))
      )
      .getOrElse(s"https://assets.printcraft.demo/${storageKey.value}")

final case class ExtractedFileSpecs(
    resolutionDpi: Int,
    trimSize: Dimension2D,
    bleed: NonNegativeMm,
    colorSpace: ColorSpace,
    pageCount: Int,
    fontsEmbedded: Boolean,
    hasUnflattenedTransparency: Boolean = false,
)

/** Print-readiness contract owned by `artwork` (decoupled from `catalog` via ACL translation). */
final case class PreflightRequirement(
    expectedTrimSize: Dimension2D,
    dimensionToleranceMm: NonNegativeMm = NonNegativeMm.unsafe(1),
    requiredBleed: NonNegativeMm,
    minResolutionDpi: Int = 300,
    expectedPageCount: Option[Int] = None,
    allowedColorSpaces: Set[ColorSpace] = Set(ColorSpace.CMYK, ColorSpace.Grayscale, ColorSpace.CMYKWithSpot),
    requireEmbeddedFonts: Boolean = true,
)

enum PreflightCheckKind:
  case Resolution, Bleed, TrimDimensions, ColorSpace, PageCount, FontEmbedding, Transparency

enum CheckOutcome:
  case Passed
  case Warning(detail: String)
  case Failed(detail: String)

final case class PreflightCheckResult(
    kind: PreflightCheckKind,
    outcome: CheckOutcome,
)

final case class PreflightReport(
    checks: List[PreflightCheckResult],
    evaluatedAt: Instant,
):
  def hasFailures: Boolean = checks.exists(_.outcome.isInstanceOf[CheckOutcome.Failed])
  def hasWarnings: Boolean = !hasFailures && checks.exists(_.outcome.isInstanceOf[CheckOutcome.Warning])
  def isCleanPass: Boolean = checks.forall(_.outcome == CheckOutcome.Passed)

enum ArtworkStatus:
  case Uploaded
  case PreflightPassed
  case PreflightFailed
  case ChangesRequested(notes: NonEmptyString)
  case OperatorApproved(approvedBy: EmployeeId, approvedAt: Instant)
  case Rejected(reason: NonEmptyString)

final case class ArtworkRevision(
    revisionNumber: Int,
    file: AssetFileMetadata,
    extractedSpecs: ExtractedFileSpecs,
    preflight: Option[PreflightReport],
    uploadedAt: Instant,
)

final case class ArtworkSubmissionView(
    id: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    versionIndex: Int,
    status: ArtworkStatus,
    latestRevision: ArtworkRevision,
    revisionCount: Int,
    revisions: List[ArtworkRevision] = Nil,
    createdAt: Instant = Instant.EPOCH,
):
  def allRevisions: List[ArtworkRevision] =
    if revisions.nonEmpty then revisions else List(latestRevision)

/** Who uploads a file; picks the file size limit and revision cap from the [[ArtworkStoragePolicy]]. */
enum Uploader derives CanEqual:
  /** Guests and individual customers. */
  case Standard
  /** Active business / agency customers. */
  case B2b
  /** Prepress staff: the largest file limit, no revision cap. */
  case Staff

/** A file as the client sends it. Bytes travel inline as a `data:` URL: they are stored in [[BlobStorage]] and their
  * format is detected from the content. A browser-local `blob:` URL is kept as is; any other URL is refused. The
  * declared type and size only count when no bytes were sent (metadata-only demo uploads).
  */
final case class FileUpload(
    fileName: NonEmptyString,
    declaredMimeType: NonEmptyString,
    declaredSizeBytes: Long,
    downloadUrl: Option[NonEmptyString] = None,
    previewUrl: Option[NonEmptyString] = None,
)

final case class UploadArtworkCmd(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    file: FileUpload,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement],
    uploader: Uploader,
    versionIndex: Int = 1,
)

final case class UploadRevisionCmd(
    artworkId: ArtworkId,
    file: FileUpload,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement],
    uploader: Uploader,
)

enum ArtworkError(val message: String):
  case NotFound(id: ArtworkId)
      extends ArtworkError(s"Artwork '${id.value}' not found")
  case InvalidFileSize(sizeBytes: Long)
      extends ArtworkError(s"Artwork file size must be positive, got $sizeBytes bytes")
  case InvalidVersionIndex(versionIndex: Int)
      extends ArtworkError(s"Artwork version index must be >= 1, got $versionIndex")
  case CannotApproveFailedPreflight(id: ArtworkId)
      extends ArtworkError(s"Artwork '${id.value}' has failed preflight checks and cannot be approved without override")
  case AlreadyFinalized(id: ArtworkId, status: ArtworkStatus)
      extends ArtworkError(s"Artwork '${id.value}' is already finalized in status $status")
  case CannotDeleteNonDraft(id: ArtworkId, owner: ArtworkOwner)
      extends ArtworkError(s"Artwork '${id.value}' belongs to $owner and cannot be deleted as a draft")
  case TooManyRevisions(id: ArtworkId, max: Int)
      extends ArtworkError(s"Artwork '${id.value}' already has the maximum of $max revisions")
  case NotADraft(id: ArtworkId, owner: ArtworkOwner)
      extends ArtworkError(s"Artwork '${id.value}' is no longer a draft (owner: $owner)")
  /** The uploaded bytes break the storage policy (format, size, unsafe content, external link). */
  case FileRejected(error: BlobError)
      extends ArtworkError(error.message)

// ── Storage Policy (configuration) ──────────────────────────────────────────

/** Per-customer-class limits. */
final case class ArtworkTierLimits(
    /** Max size of one original print file. */
    maxFileBytes: Long,
    /** Max revisions one artwork submission may accumulate (customer uploads only; staff are not capped). */
    maxRevisionsPerArtwork: Int,
)

/** Artwork storage rules. The values in use are [[ArtworkStoragePolicy.default]]: plain Scala, so changing a limit
  * means editing it there and redeploying (one source for the API server and the static demo).
  *
  * Formats are content-sniffed ([[FileFormat.sniff]]), so a format listed here is accepted only when the bytes
  * really are that format. Archives are not a [[FileFormat]] at all and therefore can never be enabled.
  */
final case class ArtworkStoragePolicy(
    allowedFormats: List[FileFormat],
    previewFormats: List[FileFormat],
    maxPreviewBytes: Long,
    /** Individuals and anonymous visitors. */
    standard: ArtworkTierLimits,
    /** Active Business / Agency customers. */
    b2b: ArtworkTierLimits,
):
  /** Largest original anyone may upload (the staff limit; sizes the blob adapters and the HTTP body limit). */
  def maxFileBytes: Long = standard.maxFileBytes.max(b2b.maxFileBytes)

  def maxFileBytes(uploader: Uploader): Long = uploader match
    case Uploader.Standard => standard.maxFileBytes
    case Uploader.B2b      => b2b.maxFileBytes
    case Uploader.Staff    => maxFileBytes

  /** Max revisions an artwork may hold after an upload by `uploader`; `None` = not capped. */
  def revisionCap(uploader: Uploader): Option[Int] = uploader match
    case Uploader.Standard => Some(standard.maxRevisionsPerArtwork)
    case Uploader.B2b      => Some(b2b.maxRevisionsPerArtwork)
    case Uploader.Staff    => None

  def ingestRules(uploader: Uploader): IngestRules =
    IngestRules(
      original = UploadRules(allowedFormats.toSet, maxFileBytes(uploader)),
      preview = UploadRules(previewFormats.toSet, maxPreviewBytes),
    )

  /** Largest JSON upload request this policy can produce (base64 inflates by 4/3; +1 MiB for the envelope). */
  def maxUploadRequestBytes: Long = (maxFileBytes + maxPreviewBytes) / 3 * 4 + ArtworkStoragePolicy.MiB

object ArtworkStoragePolicy:
  val MiB: Long = 1024L * 1024L

  val default: ArtworkStoragePolicy = ArtworkStoragePolicy(
    allowedFormats = List(FileFormat.Pdf, FileFormat.Tiff, FileFormat.Png, FileFormat.Jpeg, FileFormat.Svg),
    previewFormats = List(FileFormat.Png, FileFormat.Jpeg, FileFormat.Webp, FileFormat.Svg),
    maxPreviewBytes = 2L * MiB,
    standard = ArtworkTierLimits(maxFileBytes = 50L * MiB, maxRevisionsPerArtwork = 10),
    b2b = ArtworkTierLimits(maxFileBytes = 100L * MiB, maxRevisionsPerArtwork = 25),
  )

// ── Domain Events ────────────────────────────────────────────────────────────

final case class ArtworkUploaded(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    revisionNumber: Int,
    occurredAt: Instant,
) extends DomainEvent

final case class ArtworkApproved(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    approvedBy: EmployeeId,
    occurredAt: Instant,
) extends DomainEvent

/** Staff asked the customer for a new revision of the file. */
final case class ArtworkChangesRequested(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    notes: NonEmptyString,
    occurredAt: Instant,
) extends DomainEvent

/** Staff refused the file outright (it cannot be fixed by a small revision). */
final case class ArtworkRejected(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    rejectedBy: EmployeeId,
    reason: NonEmptyString,
    occurredAt: Instant,
) extends DomainEvent

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

trait ArtworkService:
  /** Stores the file (checked against the uploader's limits) and records the submission. A refused upload leaves no
    * stored files behind.
    */
  def upload(cmd: UploadArtworkCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  /** Like [[upload]] for a new revision; a revision over the uploader's cap is refused before anything is stored. */
  def uploadRevision(cmd: UploadRevisionCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def runPreflight(artworkId: ArtworkId, requirement: PreflightRequirement): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def approve(artworkId: ArtworkId, operatorId: EmployeeId, overrideWarningsOrFailures: Boolean = false): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def requestChanges(artworkId: ArtworkId, notes: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def reject(artworkId: ArtworkId, operatorId: EmployeeId, reason: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  /** Claims a draft for a new owner (checkout). Fails with `NotADraft` when the artwork is no longer a draft. */
  def reassignOwner(artworkId: ArtworkId, newOwner: ArtworkOwner): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  /** Copies a draft's latest revision (stored files included) into a new draft `newId` of the same owner and
    * component, keeping its preflight result. Fails with `NotADraft` once the source belongs to an order.
    */
  def copyDraft(sourceId: ArtworkId, newId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  /** Deletes a draft together with its stored files. */
  def deleteDraft(artworkId: ArtworkId): Unit < (Async & Abort[ArtworkError])
  /** Moves every draft of `from` to `to` (a guest signing in). Returns how many drafts moved. */
  def transferDrafts(from: Shopper, to: Shopper): Int < Async
  def getById(artworkId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError.NotFound])
  def listByOwner(owner: ArtworkOwner): List[ArtworkSubmissionView] < Async
