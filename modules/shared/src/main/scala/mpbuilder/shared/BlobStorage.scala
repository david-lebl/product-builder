package mpbuilder.shared

import cats.data.EitherT
import cats.effect.{IO, Ref}
import cats.syntax.all.*
import fs2.{Chunk, Stream}

import java.time.Instant
import scala.util.control.NoStackTrace

// ── Blob value types ─────────────────────────────────────────────────────────

/** Location of an object inside a [[BlobStorage]]: a relative, slash-separated path none of whose segments is empty
  * or starts with `.` (so no `.`/`..` traversal, and no hidden names: adapters keep their own temporary objects under
  * dot-names, which no key can address), safe as a filesystem path and as an object-store name alike.
  */
opaque type BlobKey = String
object BlobKey:
  private val Pattern = "^[A-Za-z0-9][A-Za-z0-9._/-]{0,511}$".r

  def apply(raw: String): Either[BlobError.InvalidKey, BlobKey] =
    val segments = raw.split('/')
    if Pattern.matches(raw) && !segments.exists(s => s.isEmpty || s.startsWith(".")) then Right(raw)
    else Left(BlobError.InvalidKey(raw))

  def unsafe(raw: String): BlobKey = raw

  extension (k: BlobKey)
    def value: String = k

    /** Appends one or more path segments (validated as a whole). */
    def /(segment: String): Either[BlobError.InvalidKey, BlobKey] = BlobKey(s"$k/$segment")

    /** Last path segment (e.g. for `Content-Disposition`). */
    def fileName: String = k.substring(k.lastIndexOf('/') + 1)

  given CanEqual[BlobKey, BlobKey] = CanEqual.derived

/** A `type/subtype` media type (RFC 6838), lowercase, without parameters. */
opaque type MediaType = String
object MediaType:
  private val Pattern = "^[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*$".r

  val OctetStream: MediaType = "application/octet-stream"
  val Pdf: MediaType         = "application/pdf"
  val Tiff: MediaType        = "image/tiff"
  val Png: MediaType         = "image/png"
  val Jpeg: MediaType        = "image/jpeg"
  val Webp: MediaType        = "image/webp"
  val Svg: MediaType         = "image/svg+xml"
  val PostScript: MediaType  = "application/postscript"
  val Photoshop: MediaType   = "image/vnd.adobe.photoshop"

  def apply(raw: String): Either[String, MediaType] =
    val normalized = raw.trim.toLowerCase.takeWhile(_ != ';').trim
    if Pattern.matches(normalized) then Right(normalized) else Left(s"Invalid media type: '$raw'")

  extension (m: MediaType) def value: String = m

  given CanEqual[MediaType, MediaType] = CanEqual.derived

/** What a store knows about one object (`size` is a non-negative [[ByteSize]]). Checksums are not a storage concern: they are computed while ingesting
  * ([[ContentIngest]]) and kept by the owning context.
  */
final case class BlobInfo(key: BlobKey, contentType: MediaType, size: ByteSize)

/** Bytes as they travel between HTTP, the ingest pipeline and the stores.
  *
  * fs2 streams fail with `Throwable`s only, so a [[BlobError]] raised inside a stream (e.g. [[ContentIngest]]
  * rejecting it mid-transfer) travels as a [[BlobStreamError]]; sinks turn it back into a typed failure with
  * [[BlobStorage.attempt]].
  */
type ByteStream = Stream[IO, Byte]

/** A [[BlobError]] carried through a [[ByteStream]]'s error channel. */
final case class BlobStreamError(error: BlobError) extends RuntimeException(error.message) with NoStackTrace

/** A stored object opened for reading. `body` opens the object lazily when run and releases it when it completes,
  * fails or is interrupted (no enclosing resource scope needed, so it can be handed to an HTTP response as is).
  */
final case class BlobContent(info: BlobInfo, body: ByteStream)

// ── Errors ───────────────────────────────────────────────────────────────────

