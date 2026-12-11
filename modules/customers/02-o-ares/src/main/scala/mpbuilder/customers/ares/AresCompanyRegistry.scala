package mpbuilder.customers.ares

import cats.data.EitherT
import cats.effect.IO
import scala.concurrent.duration.*
import mpbuilder.customers.*
import mpbuilder.shared.*

/** A plain HTTP GET (platform-specific: http4s' Ember client on the JVM, `window.fetch` in the browser — ARES
  * answers with `Access-Control-Allow-Origin: *`, so the static demo can call it directly).
  * Transport failures surface as failed `IO`s; the registry maps them to `RegistryUnavailable`.
  */
trait AresHttp:
  def get(url: String): IO[AresHttp.Response]

object AresHttp:
  final case class Response(status: Int, body: String)

  /** The platform's default transport (see `scala-jvm` / `scala-js`). */
  def default: AresHttp = PlatformAresHttp

/** [[CompanyRegistry]] backed by ARES, the Czech public register of economic subjects
  * (`GET /ekonomicke-subjekty-v-be/rest/ekonomicke-subjekty/{ico}`).
  */
final class AresCompanyRegistry(
    http: AresHttp = AresHttp.default,
    baseUrl: String = AresCompanyRegistry.DefaultBaseUrl,
    timeout: FiniteDuration = 5.seconds
) extends CompanyRegistry:

  private val root = baseUrl.stripSuffix("/")

  override def lookup(ico: Ico): EitherT[IO, CompanyLookupError, RegisteredCompany] =
    EitherT(http.get(s"$root/ekonomicke-subjekty/${ico.value}").timeout(timeout).attempt.map {
      case Right(resp)                                    => interpret(ico, resp)
      case Left(_: java.util.concurrent.TimeoutException) =>
        Left(CompanyLookupError.RegistryUnavailable("ARES did not answer in time"))
      case Left(ex) =>
        Left(CompanyLookupError.RegistryUnavailable(Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName)))
    })

  private def interpret(ico: Ico, resp: AresHttp.Response): Either[CompanyLookupError, RegisteredCompany] =
    resp.status match
      case 200 =>
        AresMapping
          .decode(resp.body)
          .left
          .map(reason => CompanyLookupError.RegistryUnavailable(s"unexpected ARES response: $reason"))
      case 404   => Left(CompanyLookupError.NotFound(ico.value))
      case 400   => Left(CompanyLookupError.InvalidIdentifier(ico.value, "rejected by ARES"))
      case other => Left(CompanyLookupError.RegistryUnavailable(s"ARES answered HTTP $other"))

object AresCompanyRegistry:
  val DefaultBaseUrl = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"
