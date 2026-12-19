package mpbuilder.customers.ares

import mpbuilder.customers.CompanyLookupError
import sttp.client4.*
import sttp.model.Uri

import scala.concurrent.duration.FiniteDuration
import scala.util.control.NonFatal

/** JVM transport on sttp client4's synchronous backend (non-2xx responses are returned, not raised). One process-wide
  * backend, opened lazily on first use.
  */
private[ares] object PlatformAresHttp extends AresHttp:

  private lazy val backend: SyncBackend = DefaultSyncBackend()

  override def get(url: String, timeout: FiniteDuration): Either[CompanyLookupError, AresHttp.Response] =
    Uri.parse(url) match
      case Left(reason) =>
        Left(CompanyLookupError.RegistryUnavailable(s"invalid ARES URL '$url': $reason"))
      case Right(target) =>
        try
          val response = basicRequest
            .get(target)
            .header("Accept", "application/json")
            .readTimeout(timeout)
            .response(asStringAlways)
            .send(backend)
          Right(AresHttp.Response(response.code.code, response.body))
        catch
          case _: SttpClientException.TimeoutException =>
            Left(CompanyLookupError.RegistryUnavailable("ARES did not answer in time"))
          case NonFatal(e) =>
            Left(CompanyLookupError.RegistryUnavailable(Option(e.getMessage).filter(_.nonEmpty).getOrElse(e.toString)))
