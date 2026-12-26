package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*

/** A short word about the thing next to it, e.g. its status.
  *
  * {{{
  * Badge(t("paid"))(_.tone := Tone.Success)
  * Badge(order.map(statusText))(_.tone <-- order.map(statusTone))
  * }}}
  */
object Badge:

  final case class Options private[Badge] (
      private[Badge] val toneOf: Signal[Tone] = Val(Tone.Neutral),
      private[Badge] val glyph: Option[Icon] = None,
      private[Badge] val isSmall: Boolean = false
  ):
    def tone: LiveSetting[Tone, Options] = LiveSetting(v => copy(toneOf = v))
    def icon: Setting[Icon, Options]     = Setting(v => copy(glyph = Some(v)))

    /** For dense lists and table cells. */
    def small: Options = copy(isSmall = true)
  end Options

  def apply(text: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    span(
      cls := "mp-badge",
      cls := (if o.isSmall then "mp-badge-sm" else ""),
      cls <-- o.toneOf.map(_.cssClass),
      o.glyph.fold(UI.empty)(Icons(_, 12)),
      span(child.text <-- text.signal),
      extra
    )
end Badge

/** A number in a small pill: how many there are of the thing next to it. Zero shows nothing.
  *
  * {{{
  * CountBadge(waiting)(_.tone := Tone.Warning)
  * }}}
  */
object CountBadge:

  final case class Options private[CountBadge] (
      private[CountBadge] val toneOf: Signal[Tone] = Val(Tone.Neutral),
      private[CountBadge] val limit: Int = 999,
      private[CountBadge] val hasZero: Boolean = false
  ):
    def tone: LiveSetting[Tone, Options] = LiveSetting(v => copy(toneOf = v))

    /** Larger numbers show as e.g. `99+`. */
    def max: Setting[Int, Options] = Setting(v => copy(limit = v))

    /** For numbers where zero is worth knowing. */
    def showZero: Options = copy(hasZero = true)
  end Options

  def apply(count: Live[Int])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val number     = count.signal
    span(
      cls := "mp-count",
      cls <-- o.toneOf.map(_.cssClass),
      hidden <-- number.map(n => n == 0 && !o.hasZero),
      child.text <-- number.map(n => if n > o.limit then s"${o.limit}+" else n.toString),
      extra
    )
end CountBadge
