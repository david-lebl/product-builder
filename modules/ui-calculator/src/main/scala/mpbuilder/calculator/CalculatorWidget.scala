package mpbuilder.calculator

import kyo.*
import mpbuilder.browser.BrowserGlue
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.{CategoryId, Currency, Language}
import mpbuilder.ui.calculator.{CalculatorConfig, CalculatorView}
import mpbuilder.ui.i18n.Translations
import mpbuilder.ui.port.StorefrontClient
import mpbuilder.ui.theme.AppTheme
import scala.scalajs.js
import scala.scalajs.js.annotation.{JSExport, JSExportTopLevel}

/** Embeddable Standalone Print Price Calculator Widget.
  *
  * Preserves the public JS API:
  * {{{
  *   MPCalculator.mount("#calculator-root", {
  *     lang: "cs",          // "en" | "cs" (optional)
  *     currency: "CZK",     // "CZK" | "EUR" (optional)
  *     category: "cat-business-cards", // optional CategoryId
  *     orderEmail: "orders@printshop.example", // optional
  *     apiBaseUrl: "https://api.printshop.example" // optional — live pricing over HTTP
  *   })
  * }}}
  *
  * Without `apiBaseUrl` (and without a global `window.__API_BASE_URL__`) the widget prices
  * fully client-side with the bundled in-memory sample runtime.
  * {{{
  * }}}
  */
@JSExportTopLevel("MPCalculator")
object CalculatorWidget:

  private var stylesheetInjected: Boolean = false

  private def parseConfig(raw: js.UndefOr[js.Dynamic]): CalculatorConfig =
    raw.toOption match
      case None      => CalculatorConfig()
      case Some(cfg) =>
        def strField(name: String): Option[String] =
          val v = cfg.selectDynamic(name)
          if js.isUndefined(v) || v == null then None
          else Option(v.toString.trim).filter(_.nonEmpty)

        val lang = strField("lang").map(_.toLowerCase) match
          case Some("cs") => Language.Cs
          case Some("en") => Language.En
          case _          => Language.En

        val currency = strField("currency").map(_.toUpperCase) match
          case Some("EUR") => Currency.EUR
          case _           => Currency.CZK

        val category = strField("category").map(CategoryId.unsafe)
        val email    = strField("orderEmail")

        CalculatorConfig(
          initialLanguage = lang,
          initialCurrency = currency,
          initialCategoryId = category,
          orderEmail = email
        )

  /** `apiBaseUrl` mount option, falling back to a page-wide `window.__API_BASE_URL__`. */
  private def apiBaseUrl(raw: js.UndefOr[js.Dynamic]): Option[String] =
    val explicit = raw.toOption.flatMap { cfg =>
      val v = cfg.selectDynamic("apiBaseUrl")
      if js.isUndefined(v) || v == null then None else Some(v.toString)
    }
    BrowserGlue.apiBaseUrl(explicit)

  private def bootClient(raw: js.UndefOr[js.Dynamic]): StorefrontClient < Async =
    apiBaseUrl(raw) match
      case Some(base) => Sync.defer(mpbuilder.httpclient.HttpClients.storefront(base))
      case None       => bootSampleClient

  private def bootSampleClient: StorefrontClient < Async =
    SampleShowcaseRuntime.make().map(rt => StorefrontClient.fromFacade(rt.storefront, rt.otpInbox.codeFor))

  @JSExport
  def mount(selector: String, config: js.UndefOr[js.Dynamic] = js.undefined): Unit =
    val parsed = parseConfig(config)

    val program: Unit < Async =
      Scope.run {
        for
          client  <- bootClient(config)
          appI18n <- Translations.init(parsed.initialLanguage)
          _       <- {
            if !stylesheetInjected then
              Sync.defer { stylesheetInjected = true }.andThen(UI.runStylesheet(AppTheme.calculatorStylesheet))
            else Kyo.unit
          }
          _ <- I18n.let(appI18n.handle) {
            for
              ui <- CalculatorView.render(
                client = client,
                i18n = appI18n,
                config = parsed,
                onCopyText = BrowserGlue.copyToClipboardEffect,
                onOpenMailto = BrowserGlue.openMailto
              )
              _ <- UI.runMount(ui, selector)
              _ <- Async.never
            yield ()
          }
        yield ()
      }

    import kyo.AllowUnsafe.embrace.danger
    val _ = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(program))
