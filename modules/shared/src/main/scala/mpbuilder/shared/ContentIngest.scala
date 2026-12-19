package mpbuilder.shared

import java.io.ByteArrayOutputStream

/** What an uploaded byte stream must satisfy to be accepted. */
final case class ContentRules(
    allowedFormats: Set[FileFormat],
    maxSize: ByteSize,
    declaredSize: Option[ByteSize] = None,
    maxSvgSize: ByteSize = ContentRules.DefaultMaxSvgSize
):
  def limit: ByteSize = declaredSize.fold(maxSize)(_.min(maxSize))

object ContentRules:
  val DefaultMaxSvgSize: ByteSize = 5.mib

final case class VerifiedContent(format: FileFormat, size: ByteSize, sha256: Sha256Digest)

/** Adapter-independent upload verification, applied once around any byte stream on its way into any sink.
  *
  * Rejections abort the stream itself (`BlobError.Rejected`) before the end of the stream so an atomic sink never
  * commits refused bytes.
  */
object ContentIngest:

  def verify[A](body: ByteStream, rules: ContentRules)(
      sink: ByteStream => Either[BlobError, A]
  ): Either[BlobError, (A, VerifiedContent)] =
    either {
      Effects.failWhen(rules.declaredSize.exists(_.toBytes > rules.maxSize.toBytes))(
        BlobError.Rejected(ContentRejection.TooLarge(rules.maxSize))
      )
      var progress = Scan.initial
      var verdict  = Option.empty[VerifiedContent]
      val checked  = new ByteStream(() =>
        body.open().map { inner =>
          new ByteStream.Reader:
            private var finished = false
            override def next(): Either[BlobError, Option[Array[Byte]]] =
              if finished then Right(None)
              else
                inner.next() match
                  case Left(err)        => Left(err)
                  case Right(Some(buf)) =>
                    Scan.feed(progress, buf, rules) match
                      case Right(nextState) =>
                        progress = nextState
                        Right(Some(buf))
                      case Left(reason) => Left(BlobError.Rejected(reason))
                  case Right(None) =>
                    finished = true
                    Scan.finish(progress, rules) match
                      case Right(content) =>
                        verdict = Some(content)
                        Right(None)
                      case Left(reason) => Left(BlobError.Rejected(reason))

            override def close(): Unit = inner.close()
        }
      )
      val result  = sink(checked).ok
      val content = verdict.orFail(BlobError.StorageFailure("the storage sink did not consume the whole upload"))
      (result, content)
    }

  def inspect(body: ByteStream, rules: ContentRules): Either[BlobError, VerifiedContent] =
    verify(body, rules)(_.drain).map(_._2)

  def exactly(body: ByteStream, size: ByteSize): ByteStream =
    def mismatch(received: Long) = BlobError.Rejected(ContentRejection.SizeMismatch(size, ByteSize.fromBytes(received)))
    new ByteStream(() =>
      body.open().map { inner =>
        new ByteStream.Reader:
          private var received = 0L
          private var finished = false
          override def next(): Either[BlobError, Option[Array[Byte]]] =
            if finished then Right(None)
            else
              inner.next() match
                case Left(err)        => Left(err)
                case Right(Some(buf)) =>
                  received += buf.length
                  if received > size.toBytes then Left(mismatch(received))
                  else Right(Some(buf))
                case Right(None) =>
                  finished = true
                  if received != size.toBytes then Left(mismatch(received))
                  else Right(None)

          override def close(): Unit = inner.close()
      }
    )

  private final case class Scan(size: Long, sha: Sha256.State, buffer: ByteArrayOutputStream, format: Option[FileFormat])

  private object Scan:
    def initial: Scan = Scan(0L, Sha256.empty, new ByteArrayOutputStream(), None)

    def feed(s: Scan, bytes: Array[Byte], rules: ContentRules): Either[ContentRejection, Scan] =
      if bytes.isEmpty then Right(s)
      else
        val size = s.size + bytes.length
        rules.declaredSize.filter(d => size > d.toBytes) match
          case Some(declared)                       => Left(ContentRejection.SizeMismatch(declared, ByteSize.fromBytes(size)))
          case None if size > rules.maxSize.toBytes => Left(ContentRejection.TooLarge(rules.maxSize))
          case None                                 =>
            val next = s.copy(size = size, sha = s.sha.update(bytes))
            s.format match
              case Some(FileFormat.Svg) => bufferSvg(next, bytes, rules)
              case Some(_)              => Right(next)
              case None                 =>
                s.buffer.write(bytes)
                if s.buffer.size() < FileFormat.SniffBytes then Right(next)
                else
                  detect(s.buffer.toByteArray, rules).flatMap {
                    case FileFormat.Svg =>
                      Either
                        .cond(
                          s.buffer.size().toLong <= rules.maxSvgSize.toBytes,
                          (),
                          ContentRejection.TooLarge(rules.maxSvgSize)
                        )
                        .map(_ => next.copy(format = Some(FileFormat.Svg)))
                    case other =>
                      s.buffer.reset()
                      Right(next.copy(format = Some(other)))
                  }

    private def bufferSvg(s: Scan, bytes: Array[Byte], rules: ContentRules): Either[ContentRejection, Scan] =
      s.buffer.write(bytes)
      Either.cond(
        s.buffer.size().toLong <= rules.maxSvgSize.toBytes,
        s,
        ContentRejection.TooLarge(rules.maxSvgSize)
      )

    def finish(s: Scan, rules: ContentRules): Either[ContentRejection, VerifiedContent] =
      val size = ByteSize.fromBytes(s.size)
      for
        _      <- Either.cond(s.size > 0, (), ContentRejection.Empty)
        format <- s.format.fold(detect(s.buffer.toByteArray, rules))(Right(_))
        _      <- rules.declaredSize.filter(_ != size).map(d => ContentRejection.SizeMismatch(d, size)).toLeft(())
        _      <-
          if format == FileFormat.Svg then
            val svgBytes = s.buffer.toByteArray
            Either
              .cond(svgBytes.length.toLong <= rules.maxSvgSize.toBytes, (), ContentRejection.TooLarge(rules.maxSvgSize))
              .flatMap(_ => FileFormat.checkSvgSafety(svgBytes).left.map(ContentRejection.UnsafeContent(_)))
          else Right(())
      yield VerifiedContent(format, size, s.sha.digest)

    private def detect(head: Array[Byte], rules: ContentRules): Either[ContentRejection, FileFormat] =
      FileFormat.sniff(head) match
        case Some(f) if rules.allowedFormats.contains(f) => Right(f)
        case other => Left(ContentRejection.UnsupportedFormat(other, rules.allowedFormats))
