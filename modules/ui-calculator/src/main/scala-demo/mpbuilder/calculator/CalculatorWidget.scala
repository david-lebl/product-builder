package mpbuilder.calculator

import mpbuilder.sample.SampleShowcaseRuntime
import scala.scalajs.js
import scala.scalajs.js.annotation.{JSExport, JSExportTopLevel}

/** Static in-memory demo Embeddable Print Price Calculator Widget.
  *
  * Prices fully client-side against the bundled `SampleShowcaseRuntime`, with zero dependency on
  * `ui-http-client` or HTTP wire codecs. Used for GitHub Pages and `./scripts/dev.scala frontend`.
  */
@JSExportTopLevel("MPCalculator")
object CalculatorWidget:

  @JSExport
  def mount(selector: String, config: js.UndefOr[js.Dynamic] = js.undefined): Unit =
    CalculatorBoot.mount(
      selector = selector,
      config = config,
      bootClient = _ => SampleShowcaseRuntime.make().map(_.storefront),
    )
