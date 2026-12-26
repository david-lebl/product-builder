package mpbuilder.ui.kit.components

import kyo.*
import kyo.Length.*
import kyo.UI.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom
import mpbuilder.ui.kit.i18n.{AppI18n, KitLabels}

/** A list with the details of one item next to it. The user can move the border between them, with the mouse or the arrow
  * keys; a double click resets it. The chosen width is kept per `id` ([[SplitRatio]]). Up to 960 px only one of the two
  * shows: the detail while it is open.
  *
  * `detail` must render nothing while `open` is false, and usually is a [[SplitLayout.pane]]. The list is rendered again
  * only when `open` changes.
  */
object SplitLayout:
  def apply(id: String, open: Signal[Boolean])(list: => UI)(detail: UI)(using AppI18n[?]): UI =
    KitDom.keepSplits()
    div
      .cssClass("mp-split")
      .data("mp-split-root", "true")(
        open.render { isOpen =>
          val pane   = div.data("mp-split-list", "true")
          val ui: UI =
            if isOpen then
              pane
                .cssClass("mp-split-list mp-split-list-narrow")(list)
                .style(SplitRatio.current(id).map(pct => Style.flexBasis(pct.pct)))
            else pane.cssClass("mp-split-list")(list)
          ui
        },
        UI.when(open)(handle(id)),
        detail
      )

  /** The detail with its header: a back button on small screens, a close button on others. */
  def pane(title: UI, onClose: => Unit < Async, actions: UI*)(content: UI)(using i18n: AppI18n[?]): UI =
    def label(text: KitLabels => String) = i18n.locale.map(l => text(KitLabels.of(l)))
    div
      .cssClass("mp-split-detail")(
        div.cssClass("mp-split-detail-head")(
          div.cssClass("mp-split-detail-title")(
            Button(label(_.back)).small.icon(Icon.ArrowLeft).layout("mp-split-back").onClick(onClose).ui,
            title
          ),
          div.cssClass("mp-split-detail-actions")(
            UI.fragment(actions*),
            IconButton(Icon.Close, label(_.close)).small.onClick(onClose).ui
          )
        ),
        div.cssClass("mp-split-detail-body")(content)
      )

  private def handle(id: String)(using i18n: AppI18n[?]): UI =
    SplitRatio.current(id).combineLatest(i18n.locale).render { (pct, locale) =>
      div
        .cssClass("mp-split-handle")
        .role("separator")
        .tabIndex(0)
        .aria("orientation", "vertical")
        .aria("valuemin", SplitRatio.MinPct.toString)
        .aria("valuemax", SplitRatio.MaxPct.toString)
        .aria("valuenow", pct.toString)
        .aria("label", KitLabels.of(locale).resizePanes)
        .data("mp-split-handle", id)
        .onKeyDown { event =>
          event.key match
            case Keyboard.ArrowLeft             => SplitRatio.adjust(id, -SplitRatio.StepPct)
            case Keyboard.ArrowRight            => SplitRatio.adjust(id, SplitRatio.StepPct)
            case Keyboard.Home | Keyboard.Enter => SplitRatio.reset(id)
            case _                              => Kyo.unit
        }(div.cssClass("mp-split-grip")())
    }
end SplitLayout
