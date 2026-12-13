package mpbuilder.api
package server

import cats.effect.IO
import sttp.capabilities.fs2.Fs2Streams
import sttp.tapir.*

/** JVM/server-only Tapir streaming helpers shared by the BFF route modules (`02-i-http`). */
object ApiServer:

  /** Runs `f` over a streamed request `body` and, when it is refused, reads and drops what is left of the body (at
    * most `maxDiscarded` bytes — the most a well-behaved client sends, e.g. one upload part) before the refusal is
    * answered. Ember closes a connection whose request body was not read, so a client still sending the part would
    * otherwise never read the answer. Ember's body stream counts from zero again when it is run a second time, so
    * what is left is `Content-Length` minus what `f` consumed (without a length: up to `maxDiscarded`).
    */
  def consumingBody[E, A](
      body: mpbuilder.shared.ByteStream,
      contentLength: Option[Long],
      maxDiscarded: mpbuilder.shared.ByteSize
  )(f: mpbuilder.shared.ByteStream => IO[Either[E, A]]): IO[Either[E, A]] =
    IO.ref(0L).flatMap { consumed =>
      f(body.chunks.evalTap(c => consumed.update(_ + c.size)).unchunks).flatTap {
        case Right(_) => IO.unit
        case Left(_)  =>
          consumed.get.flatMap { n =>
            val left = contentLength.fold(maxDiscarded.toBytes)(_ - n).min(maxDiscarded.toBytes)
            if left > 0 then body.take(left).compile.drain.attempt.void else IO.unit
          }
      }
    }

  /** A raw octet-stream body: upload parts in, stored files out. */
  def octets = streamBinaryBody(Fs2Streams[IO])(CodecFormat.OctetStream())
