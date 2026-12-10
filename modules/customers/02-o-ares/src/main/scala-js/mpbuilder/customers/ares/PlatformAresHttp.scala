package mpbuilder.customers.ares

import zio.*

import scala.scalajs.js

/** Browser transport on `window.fetch` (ARES allows any origin). */
private[ares] object PlatformAresHttp extends AresHttp:
  override def get(url: String): UIO[AresHttp.Response] =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary("Accept" -> "application/json"))
    ZIO.fromFuture { implicit ec =>
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        res
          .text()
          .asInstanceOf[js.Promise[String]]
          .toFuture
          .map(text => AresHttp.Response(res.status.asInstanceOf[Int], text))
      }
    }.orDie
