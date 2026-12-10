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

/** One verified file in [[BlobStorage]]: the format detected from its content (never the client's claim), its exact
  * size and SHA-256. Never a URL — download links are derived from `key` at read time by the HTTP / UI layers.
  */
final case class StoredFile(key: BlobKey, format: FileFormat, size: ByteSize, sha256: Sha256Digest)

/** The files of one revision: the print original and an optional separate (lightweight) preview image. */
final case class AssetFileMetadata(
    fileName: NonEmptyString,
    original: StoredFile,
    preview: Option[StoredFile] = None
):
  /** What to show as a thumbnail: the dedicated preview, else the original itself. */
  def previewOrOriginal: StoredFile = preview.getOrElse(original)

  /** Every stored object of this revision. */
  def storedFiles: List[StoredFile] = original :: preview.toList

final case class ExtractedFileSpecs(
    resolutionDpi: Int,
    trimSize: Dimension2D,
    bleed: NonNegativeMm,
    colorSpace: ColorSpace,
    pageCount: Int,
    fontsEmbedded: Boolean,
    hasUnflattenedTransparency: Boolean = false
)

/** Print-readiness contract owned by `artwork` (decoupled from `catalog` via ACL translation). */
final case class PreflightRequirement(
    expectedTrimSize: Dimension2D,
    dimensionToleranceMm: NonNegativeMm = NonNegativeMm.unsafe(1),
    requiredBleed: NonNegativeMm,
    minResolutionDpi: Int = 300,
    expectedPageCount: Option[Int] = None,
    allowedColorSpaces: Set[ColorSpace] = Set(ColorSpace.CMYK, ColorSpace.Grayscale, ColorSpace.CMYKWithSpot),
    requireEmbeddedFonts: Boolean = true
)

enum PreflightCheckKind:
  case Resolution, Bleed, TrimDimensions, ColorSpace, PageCount, FontEmbedding, Transparency

enum CheckOutcome:
  case Passed
  case Warning(detail: String)
  case Failed(detail: String)

final case class PreflightCheckResult(
    kind: PreflightCheckKind,
    outcome: CheckOutcome
)

