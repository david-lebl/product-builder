package mpbuilder.customers.ares

import kyo.*
import mpbuilder.customers.CompanyRegistry

/** JVM live ARES adapter built on `kyo.HttpClient` (no API token required). */
object PlatformAresRegistry:

  def live(baseUrl: String = AresCompanyRegistry.DefaultBaseUrl)(using Frame): CompanyRegistry =
    val get: AresCompanyRegistry.HttpGet = url =>
      Abort
        .run[Throwable](
          Abort.catching[Throwable](
            HttpClient.getTextResponse(
              url,
              headers = Seq("Accept" -> "application/json"),
              failOnError = false,
            )
          )
        )
        .map {
          case Result.Success(resp) => (resp.status.code, resp.fields.body)
          case Result.Failure(ex)   => Abort.fail(Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName))
          case Result.Panic(ex)     => Abort.fail(Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName))
        }
    AresCompanyRegistry.make(get, baseUrl)
