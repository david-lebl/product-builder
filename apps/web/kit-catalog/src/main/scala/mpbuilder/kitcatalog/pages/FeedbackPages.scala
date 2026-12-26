package mpbuilder.kitcatalog.pages

import kyo.*
import kyo.Length.*
import kyo.UI.*
import mpbuilder.kitcatalog.*
import mpbuilder.kitcatalog.Catalog.*
import mpbuilder.ui.kit.components.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.AppI18n

/** What tells the user about a state of the page. */
object FeedbackPages:

  val all: Seq[CatalogPage] = Seq(alert, progress)

  private def alert = CatalogPage(
    "alert",
    "Alert",
    Icon.AlertTriangle,
    "A message that stays in the page, for what the user should know before going on.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for shown <- Signal.initRef(true)
      yield UI.fragment(
        block("Tones")(
          div.cssClass("mp-form")(
            Alert("Your order is private").line("Only people with this link can see it.").ui,
            Alert("Paid").success.line("The invoice is in your e-mail.").ui,
            Alert("Read only").warning.line("Changes need the Manager role.").ui,
            Alert("The order could not be sent").danger
              .lines(Seq("The file is missing", "The address is not complete"))
              .ui,
            Alert("The account is closed").neutral.icon(Icon.Lock).ui
          )
        ),
        block("Options")(
          grid(
            sample("With a button")(
              Alert("Sign in to use your prices").content(Button("Sign in").small.primary.ui).ui
            ),
            sample("Small")(Alert("Low resolution").warning.small.line("120 DPI, we recommend 300.").ui),
            sample("Can be closed")(
              shown.render(on =>
                if on then div.id("alert-close")(Alert("New paper in stock").dismissible(shown.set(false)).ui)
                else Button("Show again").small.onClick(shown.set(true)).ui
              )
            )
          )
        ),
        block("Code")(
          snippet(
            """Alert(t("payment-failed")).danger.live      // `live`: it appears after an action
              |  .line(reason)
              |  .content(Button(t("retry")).small.onClick(pay).ui)
              |  .ui""".stripMargin
          )
        )
      )
  )

  private def progress = CatalogPage(
    "progress",
    "Progress",
    Icon.Clock,
    "Bars, circles and placeholders for waiting. The best one looks like what will come.",
    env =>
      given i18n: AppI18n[Locale] = env.i18n
      for done <- Signal.initRef(40)
      yield UI.fragment(
        block("Progress bar")(
          div.cssClass("kit-stage")(
            Progress("Upload").percent(done).ui,
            div.cssClass("kit-row")(
              Button("−10").small.onClick(done.updateAndGet(n => (n - 10).max(0)).unit).ui,
              Button("+10").id("progress-more").small.onClick(done.updateAndGet(n => (n + 10).min(100)).unit).ui,
              span(done.map(n => s"$n %"))
            )
          ),
          grid(
            sample("Without a known end")(Progress("Checking").ui),
            sample("Success")(Progress("Paid").percent(100).success.ui),
            sample("Warning")(Progress("Storage").percent(80).warning.ui),
            sample("Danger")(Progress("Storage").percent(97).danger.ui)
          )
        ),
        block("Spinner and skeleton")(
          grid(
            sample("Spinner")(Spinner("Loading designs…")),
            sample("Button")(Button("Saving").primary.busy(true).ui),
            sample("Price")(Skeleton.price(Signal.initConst("Calculating"))),
            sample("Blocks")(
              Skeleton.region(Signal.initConst("Loading"))(
                Skeleton.block(100.pct, 12),
                Skeleton.block(80.pct, 12),
                Skeleton.block(40.pct, 12)
              )
            )
          )
        ),
        block("Code")(
          snippet(
            """Progress(t("upload")).percent(sent).ui
              |Spinner(t("loading"))
              |Skeleton.region(t("loading"))(Skeleton.block(100.pct, 12), Skeleton.block(60.pct, 12))""".stripMargin
          )
        )
      )
  )
end FeedbackPages
