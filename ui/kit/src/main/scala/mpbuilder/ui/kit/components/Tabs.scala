package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.dom.KitDom

/** One tab. `count` shows a number next to the label. */
final case class TabItem[T](value: T, label: Prop[String], count: Option[Int] = None, icon: Option[Icon] = None)

/** Switches between parts of a page. The arrow keys, Home and End move between the tabs.
  *
  * {{{
  * Tabs("catalog-tabs", t("catalog"), active, tab.set)(Seq(TabItem(Materials, t("materials"), Some(12)), …))
  *   .panel(content of the active tab)
  *   .ui
  * }}}
  *
  * For a choice that is a value, e.g. in a form, use a `ChoiceGroup(..).segmented`.
  */
final case class Tabs[T] private (
    id: String,
    label: Prop[String],
    active: T,
    onSelect: T => Unit < Async,
    items: Seq[TabItem[T]],
    isSmall: Boolean,
    content: Option[UI]
)(using CanEqual[T, T]):

  /** For tabs inside a pane. */
  def small: Tabs[T] = copy(isSmall = true)

  /** The content of the active tab, below the tabs. It does not change the layout: the page places it itself. */
  def panel(ui: UI): Tabs[T] = copy(content = Some(ui))

  def ui: UI =
    KitDom.keepKeys()
    UI.fragment(
      label.asSignal.render(name =>
        div
          .cssClass(if isSmall then "mp-tabs mp-tabs-sm" else "mp-tabs")
          .role("tablist")
          .aria("label", name)(items.zipWithIndex.map(tab(_, _))*)
      ),
      content.fold(UI.empty)(ui =>
        div
          .id(panelId)
          .cssClass("mp-tab-panel")
          .role("tabpanel")
          .aria("labelledby", tabId(items.indexWhere(_.value == active)))(ui)
      )
    )

  private def tab(item: TabItem[T], index: Int): UI =
    val on     = item.value == active
    val button = UI.button.notSubmit
      .id(tabId(index))
      .cssClass(if on then "mp-tab mp-tab-active" else "mp-tab")
      .role("tab")
      .aria("selected", on.toString)
      .tabIndex(if on then 0 else -1)
      .onClick(onSelect(item.value))
    (if on && content.isDefined then button.aria("controls", panelId) else button) (
      item.icon.fold(UI.empty)(Icons(_, 15)),
      span(item.label.asText),
      item.count.fold(UI.empty)(n => span(n.toString).cssClass("mp-tab-count"))
    )

  private def tabId(index: Int): String = s"$id-tab-$index"
  private def panelId: String           = s"$id-panel"
end Tabs

object Tabs:
  /** `id` must be unique on the page. */
  def apply[T](id: String, label: Prop[String], active: T, onSelect: T => Unit < Async)(items: Seq[TabItem[T]])(using
      CanEqual[T, T]
  ): Tabs[T] =
    new Tabs(id, label, active, onSelect, items, isSmall = false, content = None)
