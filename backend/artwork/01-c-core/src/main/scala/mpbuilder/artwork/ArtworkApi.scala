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
    downloadUrl.map(_.value).filter(u => u.startsWith("http://") || u.startsWith("https://") || u.startsWith("blob:"))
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

final case class UploadArtworkCmd(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    versionIndex: Int = 1,
    file: AssetFileMetadata,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement] = None,
)

final case class UploadRevisionCmd(
    artworkId: ArtworkId,
    file: AssetFileMetadata,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement] = None,
    /** Upper bound of revisions the submission may hold after this upload (`None` = unlimited, e.g. staff). */
    maxRevisions: Option[Int] = None,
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

// ── Storage Policy (configuration) ──────────────────────────────────────────

/** Per-customer-class limits. */
final case class ArtworkTierLimits(
    /** Max size of one original print file. */
    maxFileBytes: Long,
    /** Max revisions one artwork submission may accumulate (customer uploads only). */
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
  def limitsFor(isB2b: Boolean): ArtworkTierLimits = if isB2b then b2b else standard

  /** Largest original any caller may upload (staff uploads use it too). */
  def maxFileBytes: Long = standard.maxFileBytes.max(b2b.maxFileBytes)

  def ingestRules(limits: ArtworkTierLimits): IngestRules =
    IngestRules(
      original = UploadRules(allowedFormats.toSet, limits.maxFileBytes),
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

final case class ArtworkChangesRequested(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    notes: NonEmptyString,
    occurredAt: Instant,
) extends DomainEvent

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

trait ArtworkService:
  def upload(cmd: UploadArtworkCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def uploadRevision(cmd: UploadRevisionCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def runPreflight(artworkId: ArtworkId, requirement: PreflightRequirement): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def approve(artworkId: ArtworkId, operatorId: EmployeeId, overrideWarningsOrFailures: Boolean = false): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def requestChanges(artworkId: ArtworkId, notes: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def reject(artworkId: ArtworkId, operatorId: EmployeeId, reason: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  /** Claims a draft for a new owner (checkout). Fails with `NotADraft` when the artwork is no longer a draft. */
  def reassignOwner(artworkId: ArtworkId, newOwner: ArtworkOwner): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def deleteDraft(artworkId: ArtworkId): Unit < (Async & Abort[ArtworkError])
  /** Moves every draft of `from` to `to` (a guest signing in). Returns how many drafts moved. */
  def transferDrafts(from: Shopper, to: Shopper): Int < Async
  def getById(artworkId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError.NotFound])
  def listByOwner(owner: ArtworkOwner): List[ArtworkSubmissionView] < Async
