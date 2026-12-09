package mpbuilder.customers.ares

import kyo.*

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

/** Browser transport on `window.fetch` (ARES allows any origin). */
private[ares] object PlatformAresHttp extends AresHttp:
  override def get(url: String)(using Frame): AresHttp.Response < Async =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary("Accept" -> "application/json"))
    Async.fromFuture {
      js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]].toFuture.flatMap { res =>
        res
          .text()
          .asInstanceOf[js.Promise[String]]
          .toFuture
          .map(text => AresHttp.Response(res.status.asInstanceOf[Int], text))
      }
    }
