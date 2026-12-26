package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*

/** Grey shapes in the place of content that is loading, so that the page does not jump when it arrives.
  *
  * {{{
  * Skeleton(t("orders-loading"))(Skeleton.text(3), Skeleton.block("100%", 44))
  * }}}
  *
  * The label is what screen readers say in the meantime.
  */
object Skeleton:

  def apply(label: Live[String])(shapes: UI*): HtmlElement =
    div(
      cls       := "mp-skel-region",
      role      := "status",
      aria.live := "polite",
      aria.busy := true,
      span(cls := "mp-visually-hidden", child.text <-- label.signal),
      div(cls  := "mp-skel-stack", aria.hidden := true, shapes)
    )

  /** One shape: a button, a picture, a card. */
  def block(widthCss: String, heightPx: Int): HtmlElement =
    div(cls := "mp-skel", width := widthCss, height := s"${heightPx}px")

  /** Lines of text, the last one shorter. */
  def text(lines: Int): UI =
    UI.fragment((1 to lines).map(n => block(if n == lines && lines > 1 then "60%" else "100%", 12))*)

  def circle(sizePx: Int): HtmlElement = block(s"${sizePx}px", sizePx).amend(borderRadius := "50%")
end Skeleton

/** A turning circle for a short wait at one place. For content use a [[Skeleton]], for a button `_.busy`.
  *
  * {{{
  * Spinner(t("loading"))(_.showLabel)
  * }}}
  */
object Spinner:

  final case class Options private[Spinner] (
      private[Spinner] val sizeClass: String = "mp-spinner-md",
      private[Spinner] val isLabelShown: Boolean = false
  ):
    /** As large as a line of text. */
    def small: Options = copy(sizeClass = "")
    def large: Options = copy(sizeClass = "mp-spinner-lg")

    /** Shows the label next to it. Otherwise it is for screen readers only. */
    def showLabel: Options = copy(isLabelShown = true)

  def apply(label: Live[String])(mods: KitMod[Options]*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    span(
      cls  := "mp-spinner-wrap",
      role := "status",
      span(cls := s"mp-spinner ${o.sizeClass}", aria.hidden := true),
      span(cls := (if o.isLabelShown then "" else "mp-visually-hidden"), child.text <-- label.signal),
      extra
    )
end Spinner
