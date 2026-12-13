package mpbuilder.customers.ares

import zio.*
import zio.http.{Client, Request, URL}

/** JVM transport on zio-http's client (non-2xx responses are returned, not raised). One process-wide client, opened
  * on first use in the global scope.
  */
private[ares] object PlatformAresHttp extends AresHttp:

  private lazy val client: Client =
    Unsafe.unsafe { implicit u =>
      Runtime.default.unsafe
        .run(Client.default.build.provideEnvironment(ZEnvironment(Scope.global)).map(_.get[Client]))
        .getOrThrowFiberFailure()
    }

  override def get(url: String): UIO[AresHttp.Response] =
    (for
      target   <- ZIO.fromEither(URL.decode(url))
      response <- client.batched(Request.get(target).addHeader("Accept", "application/json"))
      body     <- response.body.asString
    yield AresHttp.Response(response.status.code, body)).orDie
