package mpbuilder.shared

import kyo.*

/** What an uploaded byte stream must satisfy to be accepted. */
final case class ContentRules(
    allowedFormats: Set[FileFormat],
    maxSize: ByteSize,
    /** Exact size the client announced before sending; the stream must match it byte for byte. */
    declaredSize: Option[ByteSize] = None,
    /** SVG is checked for script as a whole document, so SVG uploads are buffered — up to this size. */
    maxSvgSize: ByteSize = ContentRules.DefaultMaxSvgSize
):
  /** Bytes after which the stream is cut off. */
  def limit: ByteSize = declaredSize.fold(maxSize)(_.min(maxSize))

object ContentRules:
  val DefaultMaxSvgSize: ByteSize = 5.mib

/** What [[ContentIngest]] established about accepted bytes: the format detected from the content (never the
  * client's claim), the exact size and the SHA-256 of everything that passed through.
  */
final case class VerifiedContent(format: FileFormat, size: ByteSize, sha256: Sha256Digest)

/** Adapter-independent upload verification, applied once around any byte stream on its way into any sink
  * ([[BlobStorage.put]], or a draining sink when re-checking an object a client uploaded directly to the store).
  *
  * While the bytes flow it counts them (cut off at [[ContentRules.limit]]), folds them into an incremental SHA-256,
  * sniffs the format from the first [[FileFormat.SniffBytes]] against the allowlist, and buffers SVG documents for
  * the script check. Every rejection aborts the stream itself (`BlobError.Rejected`) — mid-transfer for size and
  * format, before the end of the stream for size mismatch and unsafe SVG — so an atomic sink never commits refused
  * bytes. Constant memory except for SVG (bounded by `maxSvgSize`).
  */
