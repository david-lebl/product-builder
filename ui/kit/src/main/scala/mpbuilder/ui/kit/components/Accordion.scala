package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import com.raquo.laminar.codecs.BooleanAsIsCodec
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** Titles that open the content below them, one [[Fold]] each.
  *
  * {{{
  * Accordion(_.single)(
  *   Fold(t("paper"))(_.icon := Icon.Layers, _.startsOpen)(paper),
  *   Fold(t("finish"))(_.badge(CountBadge(finishes)()))(finish)
  * )
  * }}}
  */
object Accordion:

  final case class Options private[Accordion] (private[Accordion] val isSingle: Boolean = false):
    /** Opening one closes the others. */
    def single: Options = copy(isSingle = true)

  def apply(mods: KitMod[Options]*)(folds: UI*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    div(
      cls := "mp-acc",
      // `toggle` does not bubble, so it is caught on its way down.
      if o.isSingle then
        inContext(box => Fold.onToggle.useCapture --> (e => closeOthers(box.ref, e.target.asInstanceOf[dom.Element])))
      else UI.empty,
      folds,
      extra
    )

  private def closeOthers(box: dom.Element, toggled: dom.Element): Unit =
    // Not for a fold inside another one's content.
    if toggled.parentNode == box && toggled.hasAttribute("open") then
      box.children.filter(other => other != toggled && other.hasAttribute("open")).foreach(_.removeAttribute("open"))
end Accordion

/** One title with content that can be hidden: a native `<details>`, so the browser's page search finds hidden text and
  * opens it. Works alone, too.
  */
object Fold:

  final case class Options private[Fold] (
      private[Fold] val glyph: Option[Icon] = None,
      private[Fold] val extraTitle: Option[UI] = None,
      private[Fold] val isOpenFirst: Boolean = false,
      private[Fold] val state: Option[VarRef[Boolean]] = None
  ):
    def icon: Setting[Icon, Options] = Setting(v => copy(glyph = Some(v)))

    /** Small content at the end of the title row, e.g. a badge. */
    def badge(content: UI): Options = copy(extraTitle = Some(content))

    /** Open until the user closes it. */
    def startsOpen: Options = copy(isOpenFirst = true)

    /** Keeps whether it is open in `ref`, both ways. */
    def open(ref: VarRef[Boolean]): Options = copy(state = Some(ref))
  end Options

  private[components] val onToggle = eventProp[dom.Event]("toggle")
  private val openProp             = htmlProp("open", BooleanAsIsCodec)

  def apply(title: Live[String])(mods: KitMod[Options]*)(content: UI*): HtmlElement =
    val (o, extra) = KitMod.resolve(Options(), mods)
    detailsTag(
      cls := "mp-fold",
      o.state.fold[UI](openProp := o.isOpenFirst) { ref =>
        UI.fragment(
          openProp <-- ref.signal,
          inContext(el => onToggle --> (_ => ref.unsafeSet(el.ref.hasAttribute("open"))))
        )
      },
      summaryTag(
        cls := "mp-fold-title",
        o.glyph.fold(UI.empty)(Icons(_, 16)),
        span(cls := "mp-fold-name", child.text <-- title.signal),
        o.extraTitle.getOrElse(UI.empty),
        span(cls := "mp-fold-chevron", Icons(Icon.ChevronDown, 16))
      ),
      div(cls := "mp-fold-body", content),
      extra
    )
end Fold