/** Why ingested bytes were refused. Raised mid-stream (as [[BlobError.Rejected]]) as soon as a rule is broken. */
enum ContentRejection derives CanEqual:
  case Empty
  case TooLarge(max: ByteSize)

  /** The stream ended with a different number of bytes than the client declared up front. */
  case SizeMismatch(declared: ByteSize, received: ByteSize)
  case UnsupportedFormat(detected: Option[FileFormat], allowed: Set[FileFormat])
  case UnsafeContent(reason: String)

  def message: String = this match
    case Empty                         => "The file is empty"
    case TooLarge(max)                 => s"The file exceeds the maximum of ${max.show}"
    case SizeMismatch(declared, got)   => s"Expected ${declared.toBytes} bytes but received ${got.toBytes}"
    case UnsupportedFormat(det, allow) =>
      s"File type ${det.fold("unknown")(_.id)} is not accepted (allowed: ${allow.toList.map(_.id).sorted.mkString(", ")})"
    case UnsafeContent(reason) => s"File rejected: $reason"

enum BlobError derives CanEqual:
  case InvalidKey(raw: String)
  case NotFound(key: BlobKey)
  case Rejected(reason: ContentRejection)
  case StorageFailure(detail: String)

  def message: String = this match
    case InvalidKey(raw)        => s"Invalid blob storage key: '$raw'"
    case NotFound(key)          => s"Blob '${key.value}' not found"
    case Rejected(reason)       => reason.message
    case StorageFailure(detail) => s"Blob storage failure: $detail"

// ── Ports ────────────────────────────────────────────────────────────────────

/** Outbound port for binary object storage. Vendor neutral: every operation streams, so no adapter ever holds a
  * whole object in memory.
  *
  * Adapters:
  *   - [[BlobStorage.inMemory]] — cross-platform `Ref`-backed store (static browser demo & tests)
  *   - `mpbuilder.platform.blob.LocalFileBlobStorage` — JVM local filesystem (default)
  *   - `mpbuilder.platform.blob.GcsBlobStorage` — Google Cloud Storage (`BLOB_STORAGE=gcs`)
  */
trait BlobStorage:

  /** Stores `body` under `key`, replacing any previous object. Atomic: the object becomes visible only once `body`
    * completed; when it fails or is interrupted (e.g. [[ContentIngest]] rejects it mid-stream, or the client
    * disconnects) nothing is left behind and the stream's error is propagated unchanged.
    */
  def put(key: BlobKey, contentType: MediaType, body: ByteStream): EitherT[IO, BlobError, BlobInfo]

  def stat(key: BlobKey): EitherT[IO, BlobError, Option[BlobInfo]]

  def open(key: BlobKey): EitherT[IO, BlobError, Option[BlobContent]]

  /** Server-side copy (no bytes through the caller), keeping the content type. `NotFound` when `from` is missing. */
  def copy(from: BlobKey, to: BlobKey): EitherT[IO, BlobError, BlobInfo]

  /** Moves `from` to `to`, (re)typing it as `contentType` — how staged, untyped uploads are promoted once their
    * content was verified. `NotFound` when `from` is missing.
    */
  def move(from: BlobKey, to: BlobKey, contentType: MediaType): EitherT[IO, BlobError, BlobInfo]

  /** Idempotent: deleting a missing object succeeds. */
  def delete(key: BlobKey): EitherT[IO, BlobError, Unit]

/** How a client sends bytes straight to a store, bypassing the API server. */
enum TransferMethod(val verb: String) derives CanEqual:
  case Put  extends TransferMethod("PUT")
  case Post extends TransferMethod("POST")

/** A pre-authorised request a client may send an object's bytes with (e.g. a V4-signed GCS resumable URL). */
final case class PresignedRequest(
    method: TransferMethod,
    url: String,
    headers: Map[String, String],
    expiresAt: Instant
)

/** Optional store capability: direct client uploads. A store that offers it lets clients upload large files without
  * the bytes ever touching the API server; the receiving context then takes the object out of the client's reach
  * (moves it to a key no presigned request names) and verifies it there through [[ContentIngest]] before using it.
  * No current adapter implements it (GCS is the intended first one).
  */
trait DirectUploads:
  /** A request uploading exactly `size` bytes to `key`, valid until `expiresAt`.
    *
    * Adapters must make the request '''create-only''': it may create `key` but never overwrite an existing object (GCS: a
    * V4-signed URL bound to `x-goog-if-generation-match: 0`; S3: `If-None-Match: *`). Together with the move to a
    * client-unreachable key before verification, that guarantees the verified bytes are the promoted bytes.
    */
  def presignUpload(key: BlobKey, size: ByteSize, expiresAt: Instant): EitherT[IO, BlobError, PresignedRequest]

