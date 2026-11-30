package mpbuilder.customers.ares

import kyo.*
import mpbuilder.customers.CompanyRegistry

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

/** Browser live ARES adapter built on `window.fetch` (ARES allows CORS `*` and requires no token). */
object PlatformAresRegistry:

  def live(baseUrl: String = AresCompanyRegistry.DefaultBaseUrl)(using Frame): CompanyRegistry =
    val get: AresCompanyRegistry.HttpGet = url =>
      val init = js.Dynamic.literal(
        method = "GET",
        headers = js.Dictionary("Accept" -> "application/json"),
      )
      val future =
        js.Dynamic.global
          .fetch(url, init)
          .asInstanceOf[js.Promise[js.Dynamic]]
          .toFuture
          .flatMap { res =>
            res
              .text()
              .asInstanceOf[js.Promise[String]]
              .toFuture
              .map(text => Right((res.status.asInstanceOf[Int], text)): Either[String, (Int, String)])
          }
          .recover { case ex: Throwable =>
            Left(Option(ex.getMessage).getOrElse("Network error"))
          }
      Async.fromFuture(future).map {
        case Right(res) => res
        case Left(err)  => Abort.fail(err)
      }
    AresCompanyRegistry.make(get, baseUrl)
