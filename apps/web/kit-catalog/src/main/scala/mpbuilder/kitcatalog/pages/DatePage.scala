package mpbuilder.kitcatalog.pages

import java.time.LocalDate
import kyo.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

object DatePage:

  private val first = LocalDate.of(2026, 12, 1)
  private val last  = LocalDate.of(2026, 12, 31)

  def page = CatalogPage(
    "date-field",
    "DateField",
    Icon.Calendar,
    "A day, with the calendar of the browser: it shows the date as the user's system does and works on phones.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for
        plain    <- FormField.text("date-plain", Rule.optional(Rule.date()))
        december <- FormField.text("date-december", Rule.date(Some(first), Some(last)), "2026-12-24")
        fixed    <- FormField.text("date-readonly", Rule.date(), "2026-12-24")
        off      <- FormField.text("date-disabled", Rule.date(), "2026-12-24")
        period   <- DateRange.init("date-period")
        form     <- Form.init(env.loaders)(period.from, period.to)
        sent     <- Signal.initRef("–")
      yield UI.fragment(
        block("States")(
          grid(
            sample("Optional")(
              div(DateField(plain, "Delivery").help("Empty: as soon as possible").ui, div.id("date-raw")(plain.raw))
            ),
            sample("Only in December")(DateField(december, "Day of the event").required.min(first).max(last).ui),
            sample("Read-only")(DateField(fixed, "Ordered").readOnly(true).ui),
            sample("Disabled")(DateField(off, "Printed").disabled(true).ui)
          )
        ),
        block("Period", "The end cannot be before the start; an empty end is open.")(
          FormLayout.form(
            form.submit(period.valid) { case (from, to) =>
              sent.set(s"${from.fold("…")(_.toString)} – ${to.fold("…")(_.toString)}")
            }
          )(
            DateRangeField(period, "From", "To"),
            FormLayout.actions(Button("Show").id("period-submit").primary.submit.ui)
          ),
          div.id("period-result")(sent)
        ),
        block("Code")(
          snippet(
            """expires <- FormField.text("expires", Rule.optional(Rule.date(min = Some(today))))
              |
              |DateField(expires, t("expires")).min(today).ui
              |
              |period <- DateRange.init("report")                 // two fields: report-from, report-to
              |DateRangeField(period, t("from"), t("to"))""".stripMargin
          )
        )
      )
  )
end DatePage
