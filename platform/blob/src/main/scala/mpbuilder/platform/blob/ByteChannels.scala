package mpbuilder.platform
package blob

import mpbuilder.shared.*
import ox.flow.Flow

import java.io.{IOException, InputStream}
import java.nio.ByteBuffer
import java.nio.channels.{ReadableByteChannel, WritableByteChannel}
import scala.util.control.NonFatal

/** NIO channel / `InputStream` / Ox `Flow` ↔ [[ByteStream]] bridges for JVM blob adapters and HTTP streaming. */
object ByteChannels:

  val ReadChunkSize: Int = 64 * 1024

  def defaultError(e: Exception): BlobError =
    BlobError.StorageFailure(Option(e.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(e.getClass.getSimpleName))

  /** Runs one blocking call directly on the current (virtual) thread, mapping non-fatal exceptions with `toError`. */
  def blocking[A](toError: Exception => BlobError)(thunk: => A): Either[BlobError, A] =
    try Right(thunk)
    catch case e: Exception if NonFatal(e) => Left(toError(e))

  /** Best-effort cleanup for finalisers: never masks the outcome that triggered it. */
  def quietly(thunk: => Any): Unit =
    try { val _ = thunk }
    catch case NonFatal(_) => ()

  /** A stream reading `open()`'s channel in [[ReadChunkSize]] chunks. The channel is opened when the stream runs and
    * closed when it ends or fails.
    */
  def readStream(
      open: => Either[BlobError, ReadableByteChannel],
      toError: Exception => BlobError = defaultError
  ): ByteStream =
    new ByteStream(() =>
      open.map { ch =>
        new ByteStream.Reader:
          override def next(): Either[BlobError, Option[Array[Byte]]] =
            blocking(toError)(readChunk(ch))
          override def close(): Unit =
            quietly(ch.close())
      }
    )

  /** A stream reading `open()`'s `InputStream` in [[ReadChunkSize]] chunks and closing it when finished or failed. */
  def fromInputStream(
      open: => InputStream,
      toError: Exception => BlobError = defaultError
  ): ByteStream =
    new ByteStream(() =>
      blocking(toError)(open).map { in =>
        new ByteStream.Reader:
          override def next(): Either[BlobError, Option[Array[Byte]]] =
            blocking(toError)(readStreamChunk(in))
          override def close(): Unit =
            quietly(in.close())
      }
    )

  /** Exposes `body` as a lazily opened `InputStream`. Any [[BlobError]] is surfaced as an `IOException`, and the
    * underlying reader is closed on EOF, failure, or `close()`.
    */
  def toInputStream(body: ByteStream): InputStream =
    new InputStream:
      private var reader: ByteStream.Reader = null
      private var current: Array[Byte]      = null
      private var pos: Int                  = 0
      private var closed: Boolean           = false
      private var eof: Boolean              = false

      private def ensureChunk(): Boolean =
        if current != null && pos < current.length then true
        else if eof || closed then false
        else
          if reader == null then
            body.open() match
              case Left(err) =>
                closed = true
                throw new IOException(err.message)
              case Right(r) =>
                reader = r
          @scala.annotation.tailrec
          def pull(): Boolean =
            reader.next() match
              case Left(err) =>
                close()
                throw new IOException(err.message)
              case Right(None) =>
                eof = true
                close()
                false
              case Right(Some(buf)) if buf.isEmpty =>
                pull()
              case Right(Some(buf)) =>
                current = buf
                pos = 0
                true
          pull()

      override def read(): Int =
        if !ensureChunk() then -1
        else
          val b = current(pos) & 0xff
          pos += 1
          b

      override def read(b: Array[Byte], off: Int, len: Int): Int =
        val _ = java.util.Objects.checkFromIndexSize(off, len, b.length)
        if len == 0 then 0
        else if !ensureChunk() then -1
        else
          val n = math.min(len, current.length - pos)
          System.arraycopy(current, pos, b, off, n)
          pos += n
          n

      override def close(): Unit =
        if !closed then
          closed = true
          current = null
          if reader != null then
            val r = reader
            reader = null
            quietly(r.close())

  /** Exposes `body` as an Ox `Flow` of byte-array chunks for HTTP download streaming. */
  def toOxFlow(body: ByteStream): Flow[Array[Byte]] =
    Flow.fromInputStream(toInputStream(body), ReadChunkSize).map(_.toArray)

  /** Writes every chunk of `body` to `ch` (which the caller owns); returns the number of bytes written. */
  def drainInto(body: ByteStream, ch: WritableByteChannel, toError: Exception => BlobError): Either[BlobError, Long] =
    body.fold(0L)((written, chunk) => blocking(toError)(writeFully(ch, chunk)).map(written + _))

  /** Fills up to [[ReadChunkSize]] bytes; `None` at end of input. */
  private def readChunk(ch: ReadableByteChannel): Option[Array[Byte]] =
    val buf = ByteBuffer.allocate(ReadChunkSize)
    var eof = false
    while buf.hasRemaining && !eof do eof = ch.read(buf) < 0
    if buf.position() == 0 then None
    else Some(if buf.hasRemaining then java.util.Arrays.copyOf(buf.array(), buf.position()) else buf.array())

  private def readStreamChunk(in: InputStream): Option[Array[Byte]] =
    val buf    = new Array[Byte](ReadChunkSize)
    var offset = 0
    var eof    = false
    while offset < buf.length && !eof do
      val n = in.read(buf, offset, buf.length - offset)
      if n < 0 then eof = true
      else offset += n
    if offset == 0 then None
    else if offset < buf.length then Some(java.util.Arrays.copyOf(buf, offset))
    else Some(buf)

  private def writeFully(ch: WritableByteChannel, chunk: Array[Byte]): Int =
    val buf = ByteBuffer.wrap(chunk)
    while buf.hasRemaining do
      val _ = ch.write(buf)
    chunk.length
