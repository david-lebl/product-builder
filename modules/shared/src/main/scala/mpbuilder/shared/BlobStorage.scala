package mpbuilder.shared

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.concurrent.atomic.{AtomicLong, AtomicReference}
import scala.util.control.NonFatal

// ── Blob value types ─────────────────────────────────────────────────────────

/** Location of an object inside a [[BlobStorage]]: a relative, slash-separated path none of whose segments is empty
  * or starts with `.` (so no `.`/`..` traversal, and no hidden names).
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

    def /(segment: String): Either[BlobError.InvalidKey, BlobKey] = BlobKey(s"$k/$segment")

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

final case class BlobInfo(key: BlobKey, contentType: MediaType, size: ByteSize)

/** Lazy, pull-based, cross-platform chunked byte stream.
  *
  * Opening acquires the underlying resource; [[use]] always closes it on completion, typed failure, or exception.
  * On the JVM, `platform.blob.ByteChannels` bridges `ByteStream` with NIO channels and `InputStream` / Ox `Flow`.
  */
final class ByteStream(val open: () => Either[BlobError, ByteStream.Reader]):
  def use[A](f: ByteStream.Reader => Either[BlobError, A]): Either[BlobError, A] =
    open().flatMap { reader =>
      try f(reader)
      finally
        try reader.close()
        catch case NonFatal(_) => ()
    }

  def fold[A](zero: A)(f: (A, Array[Byte]) => Either[BlobError, A]): Either[BlobError, A] =
    use { reader =>
      @scala.annotation.tailrec
      def loop(acc: A): Either[BlobError, A] =
        reader.next() match
          case Left(err)        => Left(err)
          case Right(None)      => Right(acc)
          case Right(Some(buf)) =>
            if buf.isEmpty then loop(acc)
            else
              f(acc, buf) match
                case Left(err)   => Left(err)
                case Right(next) => loop(next)
      loop(zero)
    }

  def drain: Either[BlobError, Unit] = fold(())((_, _) => Right(()))

  def collect: Either[BlobError, Array[Byte]] =
    val out = new ByteArrayOutputStream()
    fold(())((_, chunk) => { out.write(chunk); Right(()) }).map(_ => out.toByteArray)

  def ++(next: => ByteStream): ByteStream =
    ByteStream.concat(Vector(this, ByteStream(() => next.open())))

object ByteStream:
  trait Reader extends AutoCloseable:
    /** Reads the next chunk, or `Right(None)` at EOF. */
    def next(): Either[BlobError, Option[Array[Byte]]]
    override def close(): Unit = ()

  val empty: ByteStream = new ByteStream(() =>
    Right(new Reader { def next(): Either[BlobError, Option[Array[Byte]]] = Right(None) })
  )

  def fromBytes(bytes: Array[Byte]): ByteStream =
    if bytes.isEmpty then empty
    else fromChunks(Seq(bytes))

  def fromChunks(chunks: Seq[Array[Byte]]): ByteStream =
    new ByteStream(() =>
      val it = chunks.iterator.filter(_.nonEmpty)
      Right(new Reader {
        def next(): Either[BlobError, Option[Array[Byte]]] =
          if it.hasNext then Right(Some(it.next())) else Right(None)
      })
    )

  def fail(error: BlobError): ByteStream =
    new ByteStream(() => Left(error))

  def concat(streams: Seq[ByteStream]): ByteStream =
    new ByteStream(() =>
      val remaining           = streams.iterator
      var current: Reader     = null
      def closeCurrent(): Unit =
        if current != null then
          val c = current
          current = null
          try c.close()
          catch case NonFatal(_) => ()
      Right(new Reader {
        override def next(): Either[BlobError, Option[Array[Byte]]] =
          @scala.annotation.tailrec
          def loop(): Either[BlobError, Option[Array[Byte]]] =
            if current == null then
              if !remaining.hasNext then Right(None)
              else
                remaining.next().open() match
                  case Left(err) => Left(err)
                  case Right(r)  =>
                    current = r
                    loop()
            else
              current.next() match
                case Left(err) =>
                  closeCurrent()
                  Left(err)
                case Right(None) =>
                  closeCurrent()
                  loop()
                case some @ Right(Some(_)) => some
          loop()

        override def close(): Unit = closeCurrent()
      })
    )

