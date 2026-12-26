package mpbuilder.ui.kit.components

import cats.effect.IO
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref

/** A panel next to the control that opens it. The page stays usable; Escape and a click or focus outside close it.
  *
  * {{{
  * Popover("orders-filter", t("filter"), open)(Button(t("filter"))(_.icon := Icon.Filter))(_.body(filterForm), _.alignEnd)
  * }}}
  *
  * The label is the name of the panel for screen readers. For a list of actions use [[Menu]].
  */
object Popover:

  final case class Options private[Popover] (
      private[Popover] val content: () => UI = () => UI.empty,
      private[Popover] val isAtEnd: Boolean = false,
      private[Popover] val takesFocus: Boolean = true
  ):
    protected def withBody(build: () => UI): Options = copy(content = build)

    /** Built at each opening. */
    inline def body(inline content: UI*): Options = withBody(() => UI.fragment(content*))

    /** Aligned with the right edge of the trigger instead of the left one. */
    def alignEnd: Options = copy(isAtEnd = true)

    /** Leaves the focus on the trigger, e.g. a text field to type into while the panel shows. */
    def keepFocus: Options = copy(takesFocus = false)

  /** A click on the `trigger` opens and closes the panel. */
  def apply(id: String, label: Live[String], open: Ref[Boolean])(trigger: HtmlElement)(
      mods: KitMod[Options]*
  ): HtmlElement =
    build(id, label, open.signal, () => open.set(false), trigger.amend(onClick.run(open.update(!_))), mods)

  /** For an open state that is derived from something else: the `trigger` has to open and close it by itself. */
  def apply(id: String, label: Live[String], open: Signal[Boolean], onClose: => IO[Unit])(trigger: HtmlElement)(
      mods: KitMod[Options]*
  ): HtmlElement = build(id, label, open, () => onClose, trigger, mods)

  private def build(
      id: String,
      label: Live[String],
      open: Signal[Boolean],
      close: () => IO[Unit],
      trigger: HtmlElement,
      mods: Seq[KitMod[Options]]
  ): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    val shown      = open.distinct
    div(
      cls := "mp-popup-wrap",
      trigger.amend(
        ariaAttr("haspopup") := "dialog",
        aria.expanded <-- shown,
        aria.controls <-- shown.map(if _ then id else "")
      ),
      UI.when(shown)(
        div(
          idAttr := id,
          cls    := "mp-popup mp-popover",
          cls    := (if o.isAtEnd then "mp-popup-end" else ""),
          role   := "dialog",
          aria.label <-- label.signal,
          o.content(),
          extra,
          Overlay.popup(close(), trigger.ref, o.takesFocus)
        )
      )
    )
  end build
end Popover
