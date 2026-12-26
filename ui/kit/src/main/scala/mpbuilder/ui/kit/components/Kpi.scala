package mpbuilder.ui.kit.components

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*

/** One important number of a dashboard.
  *
  * {{{
  * Kpi.row(
  *   Kpi(t("new-orders"), orders.map(_.size.toString))(_.icon := Icon.Inbox, _.tone := Tone.Info, _.href := "#/orders"),
  *   Kpi(t("overdue"), "3")(_.icon := Icon.Clock, _.tone := Tone.Danger, _.hint <-- t("overdue-hint"))
  * )
  * }}}
  */
object Kpi:

  final case class Options private[Kpi] (
      private[Kpi] val glyph: Option[Icon] = None,
      private[Kpi] val toneOf: Signal[Tone] = Val(Tone.Neutral),
      private[Kpi] val note: Option[Signal[String]] = None,
      private[Kpi] val link: Option[Signal[String]] = None,
      private[Kpi] val effect: Option[() => UIO[Any]] = None,
      private[Kpi] val isSmall: Boolean = false
  ):
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = Some(v)))

    /** Colour of the icon; `Danger` colours the number, too. */
    def tone: LiveSetting[Tone, Options] = LiveSetting(v => copy(toneOf = v))

    /** A line below the number, e.g. the change since yesterday. */
    def hint: LiveSetting[String, Options] = LiveSetting(v => copy(note = Some(v)))

    /** Makes it a link to the page with the details. */
    def href: LiveSetting[String, Options] = LiveSetting(v => copy(link = Some(v)))

    /** Makes it a button, where the details have no address of their own. */
    def action(run: => UIO[Any]): Options = copy(effect = Some(() => run))

    /** A smaller number and less space, for side panes and for amounts of money. */
    def small: Options = copy(isSmall = true)
  end Options

  def apply(label: Live[String], value: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val content    = UI.fragment(
      cls := "mp-kpi",
      cls := (if o.isSmall then "mp-kpi-sm" else ""),
      cls <-- o.toneOf.map(_.cssClass),
      span(
        cls := "mp-kpi-head",
        span(cls := "mp-kpi-label", child.text <-- label.signal),
        o.glyph.fold(UI.empty)(i => span(cls := "mp-kpi-glyph", Icons(i, 17)))
      ),
      span(cls := "mp-kpi-number", child.text <-- value.signal),
      o.note.fold(UI.empty)(text => span(cls := "mp-kpi-hint", child.text <-- text)),
      extra
    )
    (o.link, o.effect) match
      case (Some(url), _)    => a(href <-- url, content)
      case (None, Some(run)) => button(typ := "button", onClick.run(run().unit), content)
      case (None, None)      => div(content)

  /** Numbers next to each other, wrapping where they do not fit. */
  def row(numbers: UI*): HtmlElement = div(cls := "mp-kpi-row", numbers)
end Kpi
