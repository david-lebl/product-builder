package mpbuilder.platform
package blob

import cats.data.EitherT
import cats.effect.IO
import cats.syntax.all.*
import fs2.{Chunk, Stream}
import mpbuilder.shared.*

import java.nio.ByteBuffer
import java.nio.channels.{ReadableByteChannel, WritableByteChannel}

/** NIO channel ↔ [[ByteStream]] bridges shared by the JVM blob adapters. */
private[blob] object ByteChannels:

  val ReadChunkSize: Int = 64 * 1024

  /** Runs one blocking call, mapping its exceptions with `toError`. */
  def blocking[A](toError: Exception => BlobError)(thunk: => A): EitherT[IO, BlobError, A] =
    EitherT(IO.blocking(thunk).attempt.flatMap {
      case Right(a)           => IO.pure(Right(a))
      case Left(e: Exception) => IO.pure(Left(toError(e)))
      case Left(other)        => IO.raiseError(other)
    })

  /** Best-effort cleanup for finalisers: never masks the outcome that triggered it. */
  def quietly(thunk: => Any): IO[Unit] = IO.blocking(thunk).attempt.void

  /** A typed failure re-raised inside a stream (as a [[BlobStreamError]]). */
  def orRaise[A](result: Either[BlobError, A]): IO[A] =
    result.fold(BlobStorage.raiseIO, IO.pure)

  /** Acquires a resource, uses it and releases it on every exit path (success, typed failure, defect,
    * cancellation); a failed acquisition is returned as is.
    */
  def bracket[R, A](acquire: EitherT[IO, BlobError, R])(release: R => IO[Unit])(
      use: R => EitherT[IO, BlobError, A]
  ): EitherT[IO, BlobError, A] =
    EitherT(acquire.value.bracket {
      case Right(r) => use(r).value
      case Left(e)  => IO.pure(Left(e))
    } {
      case Right(r) => release(r)
      case Left(_)  => IO.unit
    })

  /** A stream reading `open()`'s channel in [[ReadChunkSize]] chunks. The channel is opened when the stream runs and
    * closed when it ends, fails or is interrupted — the stream owns it, no enclosing resource scope needed.
    */
  def readStream(open: => EitherT[IO, BlobError, ReadableByteChannel], toError: Exception => BlobError): ByteStream =
    Stream
      .bracket(open.value.flatMap(orRaise))(ch => quietly(ch.close()))
      .flatMap { ch =>
        Stream
          .repeatEval(blocking(toError)(readChunk(ch)).value.flatMap(orRaise))
          .unNoneTerminate
          .flatMap(Stream.chunk)
      }

  /** Writes every chunk of `body` to `ch` (which the caller owns); returns the number of bytes written. A failure of
    * `body` itself (e.g. a [[ContentIngest]] rejection) is returned as the typed error it carries.
    */
  def drainInto(
      body: ByteStream,
      ch: WritableByteChannel,
      toError: Exception => BlobError
  ): EitherT[IO, BlobError, Long] =
    BlobStorage.attempt(
      body.chunks
        .evalMap(chunk => blocking(toError)(writeFully(ch, chunk)).value.flatMap(orRaise))
        .compile
        .fold(0L)(_ + _)
    )

  /** Fills up to [[ReadChunkSize]] bytes; `None` at end of input. */
  private def readChunk(ch: ReadableByteChannel): Option[Chunk[Byte]] =
    val buf = ByteBuffer.allocate(ReadChunkSize)
    var eof = false
    while buf.hasRemaining && !eof do eof = ch.read(buf) < 0
    if buf.position() == 0 then None
    else
      Some(Chunk.array(if buf.hasRemaining then java.util.Arrays.copyOf(buf.array(), buf.position()) else buf.array()))

  private def writeFully(ch: WritableByteChannel, chunk: Chunk[Byte]): Long =
    val buf = chunk.toByteBuffer
    while buf.hasRemaining do
      val _ = ch.write(buf)
    chunk.size.toLong
