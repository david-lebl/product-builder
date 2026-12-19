package mpbuilder.calculator

import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.ui.calculator.CalculatorBoot
import mpbuilder.ui.files.StorefrontClient
import scala.concurrent.Future
import scala.scalajs.js
import scala.scalajs.js.annotation.{JSExport, JSExportTopLevel}

/** Static-demo price calculator (GitHub Pages `/calculator/`): prices fully client-side against the bundled
  * in-memory showcase runtime. Same JS API as the production widget, minus `apiBaseUrl`:
  * {{{
  *   MPCalculator.mount("#calculator-root", { lang: "cs", currency: "CZK", category: "cat-business-cards", orderEmail: "…" })
  * }}}
  */
@JSExportTopLevel("MPCalculator")
object DemoCalculatorWidget:

  @JSExport
  def mount(selector: String, options: js.UndefOr[js.Dynamic] = js.undefined): Unit =
    CalculatorBoot.mount(selector, options, Future.successful(StorefrontClient.fromSync(SampleShowcaseRuntime.make().storefront)))
