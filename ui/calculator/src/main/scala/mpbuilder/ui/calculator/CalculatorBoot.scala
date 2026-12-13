package mpbuilder.ui.calculator

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.shared.{CategoryId, Currency, Language}
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.calculator.i18n.CalculatorTranslations
import mpbuilder.ui.browser.BrowserGlue
import mpbuilder.ui.kit.task.Run
import org.scalajs.dom
import scala.scalajs.js
import scala.scalajs.js.URIUtils

/** Mounts the embeddable price calculator into a host page — the body of `MPCalculator.mount(selector, options)`.
  * The `apps/web` widget decides what the calculator prices against (HTTP or the in-memory showcase).
  *
  * Options (all optional): `lang` (`"en"` | `"cs"`), `currency` (`"CZK"` | `"EUR"`), `category` (a `CategoryId`) and
  * `orderEmail`. Widgets may read further options themselves (`apiBaseUrl`, see [[stringOption]]).
  */
object CalculatorBoot:

  private var stylesheetInjected: Boolean = false

  /** A non-blank string option of the host's `options` object. */
  def stringOption(options: js.UndefOr[js.Dynamic], name: String): Option[String] =
    options.toOption.flatMap { cfg =>
      val v = cfg.selectDynamic(name)
      if js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    }

  private def parseConfig(options: js.UndefOr[js.Dynamic]): CalculatorConfig =
    val lang = stringOption(options, "lang").map(_.toLowerCase) match
      case Some("cs") => Language.Cs
      case _          => Language.En
    val currency = stringOption(options, "currency").map(_.toUpperCase) match
      case Some("EUR") => Currency.EUR
      case _           => Currency.CZK
    CalculatorConfig(
      initialLanguage = lang,
      initialCurrency = currency,
      initialCategoryId = stringOption(options, "category").map(CategoryId.unsafe),
      orderEmail = stringOption(options, "orderEmail")
    )

  private def copyToClipboard(text: String): IO[Unit] =
    IO {
      try
        val nav = dom.window.navigator.asInstanceOf[js.Dynamic]
        if !js.isUndefined(nav.clipboard) then
          val _ = nav.clipboard.writeText(text)
      catch case _: Throwable => ()
    }

  private def openMailto(to: String, subject: String, body: String): IO[Unit] =
    IO {
      val encSubj = URIUtils.encodeURIComponent(subject)
      val encBody = URIUtils.encodeURIComponent(body)
      dom.window.location.href = s"mailto:$to?subject=$encSubj&body=$encBody"
    }

  /** Starts the calculator in the element matching `selector`, pricing against `client`. */
  def mount(selector: String, options: js.UndefOr[js.Dynamic], client: => IO[StorefrontFacade]): Unit =
    val parsed = parseConfig(options)

    val program: Resource[IO, Unit] =
      for
        facade  <- Resource.eval(client)
        appI18n <- Resource.eval(CalculatorTranslations.init(parsed.initialLanguage))
        _       <- Resource.eval(
          if !stylesheetInjected then
            IO { stylesheetInjected = true } *> BrowserGlue.installCss(CalculatorTheme.widgetCss)
          else IO.unit
        )
        ui <- CalculatorView.render(
          client = facade,
          i18n = appI18n,
          config = parsed,
          onCopyText = copyToClipboard,
          onOpenMailto = openMailto
        )
        _ <- Resource.eval(BrowserGlue.mount(ui, selector))
      yield ()

    // A failed boot (e.g. the API is unreachable) replaces the host's placeholder with a plain message instead of
    // leaving a spinner forever; it can't use the i18n bundles, which are part of what failed to load.
    val guarded: IO[Unit] =
      program.attempt.use {
        case Right(_)     => IO.never
        case Left(failed) => IO(showBootFailure(selector, parsed.initialLanguage, failed))
      }

    Run.fork(guarded)
  end mount

  private def showBootFailure(selector: String, lang: Language, failure: Throwable): Unit =
    dom.console.error("MPCalculator failed to start:", failure.toString)
    val message = lang match
      case Language.Cs => "Cenovou kalkulačku se nepodařilo načíst. Zkuste prosím stránku načíst znovu."
      case _           => "The price calculator could not be loaded. Please reload the page to try again."
    val target = dom.document.querySelector(selector)
    if target != null then
      target.innerHTML = ""
      val p = dom.document.createElement("p")
      p.setAttribute("role", "alert")
      p.textContent = message
      val _ = target.appendChild(p)
end CalculatorBoot
