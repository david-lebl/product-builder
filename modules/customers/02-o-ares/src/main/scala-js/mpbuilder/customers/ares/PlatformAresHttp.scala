package mpbuilder.customers.ares

import mpbuilder.customers.{CompanyLookupError, RegisteredCompany}

import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.FiniteDuration
import scala.scalajs.js

/** Browser transport on `window.fetch` (ARES allows any origin).
  *
  * JavaScript cannot block synchronously for `fetch`, so [[get]] reports `RegistryUnavailable`; browser callers (such
  * as `apps/web/demo`) should call [[lookupAsync]] instead.
  */
object PlatformAresHttp extends AresHttp:

  override def get(url: String, timeout: FiniteDuration): Either[CompanyLookupError, AresHttp.Response] =
    Left(CompanyLookupError.RegistryUnavailable("ARES lookup requires async fetch in browser"))

  /** Looks up a company by IČO asynchronously via `window.fetch`. Returns `None` on non-200 or undecodable answers. */
  def lookupAsync(ico: String, baseUrl: String = AresCompanyRegistry.DefaultBaseUrl)(using
      ExecutionContext
  ): Future[Option[RegisteredCompany]] =
    val url  = s"${baseUrl.stripSuffix("/")}/ekonomicke-subjekty/$ico"
    val init = js.Dynamic.literal(method = "GET", headers = js.Dictionary("Accept" -> "application/json"))
    js.Dynamic.global
      .fetch(url, init)
      .asInstanceOf[js.Promise[js.Dynamic]]
      .toFuture
      .flatMap { res =>
        if res.status.asInstanceOf[Int] == 200 then
          res.text().asInstanceOf[js.Promise[String]].toFuture.map(body => AresMapping.decode(body).toOption)
        else Future.successful(None)
      }
