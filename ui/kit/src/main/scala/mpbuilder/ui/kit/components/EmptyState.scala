package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*

/** What stands in place of a list without items: what is missing, and what to do about it.
  *
  * {{{
  * EmptyState(Icon.Cart, t("cart-empty"))(_.text <-- t("cart-empty-note"), _.action(Button(t("shop"))(_.primary)))
  * }}}
  */
object EmptyState:

  final case class Options private[EmptyState] (
      private[EmptyState] val note: Option[Signal[String]] = None,
      private[EmptyState] val button: UI = UI.empty,
      private[EmptyState] val isCompact: Boolean = false
  ):
    def text: LiveSetting[String, Options] = LiveSetting(v => copy(note = Some(v)))
    def action(content: UI): Options       = copy(button = content)

    /** Less space, without the frame: inside a card or a side pane. */
    def compact: Options = copy(isCompact = true)
  end Options

  def apply(icon: Icon, title: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    div(
      cls := "mp-empty",
      cls := (if o.isCompact then "mp-empty-compact" else ""),
      div(cls := "mp-empty-icon", Icons(icon, if o.isCompact then 20 else 24)),
      h3(cls  := "mp-empty-title", child.text <-- title.signal),
      o.note.fold(UI.empty)(text => p(cls := "mp-empty-text", child.text <-- text)),
      o.button,
      extra
    )
end EmptyState
