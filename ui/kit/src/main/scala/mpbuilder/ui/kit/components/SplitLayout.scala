package mpbuilder.ui.kit.components

import scala.scalajs.js

import zio.*
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom

/** A list and, next to it, the detail of one of its items, with a handle between them that takes the mouse and the
  * arrow keys. A double click or Home puts it back. On small screens the detail covers the list.
  *
  * {{{
  * SplitLayout("messages", chosen.signal.map(_.map(m => DetailPane(m.subject, chosen.set(None))()(body(m)))))(list)
  * }}}
  *
  * The page remembers the width under `id` ([[SplitRatio]]).
  */
object SplitLayout:

  /** `detail` is usually a [[DetailPane]]; with `None` the list takes the whole width. */
  def apply(id: String, detail: Signal[Option[UI]])(list: UI*)(using AppI18n[?]): HtmlElement =
    val isOpen = detail.map(_.isDefined).distinct
    // Only while the handle is dragged; then the ratio is kept.
    val dragged = Var(Option.empty[Double])
    val percent = dragged.signal.combineLatest(SplitRatio.current(id)).map((now, kept) => now.getOrElse(kept.toDouble))
    lazy val box: HtmlElement = div(
      cls := "mp-dt-split",
      div(
        cls := "mp-dt-list-pane",
        cls("mp-dt-list-pane-split") <-- isOpen,
        flexBasis <-- isOpen.combineLatest(percent).map((on, p) => if on then s"$p%" else ""),
        list
      ),
      UI.when(isOpen)(handle(id, dragged, percent, box.ref)),
      detail.render(_.getOrElse(UI.empty))
    )
    box

  private def handle(id: String, dragged: Var[Option[Double]], percent: Signal[Double], box: => dom.Element)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    var isDown      = false
    def end(): Unit =
      isDown = false
      dragged.now().foreach(p => UiRuntime.runNow(SplitRatio.set(id, p.round.toInt)))
      dragged.set(None)
    div(
      cls                  := "mp-dt-splitter",
      role                 := "separator",
      tabIndex             := 0,
      aria.orientation     := "vertical",
      ariaAttr("valuemin") := SplitRatio.MinPct.toString,
      ariaAttr("valuemax") := SplitRatio.MaxPct.toString,
      ariaAttr("valuenow") <-- percent.map(_.round.toString),
      aria.label <-- i18n.locale.map(KitLabels.of(_).resizePanes),
      inContext { el =>
        onPointerDown.filter(_.button == 0) --> { e =>
          isDown = true
          // The pointer may leave the handle, and cross an iframe, while it is dragged.
          val _ = el.ref.asInstanceOf[js.Dynamic].setPointerCapture(e.pointerId)
        }
      },
      onPointerMove.filter(_ => isDown) --> { e =>
        val around = box.getBoundingClientRect()
        if around.width > 0 then
          val at = (e.clientX - around.left) / around.width * 100
          dragged.set(Some(at.max(SplitRatio.MinPct.toDouble).min(SplitRatio.MaxPct.toDouble)))
      },
      onPointerUp --> (_ => end()),
      onPointerCancel --> (_ => end()),
      onDblClick --> (_ => UiRuntime.runNow(SplitRatio.reset(id))),
      onKeyDown --> { e =>
        val change = Keyboard.of(e) match
          case Keyboard.ArrowLeft             => Some(SplitRatio.adjust(id, -SplitRatio.StepPct))
          case Keyboard.ArrowRight            => Some(SplitRatio.adjust(id, SplitRatio.StepPct))
          case Keyboard.Home | Keyboard.Enter => Some(SplitRatio.reset(id))
          case _                              => None
        change.foreach { run =>
          e.preventDefault()
          UiRuntime.runNow(run)
        }
      },
      div(cls := "mp-dt-splitter-grip")
    )
  end handle
end SplitLayout

/** The detail in a [[SplitLayout]]: a title row with a close button (and a back button on small screens) over content
  * that scrolls. `close` must take the pane away. Escape closes it too, after any dialog or menu that is open.
  */
object DetailPane:

  final case class Options private[DetailPane] (
      private[DetailPane] val buttons: UI = UI.empty,
      private[DetailPane] val isStrong: Boolean = false
  ):
    /** Small buttons before the close button. */
    def actions(content: UI): Options = copy(buttons = content)

    /** A larger title, where the content has none of its own. */
    def strongTitle: Options = copy(isStrong = true)
  end Options

  def apply(title: Live[String], close: => UIO[Any])(mods: KitMod[Options]*)(content: UI*)(using
      i18n: AppI18n[?]
  ): HtmlElement =
    val (o, extra)                                       = KitMod.resolve(Options(), mods)
    def label(text: KitLabels => String): Signal[String] = i18n.locale.map(l => text(KitLabels.of(l)))
    var opener                                           = Option.empty[dom.HTMLElement]
    val name                                             = title.signal
    val closeAndReturn = ZIO.suspendSucceed(close) *> ZIO.succeed(opener.foreach(returnTo))
    val back           = Button(label(_.back))(
      _.small,
      _.icon := Icon.ArrowLeft,
      cls := "mp-dt-mobile-back",
      onClick.run(closeAndReturn)
    )
    sectionTag(
      cls := "mp-dt-detail-pane",
      aria.label <-- name,
      onMountCallback { _ =>
        opener = focused
        // The pane covers what was focused, so the keyboard goes on inside it.
        if opener.exists(isHidden) then back.ref.focus()
      },
      div(
        cls := "mp-dt-detail-header",
        div(
          cls := "mp-dt-detail-name",
          back,
          if o.isStrong then h3(cls := "mp-dt-detail-title-strong", child.text <-- name)
          else span(cls             := "mp-dt-detail-title", child.text <-- name)
        ),
        div(
          cls := "mp-dt-detail-actions",
          o.buttons,
          IconButton(Icon.Close, label(_.close))(_.small, onClick.run(closeAndReturn))
        )
      ),
      div(cls := "mp-dt-detail-body", content),
      Overlay.escapable(closeAndReturn),
      extra
    )
  end apply

  private def focused: Option[dom.HTMLElement] = dom.document.activeElement match
    case element: dom.HTMLElement if element != dom.document.body => Some(element)
    case _                                                        => None

  private def isHidden(element: dom.HTMLElement): Boolean =
    val el = element.asInstanceOf[js.Dynamic]
    js.typeOf(el.checkVisibility) == "function" && !el.checkVisibility().asInstanceOf[Boolean]

  /** Unless `close` has put the focus somewhere. */
  private def returnTo(opener: dom.HTMLElement): Unit =
    if focused.isEmpty && dom.document.contains(opener) then opener.focus()
end DetailPane
