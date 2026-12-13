package mpbuilder.customers.ares

import zio.*
import mpbuilder.customers.*
import mpbuilder.shared.*

/** A plain HTTP GET (platform-specific: zio-http's client on the JVM, `window.fetch` in the browser — ARES
  * answers with `Access-Control-Allow-Origin: *`, so the static demo can call it directly).
  * Transport failures surface as defects; the registry maps them to `RegistryUnavailable`.
  */
trait AresHttp:
  def get(url: String): UIO[AresHttp.Response]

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
    timeout: Duration = 5.seconds
) extends CompanyRegistry:

  private val root = baseUrl.stripSuffix("/")

  override def lookup(ico: Ico): IO[CompanyLookupError, RegisteredCompany] =
    http
      .get(s"$root/ekonomicke-subjekty/${ico.value}")
      .timeout(timeout)
      .exit
      .flatMap {
        case Exit.Success(Some(resp)) => interpret(ico, resp)
        case Exit.Success(None)       => ZIO.fail(CompanyLookupError.RegistryUnavailable("ARES did not answer in time"))
        case Exit.Failure(cause)      =>
          ZIO.fail(CompanyLookupError.RegistryUnavailable(Effects.describe(cause)(_.toString)))
      }

  private def interpret(ico: Ico, resp: AresHttp.Response): IO[CompanyLookupError, RegisteredCompany] =
    resp.status match
      case 200 =>
        AresMapping.decode(resp.body) match
          case Right(company) => ZIO.succeed(company)
          case Left(reason)   => ZIO.fail(CompanyLookupError.RegistryUnavailable(s"unexpected ARES response: $reason"))
      case 404   => ZIO.fail(CompanyLookupError.NotFound(ico.value))
      case 400   => ZIO.fail(CompanyLookupError.InvalidIdentifier(ico.value, "rejected by ARES"))
      case other =>
        ZIO.fail(CompanyLookupError.RegistryUnavailable(s"ARES answered HTTP $other"))

object AresCompanyRegistry:
  val DefaultBaseUrl = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"
