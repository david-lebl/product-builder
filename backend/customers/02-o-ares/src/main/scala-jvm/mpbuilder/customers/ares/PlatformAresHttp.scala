package mpbuilder.customers.ares

import kyo.*

/** JVM transport on kyo-http's client (non-2xx responses are returned, not raised). */
private[ares] object PlatformAresHttp extends AresHttp:
  override def get(url: String)(using Frame): AresHttp.Response < Async =
    HttpClient
      .getTextResponse(url, Seq("Accept" -> "application/json"), failOnError = false)
      .map(r => AresHttp.Response(r.status.code, r.fields.body))
      .orPanic
