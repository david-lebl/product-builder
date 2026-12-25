package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.*
import mpbuilder.ui.kit.reactive.*
import org.scalajs.dom
import zio.*

/** "Actions ▾": a button opening a menu of secondary and destructive actions. The arrow keys, Home and End move
  * between the items.
  */
object ActionMenu:

  enum ItemTone derives CanEqual:
    case Default, Primary, Amber, Danger

  final case class Item(
      label: Node,
      onClick: () => UIO[Unit],
      tone: ItemTone = ItemTone.Default,
      dividerBefore: Boolean = false
  )

  /** Which of a view's menus (by key) is open. */
  final class Handle(val openKey: VarRef[Option[String]]):
    def toggle(key: String): UIO[Unit] =
      openKey.update(current => if current.contains(key) then None else Some(key))

    def close: UIO[Unit] = openKey.set(None)

    def render(
        key: String,
        buttonLabel: Node,
        items: List[Item],
        buttonClass: String = "mp-btn mp-btn-secondary mp-btn-sm"
    ): Node =
      if items.isEmpty then emptyNode
      else
        val isOpen  = openKey.mapDistinct(_.contains(key))
        val trigger = button(
          typ                   := "button",
          cls                   := buttonClass,
          whiteSpace            := "nowrap",
          attr("aria-haspopup") := "menu",
          attr("aria-expanded") <-- isOpen.map(_.toString),
          onClick.run(toggle(key)),
          buttonLabel,
          span(cls := "mp-action-menu-caret", Icons(Icons.Icon.ChevronDown, 14))
        )
        div(
          cls := "mp-action-menu-wrap",
          trigger,
          child.maybe <-- isOpen.map(Option.when(_)(panel(items, trigger)))
        )

    private def panel(items: List[Item], trigger: HtmlElement): HtmlElement =
      div(
        cls  := "mp-popup mp-popup-end mp-action-menu-panel",
        role := "menu",
        onKeyDown --> moveFocus,
        items.flatMap { item =>
          List(
            Option.when(item.dividerBefore)(div(cls := "mp-action-menu-divider", role := "separator")),
            Some(
              button(
                typ  := "button",
                role := "menuitem",
                cls  := "mp-action-menu-item",
                cls  := (if item.tone == ItemTone.Default then ""
                        else s"mp-action-menu-item-${item.tone.toString.toLowerCase}"),
                onClick.run(close *> item.onClick()),
                item.label
              )
            )
          ).flatten
        },
        Overlay.popup(close, trigger.ref)
      )

    private def moveFocus(ev: dom.KeyboardEvent): Unit =
      val entries = ev.currentTarget
        .asInstanceOf[dom.Element]
        .querySelectorAll("[role='menuitem']")
        .toList
        .map(_.asInstanceOf[dom.HTMLElement])
      val current = entries.indexWhere(_ == dom.document.activeElement)
      val target  = ev.key match
        case "ArrowDown" => Some((current + 1) % entries.size)
        case "ArrowUp"   => Some((current.max(0) - 1 + entries.size) % entries.size)
        case "Home"      => Some(0)
        case "End"       => Some(entries.size - 1)
        case _           => None
      target.foreach { index =>
        ev.preventDefault()
        entries(index).focus()
      }

  object Handle:
    def apply(): Handle = new Handle(VarRef(None))

    def make: UIO[Handle] = ZIO.succeed(apply())
