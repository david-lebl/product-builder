package mpbuilder.app
package memory

import cats.effect.{ExitCode, IO, IOApp, Resource}
import mpbuilder.app.http.HttpConfig
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*

/** Zero-DB in-memory Scala Native API server (`./mill apps.server.memory.nativeLink`).
  *
  * Runs the full Storefront + Backoffice BFF stack over the in-memory showcase runtime with `StubPdfRenderer`.
  */
object NativeMemoryMain extends IOApp:

  private def httpConfig: HttpConfig =
    val host = sys.env.get("HOST").map(_.trim).filter(_.nonEmpty).getOrElse("0.0.0.0")
    val port = sys.env.get("PORT").flatMap(_.trim.toIntOption).getOrElse(8080)
    val cors = sys.env.get("CORS_ORIGINS").map(_.trim).filter(_.nonEmpty).getOrElse("*")
    HttpConfig(host = host, port = port, corsOrigin = cors)

  def run(args: List[String]): IO[ExitCode] =
    val cfg = httpConfig
    val runtime: IO[AppRuntime] =
      SampleShowcaseRuntime.make().map { showcase =>
        AppRuntime(
          storefront = showcase.storefront,
          backoffice = showcase.backoffice,
          notifications = showcase.notifications,
          production = showcase.production,
          blobs = showcase.blobs,
          housekeeping = Housekeeping.standard(showcase.identity, showcase.artwork),
          storageLabel = "memory-native",
          readiness = () => Effects.unit[String]
        )
      }
    Log.info(s"Starting Scala Native in-memory server on ${cfg.host}:${cfg.port}") *>
      Resource.eval(runtime).flatMap(AppServer.run(_, cfg)).useForever
