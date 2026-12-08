package mpbuilder.platform
package blob

import kyo.*
import mpbuilder.shared.*

import java.nio.ByteBuffer
import java.nio.channels.{ReadableByteChannel, WritableByteChannel}

/** NIO channel ↔ [[ByteStream]] bridges shared by the JVM blob adapters. */
private[blob] object ByteChannels:

  val ReadChunkSize: Int = 64 * 1024

  /** Runs one blocking call, mapping its exceptions with `toError`. */
  def blocking[A](toError: Exception => BlobError)(thunk: => A)(using Frame): A < (Sync & Abort[BlobError]) =
    Sync.defer(Abort.catching[Exception](thunk)).mapAbort(toError)

  /** Best-effort cleanup for finalisers: never masks the outcome that triggered it. */
  def quietly(thunk: => Any)(using Frame): Unit < Sync =
    Abort.ignore[Exception](Sync.defer(Abort.catching[Exception](thunk)))

  /** A stream reading `open()`'s channel in [[ReadChunkSize]] spans. The channel is opened when the stream runs and
    * closed when it ends, fails or is interrupted — the stream owns it, no enclosing `Scope` needed.
    */
  def readStream(open: => ReadableByteChannel < (Sync & Abort[BlobError]), toError: Exception => BlobError)(using
      Frame
  ): ByteStream =
    Stream[Span[Byte], Async & Abort[BlobError]] {
      Sync.acquireReleaseWith(open)(ch => quietly(ch.close())) { ch =>
        Loop.foreach {
          blocking(toError)(readSpan(ch)).map {
            case Some(span) => Emit.valueWith(Chunk(span))(Loop.continue)
            case None       => Loop.done
          }
        }
      }
    }

  /** Writes every span of `body` to `ch` (which the caller owns); returns the number of bytes written. */
  def drainInto(body: ByteStream, ch: WritableByteChannel, toError: Exception => BlobError)(using
      Frame
  ): Long < (Async & Abort[BlobError]) =
    body.fold(0L)((written, span) => blocking(toError)(writeFully(ch, span)).map(written + _))

  /** Fills up to [[ReadChunkSize]] bytes; `None` at end of input. */
  private def readSpan(ch: ReadableByteChannel): Option[Span[Byte]] =
    val buf = ByteBuffer.allocate(ReadChunkSize)
    var eof = false
    while buf.hasRemaining && !eof do eof = ch.read(buf) < 0
    if buf.position() == 0 then None
    else
      Some(
        Span.fromUnsafe(if buf.hasRemaining then java.util.Arrays.copyOf(buf.array(), buf.position()) else buf.array())
      )

  private def writeFully(ch: WritableByteChannel, span: Span[Byte]): Int =
    val buf = ByteBuffer.wrap(span.toArrayUnsafe) // read-only use
    while buf.hasRemaining do
      val _ = ch.write(buf)
    span.size
