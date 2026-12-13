package mpbuilder.platform
package blob

import mpbuilder.shared.*
import zio.*
import zio.stream.ZStream

import java.nio.ByteBuffer
import java.nio.channels.{ReadableByteChannel, WritableByteChannel}

/** NIO channel ↔ [[ByteStream]] bridges shared by the JVM blob adapters. */
private[blob] object ByteChannels:

  val ReadChunkSize: Int = 64 * 1024

  /** Runs one blocking call, mapping its exceptions with `toError`. */
  def blocking[A](toError: Exception => BlobError)(thunk: => A): IO[BlobError, A] =
    ZIO.attemptBlocking(thunk).refineOrDie { case e: Exception => toError(e) }

  /** Best-effort cleanup for finalisers: never masks the outcome that triggered it. */
  def quietly(thunk: => Any): UIO[Unit] =
    ZIO.attemptBlocking(thunk).ignore

  /** A stream reading `open()`'s channel in [[ReadChunkSize]] chunks. The channel is opened when the stream runs and
    * closed when it ends, fails or is interrupted — the stream owns it, no enclosing `Scope` needed.
    */
  def readStream(open: => IO[BlobError, ReadableByteChannel], toError: Exception => BlobError): ByteStream =
    ZStream
      .acquireReleaseWith(open)(ch => quietly(ch.close()))
      .flatMap(ch =>
        ZStream.repeatZIOChunkOption(blocking(toError)(readChunk(ch)).asSomeError.flatMap {
          case Some(chunk) => ZIO.succeed(chunk)
          case None        => ZIO.fail(None)
        })
      )

  /** Writes every chunk of `body` to `ch` (which the caller owns); returns the number of bytes written. */
  def drainInto(body: ByteStream, ch: WritableByteChannel, toError: Exception => BlobError): IO[BlobError, Long] =
    body.chunks.runFoldZIO(0L)((written, chunk) => blocking(toError)(writeFully(ch, chunk)).map(written + _))

  /** Fills up to [[ReadChunkSize]] bytes; `None` at end of input. */
  private def readChunk(ch: ReadableByteChannel): Option[Chunk[Byte]] =
    val buf = ByteBuffer.allocate(ReadChunkSize)
    var eof = false
    while buf.hasRemaining && !eof do eof = ch.read(buf) < 0
    if buf.position() == 0 then None
    else
      Some(
        Chunk.fromArray(if buf.hasRemaining then java.util.Arrays.copyOf(buf.array(), buf.position()) else buf.array())
      )

  private def writeFully(ch: WritableByteChannel, chunk: Chunk[Byte]): Int =
    val buf = ByteBuffer.wrap(chunk.toArray)
    while buf.hasRemaining do
      val _ = ch.write(buf)
    chunk.size
