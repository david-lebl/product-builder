package mpbuilder.calculator

import kyo.*
import mpbuilder.httpclient.StorefrontHttpClients
import org.scalajs.dom
import scala.scalajs.js
import scala.scalajs.js.annotation.{JSExport, JSExportTopLevel}

/** Production HTTP Embeddable Print Price Calculator Widget.
  *
  * Always prices over HTTP against `config.apiBaseUrl`, falling back to `window.__API_BASE_URL__`, and
  * finally `"/"` (same-origin reverse proxy), with zero dependency on `backend.sample`.
  *
  * Public JS API:
  * {{{
  *   MPCalculator.mount("#calculator-root", {
  *     lang: "cs",                                 // "en" | "cs" (optional)
  *     currency: "CZK",                            // "CZK" | "EUR" (optional)
  *     category: "cat-business-cards",             // optional CategoryId
  *     orderEmail: "orders@printshop.example",     // optional
  *     apiBaseUrl: "https://api.printshop.example" // optional (defaults to window.__API_BASE_URL__ or "/")
  *   })
  * }}}
  */
@JSExportTopLevel("MPCalculator")
object CalculatorWidget:

  private def apiBaseUrl(raw: js.UndefOr[js.Dynamic]): String =
    def clean(v: js.Dynamic): Option[String] =
      if js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    raw.toOption
      .flatMap(cfg => clean(cfg.selectDynamic("apiBaseUrl")))
      .orElse(clean(dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")))
      .getOrElse("/")

  @JSExport
  def mount(selector: String, config: js.UndefOr[js.Dynamic] = js.undefined): Unit =
    CalculatorBoot.mount(
      selector = selector,
      config = config,
      bootClient = raw => Sync.defer(StorefrontHttpClients.storefront(apiBaseUrl(raw))),
    )
