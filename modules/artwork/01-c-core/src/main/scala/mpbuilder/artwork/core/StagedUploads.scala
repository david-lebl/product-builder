package mpbuilder.artwork
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

/** How the bytes of a staged upload travel, fixed when it begins. */
private[artwork] enum UploadTransfer derives CanEqual:
  /** Through the API, as the consecutive [[UploadParts]] of `partSize` bytes (kept, so a later policy change never
    * re-splits an upload in flight).
    */
  case ThroughApi(partSize: ByteSize)

  /** Straight to the store with a presigned request ([[DirectUploads]]); verified when claimed. */
  case Direct

/** Lifecycle of a staged upload's bytes. Every change is a compare-and-set on the repository
  * ([[StagedUploadRepository.transition]]), so concurrent requests can never overwrite each other's progress:
  * {{{
  *  through the API:
  *   Receiving(0) ─part k (k = next, or k = next-1 again)→ Receiving(k+1) ─last part, assembled & verified→ Received
  *        ↑                                                                            │ file refused
  *        └──────────────────────────────── parts discarded ←─────────────────────────┘
  *  direct:
  *   Receiving(0) ─claim: object moved out of the client's reach & verified→ Received
  *
  *  both:
  *   Received ─claim reserves it→ Claiming ─bytes moved, submission recorded→ (record removed)
  *                                   └─ move or recording failed: bytes moved back→ Received
  * }}}
  */
private[artwork] enum StagedUploadState derives CanEqual:
  /** Parts `0 until next` of a through-API upload are stored. (A direct upload stays at `Receiving(First)` until it
    * is claimed: its bytes go to the store without the API noticing.)
    */
  case Receiving(next: PartNumber)

  /** The whole file is held (at [[StagedUpload.receivedKey]]) and was verified. */
  case Received(content: VerifiedContent)

  /** A claim reserved the upload and is moving its verified bytes to the artwork's key. Never claimable by another
    * request; purged like any other upload if the claim never finishes.
    */
  case Claiming(content: VerifiedContent)

/** What receiving one part means for an upload (see [[StagedUpload.acceptPart]]). */
private[artwork] enum PartIntake derives CanEqual:
  /** Store the part, which must have exactly `size` bytes; the upload is at `Receiving(next)`. */
  case Store(parts: UploadParts, size: ByteSize, next: PartNumber)

  /** The last part sent again after the upload completed (its answer was lost): nothing to store, answer as before. */
  case Replay(content: VerifiedContent)

/** A file announced by its owner and waiting to be claimed by an artwork submission. Its bytes live under
  * [[StagedUpload.stagingKey]] (assembled from [[StagedUpload.partKey]]s when sent through the API) until the claim
  * moves them to the artwork's own key.
  */
private[artwork] final case class StagedUpload(
    id: UploadId,
    owner: UploadOwner,
    purpose: UploadPurpose,
    fileName: NonEmptyString,
    /** Exact size the owner announced. */
    declaredSize: ByteSize,
    transfer: UploadTransfer,
    state: StagedUploadState,
    createdAt: Instant,
    expiresAt: Instant
):
  def isExpired(now: Instant): Boolean = !now.isBefore(expiresAt)

  /** The parts of a through-API upload. */
  def parts: Option[UploadParts] = transfer match
    case UploadTransfer.ThroughApi(partSize) => Some(UploadParts(declaredSize, partSize))
    case UploadTransfer.Direct               => None

  /** Whether `sender` may send `part` now, and what to do with it. */
  def acceptPart(sender: UploadOwner, part: PartNumber, now: Instant): Either[ArtworkError, PartIntake] =
    for
      _      <- checkOwner(sender)
      _      <- checkLive(now)
      parts  <- parts.toRight(ArtworkError.UploadTransferMismatch(id))
      intake <- state match
        case StagedUploadState.Receiving(next) =>
          parts
            .sizeOf(part)
            .filter(_ => part == next || part.next == next)
            .map(PartIntake.Store(parts, _, next))
            .toRight(ArtworkError.UnexpectedPart(id, part, next))
        case StagedUploadState.Received(content) if parts.isLast(part)     => Right(PartIntake.Replay(content))
        case StagedUploadState.Received(_) | StagedUploadState.Claiming(_) =>
          Left(ArtworkError.UploadAlreadyReceived(id))
    yield intake

  /** Why `part` lost the race for this (re-read) upload: someone else moved its state on. */
  def conflict(part: PartNumber): ArtworkError = state match
    case StagedUploadState.Receiving(next)                             => ArtworkError.UnexpectedPart(id, part, next)
    case StagedUploadState.Received(_) | StagedUploadState.Claiming(_) => ArtworkError.UploadAlreadyReceived(id)

  /** Whether `claimant` may claim this upload as a `purpose` file now. */
  def checkClaim(claimant: UploadOwner, purpose: UploadPurpose, now: Instant): Either[ArtworkError, Unit] =
    for
      _ <- checkOwner(claimant)
      _ <- checkLive(now)
      _ <- Either.cond(this.purpose == purpose, (), ArtworkError.UploadPurposeMismatch(id, purpose))
    yield ()

  /** Someone else's upload is reported as missing, so that its existence is not revealed. */
  private def checkOwner(caller: UploadOwner): Either[ArtworkError, Unit] =
    Either.cond(caller == owner, (), ArtworkError.UploadNotFound(id))

  private def checkLive(now: Instant): Either[ArtworkError, Unit] =
    Either.cond(!isExpired(now), (), ArtworkError.UploadExpired(id))

