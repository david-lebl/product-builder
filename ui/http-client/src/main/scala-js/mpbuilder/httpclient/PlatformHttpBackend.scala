package mpbuilder.httpclient

import cats.effect.IO
import sttp.client4.Backend
import sttp.client4.impl.cats.FetchCatsBackend

/** Browser sttp4 backend on `window.fetch`. */
private[httpclient] object PlatformHttpBackend:
  lazy val default: Backend[IO] = FetchCatsBackend[IO]()
