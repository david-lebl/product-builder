package mpbuilder.ui.calculator.i18n

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.i18n.Locale
import mpbuilder.shared.Language
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.i18n.Languages

/** EN & CS Fluent keys of the embeddable price calculator (`ui/calculator`). */
object CalculatorTranslations:

  /** The calculator widget's runtime: shared + configurator + calculator bundles. */
  def init(initial: Language): IO[AppI18n[Language]] =
    Languages.init(initial, ConfiguratorTranslations.bundles, bundles)

  lazy val bundles: Map[Locale, String] = Map(Languages.enLocale -> enFtl, Languages.csLocale -> csFtl)

  val enFtl: String =
    """# Brand & Navigation
      |nav-close = Close
      |
      |# Standalone Calculator
      |calc-title = Instant Print Price Calculator
      |calc-disclaimer = Prices and turnaround windows are indicative. Final completion dates are confirmed after artwork preflight.
      |calc-email-title = Order / Quote Request by Email
      |calc-email-recipient = Recipient Email
      |calc-email-your-name = Your Name
      |calc-email-your-email = Your Email
      |calc-email-note = Additional Notes
      |calc-email-preview = Generated Specification Summary
      |calc-email-open-client = Open in Email Client
      |calc-email-copy = Copy Summary
      |calc-email-copied = Copied to clipboard!
      |""".stripMargin

  val csFtl: String =
    """# Značka & Navigace
      |nav-close = Zavřít
      |
      |# Samostatná kalkulačka
      |calc-title = Online kalkulačka tisku
      |calc-disclaimer = Uvedené ceny a výrobní lhůty jsou orientační. Přesný termín dokončení potvrdíme po kontrole tiskových dat.
      |calc-email-title = Poptávka / objednávka e-mailem
      |calc-email-recipient = E-mail příjemce
      |calc-email-your-name = Vaše jméno
      |calc-email-your-email = Váš e-mail
      |calc-email-note = Poznámka k zakázce
      |calc-email-preview = Vygenerovaný souhrn specifikace
      |calc-email-open-client = Otevřít v e-mailovém klientu
      |calc-email-copy = Kopírovat souhrn
      |calc-email-copied = Zkopírováno do schránky!
      |""".stripMargin
