package mpbuilder.ui.calculator

import mpbuilder.identity.SessionToken
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.configurator.*
import mpbuilder.ui.files.StorefrontClient
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.testkit.Dom
import mpbuilder.testkit.OxSpec

import scala.concurrent.ExecutionContext.Implicits.global

class CalculatorUiSpec extends OxSpec:

  private def makeClient(): StorefrontClient =
    StorefrontClient.fromSync(SampleShowcaseRuntime.make().storefront)

  "Laminar UI Calculator Spec" - {
    "Widget stylesheet emits responsive tablet (960px) and mobile (640px) media queries and the calculator card" in {
      val calcCss = CalculatorTheme.widgetCss
      assert(calcCss.contains("@media (max-width: 960px)"))
      assert(calcCss.contains("@media (max-width: 640px)"))
      assert(calcCss.contains(".mp-calc-root"))
      assert(!calcCss.contains(KitTheme.bodyCss.trim)) // embeds never reset the host page
    }

    "Standalone CalculatorView renders EN/CS with disclaimer and formats email quote summary" in {
      given UiScope = autoClose(new UiScope)
      val client    = makeClient()
      val appI18n   = CalculatorTranslations.init(Language.En)
      for
        calcUi <- CalculatorView.render(
          client = client,
          i18n = appI18n,
          config = CalculatorConfig(initialLanguage = Language.En, initialCurrency = Currency.CZK)
        )
        enHtml = Dom.renderHtml(calcUi)
        _      = appI18n.setLanguage(Language.Cs)
        csHtml = Dom.renderHtml(calcUi)
        catalog <- client.getCatalog
        cat   = catalog.categories.values.head
        draft = ConfiguratorController.initialDraftForCategory(cat, catalog)
        curRef = VarRef(Currency.CZK)
        noTok  = VarRef[Option[SessionToken]](None)
        ctrl   = ConfiguratorController.init(client, catalog, appI18n, curRef, noTok, Some(cat.id))
        _ <- ctrl.settled
        qStatus = ctrl.quoteStatus.get
        summary = qStatus match
          case QuoteStatus.Ready(res) =>
            CalculatorView.formatEmailSummary(catalog, draft, res, Currency.CZK, Language.En)
          case _ => ""
      yield
        assert(enHtml.contains("mp-calc-root"))
        assert(enHtml.contains("Print Price Calculator"))
        assert(!enHtml.contains("‹") && !enHtml.contains("›"))
        assert(csHtml.contains("Online kalkulačka tisku"))
        assert(!csHtml.contains("‹") && !csHtml.contains("›"))
        assert(summary.contains(cat.name(Language.En)))
        assert(summary.contains("CZK"))
    }
  }
