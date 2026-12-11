package mpbuilder.customers.ares

import cats.effect.IO

import scala.scalajs.js

/** Browser transport on `window.fetch` (ARES allows any origin). */
private[ares] object PlatformAresHttp extends AresHttp:
  override def get(url: String): IO[AresHttp.Response] =
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary("Accept" -> "application/json"))
    IO.fromPromise(IO(js.Dynamic.global.fetch(url, init).asInstanceOf[js.Promise[js.Dynamic]])).flatMap { res =>
      IO.fromPromise(IO(res.text().asInstanceOf[js.Promise[String]]))
        .map(text => AresHttp.Response(res.status.asInstanceOf[Int], text))
    }