object BlobStorage:

  /** Cross-platform in-memory adapter (static demo & tests). */
  def inMemory: IO[InMemoryBlobStorage] =
    IO.ref(Map.empty[BlobKey, InMemoryBlobStorage.Entry]).map(new InMemoryBlobStorage(_))

  /** A one-chunk stream over `bytes` (seeders, tests). */
  def streamOf(bytes: Array[Byte]): ByteStream =
    Stream.chunk(Chunk.array(bytes))

  /** A stream failing with `error` (carried as a [[BlobStreamError]]). */
  def raise(error: BlobError): Stream[IO, Nothing] = Stream.raiseError[IO](BlobStreamError(error))

  /** `io` failing with `error` (carried as a [[BlobStreamError]]), for effects run inside a stream. */
  def raiseIO[A](error: BlobError): IO[A] = IO.raiseError(BlobStreamError(error))

  /** Runs `io` (typically a stream being drained), turning a [[BlobStreamError]] into a typed failure. */
  def attempt[A](io: IO[A]): EitherT[IO, BlobError, A] =
    EitherT(io.map(Right(_): Either[BlobError, A]).recover { case BlobStreamError(e) => Left(e) })

  /** Drains `body` into one array — only for small objects (tests, demo adapters). */
  def collect(body: ByteStream): EitherT[IO, BlobError, Array[Byte]] =
    attempt(body.chunks.compile.toVector.map(chunks => Chunk.concat(chunks).toArray))

final class InMemoryBlobStorage private[shared] (ref: Ref[IO, Map[BlobKey, InMemoryBlobStorage.Entry]])
    extends BlobStorage:
  import InMemoryBlobStorage.Entry

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): EitherT[IO, BlobError, BlobInfo] =
    BlobStorage.collect(body).semiflatMap { bytes =>
      val info = BlobInfo(key, contentType, ByteSize.fromBytes(bytes.length.toLong))
      ref.update(_.updated(key, Entry(info, bytes))).as(info)
    }

  override def stat(key: BlobKey): EitherT[IO, BlobError, Option[BlobInfo]] =
    ref.get.map(_.get(key).map(_.info)).liftE

  override def open(key: BlobKey): EitherT[IO, BlobError, Option[BlobContent]] =
    ref.get.map(_.get(key).map(e => BlobContent(e.info, BlobStorage.streamOf(e.bytes)))).liftE

  override def copy(from: BlobKey, to: BlobKey): EitherT[IO, BlobError, BlobInfo] =
    transfer(from, to, keepSource = true, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): EitherT[IO, BlobError, BlobInfo] =
    transfer(from, to, keepSource = false, contentType = Some(contentType))

  override def delete(key: BlobKey): EitherT[IO, BlobError, Unit] =
    ref.update(_ - key).liftE

  private def transfer(
      from: BlobKey,
      to: BlobKey,
      keepSource: Boolean,
      contentType: Option[MediaType]
  ): EitherT[IO, BlobError, BlobInfo] =
    ref.get.map(_.get(from)).someOrFail(BlobError.NotFound(from)).semiflatMap { e =>
      val info = BlobInfo(to, contentType.getOrElse(e.info.contentType), e.info.size)
      ref.update(m => (if keepSource then m else m - from).updated(to, Entry(info, e.bytes))).as(info)
    }

object InMemoryBlobStorage:
  /** `bytes` is never mutated after it is stored. */
  private[shared] final case class Entry(info: BlobInfo, bytes: Array[Byte])

// ── Monotonic ID sequence port ───────────────────────────────────────────────

/** Source of unique, monotonically increasing numbers for human-friendly IDs (`ord-N`, `ORD-YYYY-NNNN`).
  * In-memory for the static demo; backed by a PostgreSQL `SEQUENCE` in persistent mode so IDs never
  * collide across server restarts.
  */
trait IdSequence:
  def next: IO[Long]

object IdSequence:
  def inMemory(start: Long = 0L): IO[IdSequence] =
    IO.ref(start).map(counter => new IdSequence { def next: IO[Long] = counter.updateAndGet(_ + 1) })