object ContentIngest:

  /** Runs `sink` over the verified view of `body`; `sink` must drain the stream it is given exactly once. */
  def verify[A, S](body: ByteStream, rules: ContentRules)(
      sink: ByteStream => A < (S & Async & Abort[BlobError])
  )(using Frame): (A, VerifiedContent) < (S & Async & Abort[BlobError]) =
    for
      _ <- Effects.failWhen(rules.declaredSize.exists(_.toBytes > rules.maxSize.toBytes))(
        BlobError.Rejected(ContentRejection.TooLarge(rules.maxSize))
      )
      progress <- AtomicRef.init(Scan.initial)
      verdict  <- AtomicRef.init(Option.empty[VerifiedContent])
      checked = body.tapChunk { (chunk: Chunk[Span[Byte]]) =>
        progress.get.map(s => Scan.feed(s, chunk, rules)).map {
          case Right(next)  => progress.set(next)
          case Left(reason) => Abort.fail(BlobError.Rejected(reason))
        }
      }
      // Runs after the last byte but still inside the stream, i.e. before the sink can commit.
      closing = Stream[Span[Byte], Async & Abort[BlobError]](
        progress.get.map(Scan.finish(_, rules)).map {
          case Right(content) => verdict.set(Some(content))
          case Left(reason)   => Abort.fail(BlobError.Rejected(reason))
        }
      )
      result  <- sink(checked.concat(closing))
      content <- verdict.get.someOrFail(BlobError.StorageFailure("the storage sink did not consume the whole upload"))
    yield (result, content)

  /** Verifies `body` without storing it (e.g. an object a client uploaded straight to the store). */
  def inspect(body: ByteStream, rules: ContentRules)(using Frame): VerifiedContent < (Async & Abort[BlobError]) =
    verify(body, rules)(_.discard).map(_._2)

  /** `body` held to exactly `size` bytes, without looking at its content (e.g. a middle part of a multi-part upload,
    * whose content is [[verify]]ed once the parts are assembled). Fails with `SizeMismatch` as soon as the stream runs
    * over, or after its last byte when it falls short — in both cases inside the stream, so an atomic sink never
    * commits it.
    */
  def exactly(body: ByteStream, size: ByteSize)(using Frame): ByteStream =
    def mismatch(received: Long) = BlobError.Rejected(ContentRejection.SizeMismatch(size, ByteSize.fromBytes(received)))
    Stream[Span[Byte], Async & Abort[BlobError]](
      AtomicLong.init(0L).map { received =>
        body
          .tapChunk { (chunk: Chunk[Span[Byte]]) =>
            received.addAndGet(chunk.foldLeft(0L)(_ + _.size)).map(n => Effects.failWhen(n > size.toBytes)(mismatch(n)))
          }
          .concat(
            Stream[Span[Byte], Async & Abort[BlobError]](
              received.get.map(n => Effects.failWhen(n != size.toBytes)(mismatch(n)))
            )
          )
          .emit
      }
    )

  /** Immutable scan state; `buffer` holds the head until the format is known, then (SVG only) the whole document. */
  private final case class Scan(size: Long, sha: Sha256.State, buffer: Chunk[Byte], format: Option[FileFormat])

  private object Scan:
    val initial: Scan = Scan(0L, Sha256.empty, Chunk.empty, None)

    def feed(s: Scan, chunk: Chunk[Span[Byte]], rules: ContentRules): Either[ContentRejection, Scan] =
      chunk.foldLeft[Either[ContentRejection, Scan]](Right(s))((acc, span) => acc.flatMap(step(_, span, rules)))

    private def step(s: Scan, span: Span[Byte], rules: ContentRules): Either[ContentRejection, Scan] =
      if span.isEmpty then Right(s)
      else
        val bytes = span.toArrayUnsafe // read-only use: hashed here, copied below before buffering
        val size  = s.size + bytes.length
        // The declared size first: a stream running past what the client announced is a mismatch, even when the
        // announced size is also the limit.
        rules.declaredSize.filter(d => size > d.toBytes) match
          case Some(declared) => Left(ContentRejection.SizeMismatch(declared, ByteSize.fromBytes(size)))
          case None if size > rules.maxSize.toBytes => Left(ContentRejection.TooLarge(rules.maxSize))
          case None                                 =>
            val next = s.copy(size = size, sha = s.sha.update(bytes))
            s.format match
              case Some(FileFormat.Svg) => bufferSvg(next, bytes, rules)
              case Some(_)              => Right(next)
              case None                 =>
                val buffer = s.buffer ++ Chunk.from(bytes.clone())
                if buffer.size < FileFormat.SniffBytes then Right(next.copy(buffer = buffer))
                else
                  detect(buffer, rules).flatMap {
                    case FileFormat.Svg =>
                      Either
                        .cond(
                          buffer.size.toLong <= rules.maxSvgSize.toBytes,
                          (),
                          ContentRejection.TooLarge(rules.maxSvgSize)
                        )
                        .map(_ => next.copy(buffer = buffer, format = Some(FileFormat.Svg)))
                    case other => Right(next.copy(buffer = Chunk.empty, format = Some(other)))
                  }

    private def bufferSvg(s: Scan, bytes: Array[Byte], rules: ContentRules): Either[ContentRejection, Scan] =
      val buffer = s.buffer ++ Chunk.from(bytes.clone())
      Either.cond(
        buffer.size.toLong <= rules.maxSvgSize.toBytes,
        s.copy(buffer = buffer),
        ContentRejection.TooLarge(rules.maxSvgSize)
      )

    def finish(s: Scan, rules: ContentRules): Either[ContentRejection, VerifiedContent] =
      val size = ByteSize.fromBytes(s.size)
      for
        _      <- Either.cond(s.size > 0, (), ContentRejection.Empty)
        format <- s.format.fold(detect(s.buffer, rules))(Right(_))
        _      <- rules.declaredSize.filter(_ != size).map(d => ContentRejection.SizeMismatch(d, size)).toLeft(())
        _      <-
          (if format == FileFormat.Svg then
             Either
               .cond(s.buffer.size.toLong <= rules.maxSvgSize.toBytes, (), ContentRejection.TooLarge(rules.maxSvgSize))
               .flatMap(_ => FileFormat.checkSvgSafety(s.buffer).left.map(ContentRejection.UnsafeContent(_)))
           else Right(()))
      yield VerifiedContent(format, size, s.sha.digest)

    private def detect(head: Chunk[Byte], rules: ContentRules): Either[ContentRejection, FileFormat] =
      FileFormat.sniff(head) match
        case Some(f) if rules.allowedFormats.contains(f) => Right(f)
        case other => Left(ContentRejection.UnsupportedFormat(other, rules.allowedFormats))
