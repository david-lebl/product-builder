package mpbuilder.ui.calculator

import kyo.*
import mpbuilder.ui.shared.Cats
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.identity.SessionToken
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme
import kyo.test.*

class CalculatorUiSpec extends Test[Any]:

  private def withClient[A](f: StorefrontFacade => A < (Abort[Any] & Async & Scope)): A < (Abort[Any] & Async & Scope) =
    Cats.get(SampleShowcaseRuntime.make()).map(rt => f(rt.storefront))

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): String < Async =
    I18n.let(i18n.handle) {
      UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse(""))
    }

  "Kyo UI Calculator Spec" - {
    "Widget stylesheet emits responsive tablet (960px) and mobile (640px) media queries and the calculator card" in {
      val calcCss = CalculatorTheme.widgetStylesheet.render
      assert(calcCss.contains("@media (max-width: 960px)"))
      assert(calcCss.contains("@media (max-width: 640px)"))
      assert(calcCss.contains(".mp-calc-root"))
      assert(!calcCss.contains(KitTheme.bodyStylesheet.render.trim)) // embeds never reset the host page
    }

    "Standalone CalculatorView renders EN/CS with disclaimer and formats email quote summary" in {
      withClient { client =>
        for
          appI18n <- CalculatorTranslations.init(Language.En)
          calcUi  <- I18n.let(appI18n.handle)(
            CalculatorView.render(
              client = client,
              i18n = appI18n,
              config = CalculatorConfig(initialLanguage = Language.En, initialCurrency = Currency.CZK)
            )
          )
          enHtml  <- renderHtml(calcUi, appI18n)
          _       <- appI18n.setLanguage(Language.Cs)
          csHtml  <- renderHtml(calcUi, appI18n)
          catalog <- Cats.get(client.getCatalog)
          cat   = catalog.categories.values.head
          draft = ConfiguratorController.initialDraftForCategory(cat, catalog)
          curRef <- Signal.initRef(Currency.CZK)
          noTok  <- Signal.initRef[Option[SessionToken]](None)
          ctrl   <- I18n.let(appI18n.handle)(
            ConfiguratorController.init(client, catalog, appI18n, curRef, noTok, Some(cat.id))
          )
          _       <- ctrl.settled
          qStatus <- ctrl.quoteStatus.get
          summary = qStatus match
            case QuoteStatus.Ready(res) =>
              CalculatorView.formatEmailSummary(catalog, draft, res, Currency.CZK, Language.En)
            case _ => ""
        yield {
          assert(enHtml.contains("mp-calc-root"))
          assert(enHtml.contains("Print Price Calculator"))
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(csHtml.contains("Online kalkulačka tisku"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
          assert(summary.contains(cat.name(Language.En)))
          assert(summary.contains("CZK"))
        }
      }
    }
  }
