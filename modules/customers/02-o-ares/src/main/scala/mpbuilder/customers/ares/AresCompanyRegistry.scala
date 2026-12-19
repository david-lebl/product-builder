package mpbuilder.customers.ares

import mpbuilder.customers.*
import mpbuilder.shared.*

import scala.concurrent.duration.*
import scala.util.control.NonFatal

/** A plain synchronous HTTP GET (platform-specific: sttp client4 sync backend on the JVM; stubbed as unavailable in
  * Scala.js, where browser callers use `PlatformAresHttp.lookupAsync` over `window.fetch`).
  * Transport failures return `Left(CompanyLookupError.RegistryUnavailable(_))`; unexpected non-fatal exceptions thrown
  * by custom test transports are also mapped to `RegistryUnavailable` by [[AresCompanyRegistry]].
  */
trait AresHttp:
  def get(url: String, timeout: FiniteDuration): Either[CompanyLookupError, AresHttp.Response]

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

  override def lookup(ico: Ico): Either[CompanyLookupError, RegisteredCompany] =
    val fetched =
      try http.get(s"$root/ekonomicke-subjekty/${ico.value}", timeout)
      catch
        case NonFatal(e) =>
          Left(CompanyLookupError.RegistryUnavailable(Option(e.getMessage).filter(_.nonEmpty).getOrElse(e.toString)))
    fetched.flatMap(interpret(ico, _))

  private def interpret(ico: Ico, resp: AresHttp.Response): Either[CompanyLookupError, RegisteredCompany] =
    resp.status match
      case 200 =>
        AresMapping.decode(resp.body) match
          case Right(company) => Right(company)
          case Left(reason)   => Left(CompanyLookupError.RegistryUnavailable(s"unexpected ARES response: $reason"))
      case 404   => Left(CompanyLookupError.NotFound(ico.value))
      case 400   => Left(CompanyLookupError.InvalidIdentifier(ico.value, "rejected by ARES"))
      case other =>
        Left(CompanyLookupError.RegistryUnavailable(s"ARES answered HTTP $other"))

object AresCompanyRegistry:
  val DefaultBaseUrl = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"
