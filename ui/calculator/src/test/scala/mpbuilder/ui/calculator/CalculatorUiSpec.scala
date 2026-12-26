package mpbuilder.ui.calculator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.identity.SessionToken
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.configurator.*
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.testkit.CESpec
import org.scalajs.dom
import scala.concurrent.duration.DurationInt

class CalculatorUiSpec extends CESpec:

  private def withClient[A](f: StorefrontFacade => IO[A]): IO[A] =
    SampleShowcaseRuntime.make().flatMap(rt => f(rt.storefront))

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): IO[String] = {
    HtmlSnapshot.html(ui)
  }

  "Calculator Spec" - {
    "Widget stylesheet emits responsive tablet (960px) and mobile (640px) media queries and the calculator card" in {
      val calcCss = CalculatorTheme.widgetCss
      assert(calcCss.contains("@media (max-width: 960px)"))
      assert(calcCss.contains("@media (max-width: 640px)"))
      assert(calcCss.contains(".mp-calc-root"))
      // The host page has no kit styles of its own.
      assert(calcCss.contains(".mp-input-box") && calcCss.contains(".mp-form-row") && calcCss.contains(".mp-btn"))
      assert(!calcCss.contains(KitTheme.bodyCss.trim)) // embeds never reset the host page
    }

    "Standalone CalculatorView renders EN/CS with disclaimer and formats email quote summary" in {
      withClient { client =>
        for
          appI18n <- CalculatorTranslations.init(Language.En)
          calcUi  <- (
            CalculatorView
              .render(
                client = client,
                i18n = appI18n,
                config = CalculatorConfig(initialLanguage = Language.En, initialCurrency = Currency.CZK)
              )
              .scoped
          )
          enHtml  <- renderHtml(calcUi, appI18n)
          _       <- appI18n.setLanguage(Language.Cs)
          csHtml  <- renderHtml(calcUi, appI18n)
          catalog <- client.getCatalog
          cat   = catalog.categories.values.head
          draft = ConfiguratorController.initialDraftForCategory(cat, catalog)
          curRef <- Ref.init(Currency.CZK)
          noTok  <- Ref.init[Option[SessionToken]](None)
          ctrl   <- (
            ConfiguratorController.init(client, catalog, appI18n, curRef, noTok, Some(cat.id)).scoped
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

    "The e-mail request marks an invalid address and opens the e-mail client only with a valid one" in {
      withClient { client =>
        for
          i18n   <- CalculatorTranslations.init(Language.En)
          mailed <- Ref.init(List.empty[(String, String, String)])
          calcUi <- CalculatorView
            .render(client, i18n, onOpenMailto = (to, subject, body) => mailed.update(_ :+ ((to, subject, body))))
            .scoped
          root = dom.document.createElement("div")
          _ <- Resource
            .make(IO { dom.document.body.appendChild(root); L.render(root, div(calcUi)) })(view =>
              IO { view.unmount(); dom.document.body.removeChild(root); () }
            )
            .scoped
          _ <- IO.sleep(50.millis).whileM_(IO(emailButton(root).isEmpty)).timeout(10.seconds)
          _ <- IO {
            emailButton(root).foreach(_.click())
            type_(root, "mp-calc-name", " Eva ")
            type_(root, "mp-calc-email", "not-an-address")
            submit(root)
          }
          refused   <- mailed.get
          isInvalid <- IO(root.querySelector("#mp-calc-email").getAttribute("aria-invalid"))
          _         <- IO {
            type_(root, "mp-calc-email", "eva@example.com")
            submit(root)
          }
          sent <- mailed.get
        yield {
          assert(refused.isEmpty && isInvalid == "true")
          assert(root.querySelector("#mp-calc-email").getAttribute("aria-invalid") != "true")
          assert(sent.map(_._1) == List("orders@printcraft.studio"))
          assert(sent.head._3.startsWith("From: Eva\nReply-To: eva@example.com\n\nProduct: "))
        }
      }
    }
  }

  private def emailButton(root: dom.Element): Option[dom.HTMLButtonElement] =
    root.querySelectorAll("button").toList.collectFirst {
      case b: dom.HTMLButtonElement if b.textContent.contains("Email") && !b.disabled => b
    }

  private def type_(root: dom.Element, id: String, text: String): Unit =
    val in = root.querySelector(s"#$id").asInstanceOf[dom.HTMLInputElement]
    in.value = text
    val _ = in.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

  private def submit(root: dom.Element): Unit =
    val _ = root
      .querySelector("form")
      .dispatchEvent(new dom.Event("submit", new dom.EventInit { bubbles = true; cancelable = true }))
