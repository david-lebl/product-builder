package mpbuilder.ui.kit.components

import kyo.*
import kyo.UI.*
import kyo.mpkit.*

/** A button that opens a list of actions, for those that are used less or need care (suspend, cancel, delete).
  *
  * Arrow keys, Home and End move between the items, Escape and Tab close the menu and give the focus back to the button.
  */
object ActionMenu:

  final case class Item(
      label: UI,
      onClick: () => Unit < Async,
      tone: Tone = Tone.Neutral,
      dividerBefore: Boolean = false
  )

  /** Stateful handle tracking which menu key (if any) is currently open. */
  final class Handle(val openKey: SignalRef[Option[String]]):
    def toggle(key: String): Unit < Async =
      openKey.updateAndGet(cur => if cur.contains(key) then None else Some(key)).unit

    def close: Unit < Async =
      openKey.set(None)

    /** `key` must be unique on the page. */
    def render(
        key: String,
        buttonLabel: Prop[String],
        items: List[Item]
    ): UI =
      if items.isEmpty then UI.empty
      else
        val id = s"menu-$key"
        openKey.render { activeKey =>
          val isOpen = activeKey.contains(key)
          div.cssClass("mp-action-menu-wrap")(
            Button(buttonLabel).small
              .id(s"$id-button")
              .iconEnd(Icons.Icon.ChevronDown)
              .opensMenu
              .expanded(isOpen)
              .onClick(toggle(key))
              .ui,
            if isOpen then
              Popover.panel(id, "menu", "mp-action-menu-panel", close)(
                _.role("menu").aria("labelledby", s"$id-button")
              )(items.map(item)*)
            else UI.empty
          )
        }

    private def item(item: Item): UI =
      val row = button.notSubmit
        .cssClass(
          if item.tone == Tone.Neutral then "mp-action-menu-item"
          else s"mp-action-menu-item mp-action-menu-item-${item.tone.css}"
        )
        .role("menuitem")
        .tabIndex(-1)
        .onClick(close.andThen(item.onClick()))(item.label)
      if item.dividerBefore then UI.fragment(div.cssClass("mp-action-menu-divider").role("separator")(), row) else row

  object Handle:
    def make: Handle < Sync =
      Signal.initRef[Option[String]](None).map(new Handle(_))
