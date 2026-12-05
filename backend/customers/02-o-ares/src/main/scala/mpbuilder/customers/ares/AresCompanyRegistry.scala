package mpbuilder.customers.ares

import kyo.*
import mpbuilder.customers.*
import mpbuilder.shared.*

/** A plain HTTP GET (platform-specific: kyo-http's client on the JVM, `window.fetch` in the browser — ARES
  * answers with `Access-Control-Allow-Origin: *`, so the static demo can call it directly).
  * Transport failures may surface as panics; the registry maps them to `RegistryUnavailable`.
  */
trait AresHttp:
  def get(url: String)(using Frame): AresHttp.Response < Async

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
    timeout: Duration = 5.seconds,
) extends CompanyRegistry:

  private val root = baseUrl.stripSuffix("/")

  override def lookup(ico: Ico): RegisteredCompany < (Async & Abort[CompanyLookupError]) =
    val call = Abort.run[Timeout](Async.timeout(timeout)(http.get(s"$root/ekonomicke-subjekty/${ico.value}")))
    Abort.run[CompanyLookupError](call).map {
      case Result.Success(Result.Success(resp)) => interpret(ico, resp)
      case Result.Success(_)                    => Abort.fail(CompanyLookupError.RegistryUnavailable("ARES did not answer in time"))
      case Result.Failure(err)                  => Abort.fail(err)
      case Result.Panic(ex) =>
        Abort.fail(CompanyLookupError.RegistryUnavailable(Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName)))
    }

  private def interpret(ico: Ico, resp: AresHttp.Response): RegisteredCompany < Abort[CompanyLookupError] =
    resp.status match
      case 200 =>
        AresMapping.decode(resp.body) match
          case Right(company) => company
          case Left(reason)   => Abort.fail(CompanyLookupError.RegistryUnavailable(s"unexpected ARES response: $reason"))
      case 404 => Abort.fail(CompanyLookupError.NotFound(ico.value))
      case 400 => Abort.fail(CompanyLookupError.InvalidIdentifier(ico.value, "rejected by ARES"))
      case other =>
        Abort.fail(CompanyLookupError.RegistryUnavailable(s"ARES answered HTTP $other"))

object AresCompanyRegistry:
  val DefaultBaseUrl = "https://ares.gov.cz/ekonomicke-subjekty-v-be/rest"