/** A stored object opened for reading. `body` opens lazily when consumed and releases when finished. */
final case class BlobContent(info: BlobInfo, body: ByteStream)

// ── Errors ───────────────────────────────────────────────────────────────────

enum ContentRejection derives CanEqual:
  case Empty
  case TooLarge(max: ByteSize)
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

/** Outbound port for binary object storage. Every operation streams. */
trait BlobStorage:
  def put(key: BlobKey, contentType: MediaType, body: ByteStream): Either[BlobError, BlobInfo]
  def stat(key: BlobKey): Either[BlobError, Option[BlobInfo]]
  def open(key: BlobKey): Either[BlobError, Option[BlobContent]]
  def copy(from: BlobKey, to: BlobKey): Either[BlobError, BlobInfo]
  def move(from: BlobKey, to: BlobKey, contentType: MediaType): Either[BlobError, BlobInfo]
  def delete(key: BlobKey): Either[BlobError, Unit]

enum TransferMethod(val verb: String) derives CanEqual:
  case Put  extends TransferMethod("PUT")
  case Post extends TransferMethod("POST")

final case class PresignedRequest(
    method: TransferMethod,
    url: String,
    headers: Map[String, String],
    expiresAt: Instant
)

trait DirectUploads:
  def presignUpload(key: BlobKey, size: ByteSize, expiresAt: Instant): Either[BlobError, PresignedRequest]

object BlobStorage:
  def inMemory(): InMemoryBlobStorage =
    new InMemoryBlobStorage(new AtomicReference(Map.empty))

  def streamOf(bytes: Array[Byte]): ByteStream = ByteStream.fromBytes(bytes)

  def collect(body: ByteStream): Either[BlobError, Array[Byte]] = body.collect

final class InMemoryBlobStorage private[shared] (ref: AtomicReference[Map[BlobKey, InMemoryBlobStorage.Entry]])
    extends BlobStorage:
  import InMemoryBlobStorage.Entry

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): Either[BlobError, BlobInfo] =
    body.collect.map { bytes =>
      val info = BlobInfo(key, contentType, ByteSize.fromBytes(bytes.length.toLong))
      ref.update(_.updated(key, Entry(info, bytes)))
      info
    }

  override def stat(key: BlobKey): Either[BlobError, Option[BlobInfo]] =
    Right(ref.get().get(key).map(_.info))

  override def open(key: BlobKey): Either[BlobError, Option[BlobContent]] =
    Right(ref.get().get(key).map(e => BlobContent(e.info, ByteStream.fromBytes(e.bytes))))

  override def copy(from: BlobKey, to: BlobKey): Either[BlobError, BlobInfo] =
    transfer(from, to, keepSource = true, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): Either[BlobError, BlobInfo] =
    transfer(from, to, keepSource = false, contentType = Some(contentType))

  override def delete(key: BlobKey): Either[BlobError, Unit] =
    ref.update(_ - key)
    Right(())

  private def transfer(
      from: BlobKey,
      to: BlobKey,
      keepSource: Boolean,
      contentType: Option[MediaType]
  ): Either[BlobError, BlobInfo] =
    ref.get().get(from) match
      case None    => Left(BlobError.NotFound(from))
      case Some(e) =>
        val info = BlobInfo(to, contentType.getOrElse(e.info.contentType), e.info.size)
        ref.update(m => (if keepSource then m else m - from).updated(to, Entry(info, e.bytes)))
        Right(info)

object InMemoryBlobStorage:
  private[shared] final case class Entry(info: BlobInfo, bytes: Array[Byte])

// ── Monotonic ID sequence port ───────────────────────────────────────────────

trait IdSequence:
  def next(): Long

object IdSequence:
  def inMemory(start: Long = 0L): IdSequence =
    val counter = new AtomicLong(start)
    new IdSequence { def next(): Long = counter.incrementAndGet() }