final case class PreflightReport(
    checks: List[PreflightCheckResult],
    evaluatedAt: Instant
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

/** Where this artwork originated.
  *
  *   - `CustomerUpload`: customer uploaded their own print file directly.
  *   - `DesignStudio`: created in Design Studio; the artwork's file is only a low-res customer proof/preview,
  *     while backoffice generates manufacturing PDF(s) from the frozen `snapshotId` via `DesignProductionService`.
  */
enum ArtworkSource derives CanEqual:
  case CustomerUpload
  case DesignStudio(designId: DesignId, snapshotId: Option[DesignSnapshotId] = None)

final case class ArtworkRevision(
    revisionNumber: Int,
    file: AssetFileMetadata,
    extractedSpecs: ExtractedFileSpecs,
    preflight: Option[PreflightReport],
    uploadedAt: Instant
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
    source: ArtworkSource = ArtworkSource.CustomerUpload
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

// ── Staged uploads ──────────────────────────────────────────────────────────

/** Opaque handle of one staged upload: `upl_` + 32 lowercase hex digits, so it cannot be guessed from another
  * one. (Unguessability is defence in depth only: every use is also checked against the [[UploadOwner]].)
  */
opaque type UploadId = String
object UploadId:
  private val Pattern = "^upl_[0-9a-f]{32}$".r

  def apply(raw: String): Validation[String, UploadId] =
    if Pattern.matches(raw) then Validation.succeed(raw) else Validation.fail(s"Invalid upload id: '$raw'")

  /** A fresh unguessable id: 122 random bits from `UUID.randomUUID` (`SecureRandom` on the JVM — Kyo's default
    * `Random` is a predictable PRNG, and upload ids end up in blob keys that must not be enumerable).
    */
  def random(using Frame): UploadId < Sync =
    Sync.defer("upl_" + java.util.UUID.randomUUID().toString.replace("-", ""))

  /** Tests and fixtures only. */
  def unsafe(raw: String): UploadId = raw

  extension (id: UploadId) def value: String = id

  given CanEqual[UploadId, UploadId] = CanEqual.derived

/** Who may send the bytes of a staged upload and later claim it for an artwork. */
enum UploadOwner derives CanEqual:
  case Shopper(shopper: mpbuilder.shared.Shopper)
  case Staff(employee: EmployeeId)

/** What a staged upload will become; picks the allowed formats and size limit from the [[ArtworkStoragePolicy]]. */
enum UploadPurpose derives CanEqual:
  /** The print file itself. */
  case Original

  /** A lightweight image shown instead of the original in lists and thumbnails. */
  case Preview

  /** A high-resolution customer photo uploaded from Design Studio (claimed into `designs/assets/<sha256>`). */
  case DesignAsset

/** Announces an upload: what it is, who sends it and exactly how many bytes will follow. */
final case class BeginUploadCmd(
    owner: UploadOwner,
    purpose: UploadPurpose,
    fileName: NonEmptyString,
    size: ByteSize,
    uploader: Uploader
)

/** Zero-based number of one part of a staged upload sent through the API ([[UploadTarget.ThroughApi]]). */
opaque type PartNumber = Int
object PartNumber:
  val First: PartNumber = 0

  def apply(raw: Int): Validation[String, PartNumber] =
    if raw >= 0 then Validation.succeed(raw) else Validation.fail(s"Invalid part number: $raw")

  /** A part number in its decimal form (e.g. a URL path segment). */
  def parse(raw: String): Validation[String, PartNumber] =
    raw.toIntOption.filter(_ => raw.forall(_.isDigit)).fold(Validation.fail(s"Invalid part number: '$raw'"))(apply)

  /** Parts `0 until count`. */
  def below(count: Int): List[PartNumber] = List.range(0, count)

  extension (p: PartNumber)
    def value: Int       = p
    def next: PartNumber = p + 1

  given CanEqual[PartNumber, PartNumber] = CanEqual.derived

/** How the `total` bytes of an upload are split into consecutive parts `0 until count`: every part holds exactly
  * `partSize` bytes except the last, which holds the (non-empty) rest. Pure arithmetic shared by the server, which
  * checks every part against it, and the clients, which slice the file with it.
  */
final case class UploadParts(total: ByteSize, partSize: ByteSize):
  private def step: Long = partSize.toBytes.max(1L)

  /** `ceil(total / partSize)`. */
  def count: Int = ((total.toBytes + step - 1) / step).toInt

  def all: List[PartNumber] = PartNumber.below(count)

  def isLast(part: PartNumber): Boolean = part.value == count - 1

  /** Byte offset of `part` in the whole file. */
  def offsetOf(part: PartNumber): Long = part.value.toLong * step

  /** Exact size of `part`; `None` when the upload has no such part. */
  def sizeOf(part: PartNumber): Option[ByteSize] =
    Option.when(part.value < count)(ByteSize.fromBytes((total.toBytes - offsetOf(part)).min(step)))

/** Where the client sends the bytes of a staged upload. */
enum UploadTarget derives CanEqual:
  /** Through the API itself, as the consecutive [[UploadParts]] of `partSize` bytes (the BFF's part endpoint for
    * the ticket's id — the domain knows no URLs). Parts bound every request body, whatever the file size.
    */
  case ThroughApi(partSize: ByteSize)

  /** Straight to the blob store with a pre-authorised request; verified when the upload is claimed. */
  case Direct(request: PresignedRequest)

/** Permission to send exactly `size` bytes for upload `id` until `expiresAt`. */
final case class UploadTicket(id: UploadId, target: UploadTarget, size: ByteSize, expiresAt: Instant)

/** Bytes that arrived through the API and passed verification. */
final case class ReceivedUpload(id: UploadId, fileName: NonEmptyString, content: VerifiedContent)

/** What receiving one part of a [[UploadTarget.ThroughApi]] upload achieved. */
enum UploadProgress derives CanEqual:
  /** The part was stored; `next` is the part to send next. */
  case PartStored(id: UploadId, next: PartNumber)

  /** That was the last part: the whole file was assembled and verified. */
  case Complete(upload: ReceivedUpload)

/** Blob-key layout of staged uploads. Everything under it is unverified client bytes, so it is never served. */
object StagingArea:
  val Folder: String = "staging"

  /** Whether `key` holds staged (unverified) bytes, i.e. its first segment is the staging folder — compared
    * case-insensitively, since a case-insensitive filesystem store resolves `Staging/…` to the same folder.
    */
  def contains(key: BlobKey): Boolean = key.value.takeWhile(_ != '/').equalsIgnoreCase(Folder)

/** The staged uploads an artwork submission or revision claims. Names, formats and sizes come from the uploads and
  * their verified bytes, never from the client.
  */
final case class FileUpload(original: UploadId, preview: Option[UploadId] = None):
  def uploadIds: List[UploadId] = original :: preview.toList

final case class UploadArtworkCmd(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    file: FileUpload,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement],
    uploader: Uploader,
    /** Who claims the staged uploads; must be their owner. */
    uploadedBy: UploadOwner,
    versionIndex: Int = 1,
    source: ArtworkSource = ArtworkSource.CustomerUpload
)

final case class UploadRevisionCmd(
    artworkId: ArtworkId,
    file: FileUpload,
    extractedSpecs: ExtractedFileSpecs,
    requirement: Option[PreflightRequirement],
    uploader: Uploader,
    /** Who claims the staged uploads; must be their owner. */
    uploadedBy: UploadOwner
)

enum ArtworkError(val message: String):
  case NotFound(id: ArtworkId) extends ArtworkError(s"Artwork '${id.value}' not found")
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

  /** The bytes break the storage policy (empty, too large, size mismatch, format, unsafe content). */
  case FileRejected(reason: ContentRejection) extends ArtworkError(reason.message)

  /** The announced size is over the uploader's limit (refused before any byte is sent). */
  case FileTooLarge(size: ByteSize, max: ByteSize)
      extends ArtworkError(s"The file is ${size.show}, more than the maximum of ${max.show}")

  /** No such upload — also when the caller does not own it, so that its existence is not revealed. */
  case UploadNotFound(id: UploadId) extends ArtworkError(s"Upload '${id.value}' not found")
  case UploadExpired(id: UploadId)
      extends ArtworkError(s"Upload '${id.value}' has expired; please upload the file again")

  /** The upload's bytes have not arrived (yet). */
  case UploadNotReceived(id: UploadId) extends ArtworkError(s"The file of upload '${id.value}' has not been received")
  case UploadAlreadyReceived(id: UploadId)
      extends ArtworkError(s"The file of upload '${id.value}' was already received")

  /** A part was sent through the API for an upload whose bytes go straight to the store. */
  case UploadTransferMismatch(id: UploadId)
      extends ArtworkError(s"Upload '${id.value}' is sent straight to the file store, not through the API")

  /** The owner already has the maximum number of open (unclaimed, unexpired) uploads. */
  case TooManyOpenUploads(max: Int)
      extends ArtworkError(s"Too many uploads in progress (at most $max); finish or wait for some of them first")

  /** Parts are accepted in order: `expected` next, or a retry of the one before it. */
  case UnexpectedPart(id: UploadId, part: PartNumber, expected: PartNumber)
      extends ArtworkError(s"Upload '${id.value}' expects part ${expected.value} next, not part ${part.value}")

  /** The upload was announced for another purpose (e.g. an original sent as preview). */
  case UploadPurposeMismatch(id: UploadId, expected: UploadPurpose)
      extends ArtworkError(s"Upload '${id.value}' is not a ${expected.toString.toLowerCase} file")

  /** The blob store failed (not the client's fault; retrying may help). */
  case StorageUnavailable(detail: String) extends ArtworkError(s"File storage is unavailable: $detail")

// ── Storage Policy (configuration) ──────────────────────────────────────────

/** Per-customer-class limits. */
final case class ArtworkTierLimits(
    /** Max size of one original print file. */
    maxFileBytes: ByteSize,
    /** Max revisions one artwork submission may accumulate (customer uploads only; staff are not capped). */
    maxRevisionsPerArtwork: Int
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
    maxPreviewBytes: ByteSize,
    /** SVG is checked as a whole document, so it is buffered while verified — up to this size. */
    maxSvgBytes: ByteSize,
    /** How long a staged upload may wait for its bytes and its claim before it is purged. */
    uploadTtl: Duration,
    /** How many open (unexpired) staged uploads one owner may have at a time. */
    maxOpenUploads: Int,
    /** Size of the parts uploads are sent through the API in ([[UploadParts]]); bounds every HTTP request body.
      * At least [[FileFormat.SniffBytes]], so that the first part alone reveals the file's format.
      */
    uploadPartSize: ByteSize,
    /** Individuals and anonymous visitors. */
    standard: ArtworkTierLimits,
    /** Active Business / Agency customers. */
    b2b: ArtworkTierLimits
):

  /** Largest file `uploader` may upload for `purpose` (staff get the largest original limit). */
  def maxFileBytes(purpose: UploadPurpose, uploader: Uploader): ByteSize = purpose match
    case UploadPurpose.Preview                              => maxPreviewBytes
    case UploadPurpose.Original | UploadPurpose.DesignAsset =>
      uploader match
        case Uploader.Standard => standard.maxFileBytes
        case Uploader.B2b      => b2b.maxFileBytes
        case Uploader.Staff    => standard.maxFileBytes.max(b2b.maxFileBytes)

  /** Max revisions an artwork may hold after an upload by `uploader`; `None` = not capped. */
  def revisionCap(uploader: Uploader): Option[Int] = uploader match
    case Uploader.Standard => Some(standard.maxRevisionsPerArtwork)
    case Uploader.B2b      => Some(b2b.maxRevisionsPerArtwork)
    case Uploader.Staff    => None

  /** What the bytes of an upload announced as `declared` bytes for `purpose` must satisfy (the size limit itself
    * was enforced when the upload began).
    */
  def contentRules(purpose: UploadPurpose, declared: ByteSize): ContentRules =
    val formats = purpose match
      case UploadPurpose.Original    => allowedFormats
      case UploadPurpose.Preview     => previewFormats
      case UploadPurpose.DesignAsset => previewFormats
    ContentRules(formats.toSet, maxSize = declared, declaredSize = Some(declared), maxSvgSize = maxSvgBytes)

object ArtworkStoragePolicy:
  val default: ArtworkStoragePolicy = ArtworkStoragePolicy(
    allowedFormats = List(FileFormat.Pdf, FileFormat.Tiff, FileFormat.Png, FileFormat.Jpeg, FileFormat.Svg),
    previewFormats = List(FileFormat.Png, FileFormat.Jpeg, FileFormat.Webp, FileFormat.Svg),
    maxPreviewBytes = 2.mib,
    maxSvgBytes = 5.mib,
    uploadTtl = 24.hours,
    maxOpenUploads = 20,
    uploadPartSize = 8.mib,
    standard = ArtworkTierLimits(maxFileBytes = 50.mib, maxRevisionsPerArtwork = 10),
    b2b = ArtworkTierLimits(maxFileBytes = 100.mib, maxRevisionsPerArtwork = 25)
  )

// ── Domain Events ────────────────────────────────────────────────────────────

final case class ArtworkUploaded(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    revisionNumber: Int,
    occurredAt: Instant
) extends DomainEvent

final case class ArtworkApproved(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    approvedBy: EmployeeId,
    occurredAt: Instant
) extends DomainEvent

/** Staff asked the customer for a new revision of the file. */
final case class ArtworkChangesRequested(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    notes: NonEmptyString,
    occurredAt: Instant
) extends DomainEvent

/** Staff refused the file outright (it cannot be fixed by a small revision). */
final case class ArtworkRejected(
    artworkId: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    rejectedBy: EmployeeId,
    reason: NonEmptyString,
    occurredAt: Instant
) extends DomainEvent

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

/** The artwork module's inbound port.
  *
  * Files arrive in two steps, independent of where the bytes travel: [[beginUpload]] stages an upload and says where
  * to send its bytes ([[UploadTarget]]); [[upload]] / [[uploadRevision]] then claim the staged uploads, which moves
  * the verified bytes to the artwork's own keys. Unclaimed uploads expire ([[purgeExpiredUploads]]).
  */
trait ArtworkService:
  /** Stages an upload of `cmd.size` bytes (checked against the uploader's limit for its purpose); refused with
    * `TooManyOpenUploads` while the owner has the policy's maximum of open uploads.
    */
  def beginUpload(cmd: BeginUploadCmd): UploadTicket < (Async & Abort[ArtworkError])

  /** Receives `part` of a [[UploadTarget.ThroughApi]] upload owned by `owner` ([[UploadParts]] of the policy's part
    * size). Parts arrive in order — the next one, or again the previous one (a retry) — and must have exactly their
    * expected size; the first one must already be of an allowed format. The last part completes the upload: the
    * parts are assembled and the whole file is verified on its way into storage. A refused part is never kept and
    * may be sent again; a refused file discards every part, and the upload starts over from part 0. Either way it
    * may be retried until it expires. Sending the last part again once the upload is complete (its answer was lost)
    * answers `Complete` again without storing anything. A request that loses a race with a concurrent one for the
    * same upload fails with a conflict (`UnexpectedPart` / `UploadAlreadyReceived`).
    */
  def receiveUpload(
      id: UploadId,
      owner: UploadOwner,
      part: PartNumber,
      body: ByteStream
  ): UploadProgress < (Async & Abort[ArtworkError])

  /** Deletes expired staged uploads and every key that may hold their bytes (best effort), whatever their state.
    * Returns how many were purged. (Defence in depth for object stores: a lifecycle rule deleting `staging/`
    * objects older than the upload TTL catches whatever a failed delete leaves behind.)
    */
  def purgeExpiredUploads: Int < Async

  /** Claims `cmd.file`'s staged uploads and records the submission. A refused upload leaves no files behind. */
  def upload(cmd: UploadArtworkCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])

  /** Like [[upload]] for a new revision; a revision over the uploader's cap is refused before anything is claimed. */
  def uploadRevision(cmd: UploadRevisionCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def runPreflight(
      artworkId: ArtworkId,
      requirement: PreflightRequirement
  ): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def approve(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      overrideWarningsOrFailures: Boolean = false
  ): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def requestChanges(artworkId: ArtworkId, notes: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError])
  def reject(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      reason: NonEmptyString
  ): ArtworkSubmissionView < (Async & Abort[ArtworkError])

  /** Claims a draft for a new owner (checkout). Fails with `NotADraft` when the artwork is no longer a draft. */
  def reassignOwner(artworkId: ArtworkId, newOwner: ArtworkOwner): ArtworkSubmissionView < (Async & Abort[ArtworkError])

  /** Copies a draft's latest revision (stored files included) into a new draft `newId` of the same owner and
    * component, keeping its preflight result. Fails with `NotADraft` once the source belongs to an order.
    */
  def copyDraft(sourceId: ArtworkId, newId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError])

  /** Deletes a draft together with its stored files. */
  def deleteDraft(artworkId: ArtworkId): Unit < (Async & Abort[ArtworkError])

  /** Moves every draft and every unclaimed staged upload of `from` to `to` (a guest signing in). Returns how many
    * drafts moved.
    */
  def transferDrafts(from: Shopper, to: Shopper): Int < Async

  /** Claims a staged [[UploadPurpose.DesignAsset]] upload owned by `owner`, moving (or deduplicating) its verified
    * bytes into `destinationKey(sha256)`. Returns the original file name and verified [[StoredFile]].
    */
  def claimDesignAssetUpload(
      uploadId: UploadId,
      owner: UploadOwner,
      destinationKey: Sha256Digest => Either[BlobError.InvalidKey, BlobKey]
  ): (NonEmptyString, StoredFile) < (Async & Abort[ArtworkError])

  /** Attaches a frozen Design Studio snapshot id to an artwork submission (called at checkout). */
  def attachDesignSnapshot(
      artworkId: ArtworkId,
      snapshotId: DesignSnapshotId
  ): ArtworkSubmissionView < (Async & Abort[ArtworkError])

  def getById(artworkId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError.NotFound])
  def listByOwner(owner: ArtworkOwner): List[ArtworkSubmissionView] < Async
