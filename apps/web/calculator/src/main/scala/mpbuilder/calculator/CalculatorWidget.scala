package mpbuilder.calculator

import kyo.*
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.httpclient.{ApiBase, HttpClients}
import mpbuilder.ui.calculator.CalculatorBoot
import scala.scalajs.js
import scala.scalajs.js.annotation.{JSExport, JSExportTopLevel}

/** Production embeddable price calculator: prices live against the API over HTTP.
  *
  * {{{
  *   MPCalculator.mount("#calculator-root", {
  *     lang: "cs",                                  // "en" | "cs" (optional)
  *     currency: "CZK",                             // "CZK" | "EUR" (optional)
  *     category: "cat-business-cards",              // optional CategoryId
  *     orderEmail: "orders@printshop.example",      // optional
  *     apiBaseUrl: "https://shop.printshop.example" // optional — defaults to `window.__API_BASE_URL__`, then the page origin
  *   })
  * }}}
  */
@JSExportTopLevel("MPCalculator")
object CalculatorWidget:

  @JSExport
  def mount(selector: String, options: js.UndefOr[js.Dynamic] = js.undefined): Unit =
    val base = CalculatorBoot.stringOption(options, "apiBaseUrl").getOrElse(ApiBase.fromPage)
    CalculatorBoot.mount(selector, options, Sync.defer(HttpClients.storefront(base)))