private[artwork] object StagedUpload:
  def begin(
      id: UploadId,
      cmd: BeginUploadCmd,
      transfer: UploadTransfer,
      now: Instant,
      expiresAt: Instant
  ): StagedUpload =
    StagedUpload(
      id,
      cmd.owner,
      cmd.purpose,
      cmd.fileName,
      cmd.size,
      transfer,
      StagedUploadState.Receiving(PartNumber.First),
      now,
      expiresAt
    )

  /** Where the whole file of upload `id` is kept: `staging/<uploadId>` — assembled there from the parts of a
    * through-API upload, or written there by the client of a direct upload.
    */
  def stagingKey(id: UploadId): Either[BlobError.InvalidKey, BlobKey] = BlobKey(s"${StagingArea.Folder}/${id.value}")

  /** Where the bytes of a direct upload are verified and kept once claimed: `staging/<uploadId>.claimed`. No
    * presigned request ever names it, so the client cannot change what was verified before it is promoted.
    */
  def quarantineKey(id: UploadId): Either[BlobError.InvalidKey, BlobKey] =
    BlobKey(s"${StagingArea.Folder}/${id.value}.claimed")

  /** Where part `part` of upload `id` waits for the others: `staging/<uploadId>.part<n>` — a sibling of the file's
    * key rather than a child, which a filesystem store could not hold next to the file itself.
    */
  def partKey(id: UploadId, part: PartNumber): Either[BlobError.InvalidKey, BlobKey] =
    BlobKey(s"${StagingArea.Folder}/${id.value}.part${part.value}")

  /** Where the verified bytes of a `Received` upload are: the staging key for through-API uploads, the quarantine
    * key for direct ones.
    */
  def receivedKey(upload: StagedUpload): Either[BlobError.InvalidKey, BlobKey] = upload.transfer match
    case UploadTransfer.ThroughApi(_) => stagingKey(upload.id)
    case UploadTransfer.Direct        => quarantineKey(upload.id)

  /** Every key that may hold bytes of `upload`, whatever its state (deleting a missing object is a no-op). */
  def allKeys(upload: StagedUpload): List[BlobKey] =
    (stagingKey(upload.id) :: quarantineKey(upload.id) :: upload.parts.toList.flatMap(_.all).map(partKey(upload.id, _)))
      .flatMap(_.toOption)

/** Persistence port for staged uploads. Records are created once and then only changed by compare-and-set state
  * transitions; nothing ever rewrites an upload's owner (except [[transferOwner]]), purpose, size or transfer.
  */
private[artwork] trait StagedUploadRepository:
  /** Records a new upload (its id is fresh and random, so it never replaces another). */
  def insert(upload: StagedUpload): IO[Unit]
  def find(id: UploadId): IO[Option[StagedUpload]]

  /** Atomically replaces upload `id`'s state with `to` if it is still exactly `from`. `false` (and nothing changed)
    * when the upload is gone or in another state — a deleted record is never resurrected.
    */
  def transition(id: UploadId, from: StagedUploadState, to: StagedUploadState): IO[Boolean]

  /** Atomically deletes the record; `false` when it was already gone. */
  def remove(id: UploadId): IO[Boolean]

  /** Uploads whose expiry is at or before `now`. */
  def expired(now: Instant): IO[List[StagedUpload]]

  /** How many uploads of `owner` are still open, i.e. not expired at `now`. */
  def countOpen(owner: UploadOwner, now: Instant): IO[Int]

  /** Gives every upload of `from` to `to`. Returns how many changed owner. */
  def transferOwner(from: UploadOwner, to: UploadOwner): IO[Int]

private[artwork] object StagedUploadRepository:

  /** Cross-platform in-memory adapter (static demo & tests): every write is one atomic `modify` of an `AtomicRef`. */
  def inMemory: IO[StagedUploadRepository] =
    IO.ref(Map.empty[UploadId, StagedUpload]).map(new InMemory(_))

  private final class InMemory(ref: Ref[IO, Map[UploadId, StagedUpload]]) extends StagedUploadRepository:
    override def insert(upload: StagedUpload): IO[Unit] = ref.update(_.updated(upload.id, upload))

    override def find(id: UploadId): IO[Option[StagedUpload]] = ref.get.map(_.get(id))

    override def transition(id: UploadId, from: StagedUploadState, to: StagedUploadState): IO[Boolean] =
      ref.modify { m =>
        m.get(id) match
          case Some(u) if u.state == from => (m.updated(id, u.copy(state = to)), true)
          case _                          => (m, false)
      }

    override def remove(id: UploadId): IO[Boolean] = ref.modify(m => (m - id, m.contains(id)))

    override def expired(now: Instant): IO[List[StagedUpload]] =
      ref.get.map(_.values.filter(_.isExpired(now)).toList.sortBy(_.expiresAt))

    override def countOpen(owner: UploadOwner, now: Instant): IO[Int] =
      ref.get.map(_.values.count(u => u.owner == owner && !u.isExpired(now)))

    override def transferOwner(from: UploadOwner, to: UploadOwner): IO[Int] =
      ref.modify { m =>
        val moved = m.collect { case (id, u) if u.owner == from => id -> u.copy(owner = to) }
        (m ++ moved, moved.size)
      }
