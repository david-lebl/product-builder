package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Reusable compact dropdown action menu ("Actions ▾") for collapsing secondary
  * and destructive actions (Edit, Approve, Suspend, Deactivate, Put On Hold, Cancel, Delete)
  * into a single neat control on the detail header row.
  */
object ActionMenu:

  enum ItemTone:
    case Default, Primary, Amber, Danger

  final case class Item(
      label: Node,
      onClick: () => UIO[Unit],
      tone: ItemTone = ItemTone.Default,
      dividerBefore: Boolean = false
  )

  /** Stateful handle tracking which menu key (if any) is currently open. */
  final class Handle(val openKey: VarRef[Option[String]]):
    def toggle(key: String): UIO[Unit] =
      openKey.updateAndGet(cur => if cur.contains(key) then None else Some(key)).unit

    def close: UIO[Unit] =
      openKey.set(None)

    def render(
        key: String,
        buttonLabel: Node,
        items: List[Item],
        buttonClass: String = "mp-btn mp-btn-secondary mp-btn-sm"
    ): Node =
      if items.isEmpty then emptyNode
      else
        div(
          display.contents,
          child <-- openKey.map({ activeKey =>
            val isOpen = activeKey.contains(key)
            div(
              cls := "mp-action-menu-wrap",
              if isOpen then div(cls := "mp-action-menu-backdrop", onClick.run(close))
              else emptyNode,
              button(
                cls        := buttonClass,
                whiteSpace := "nowrap",
                onClick.run(toggle(key)),
                buttonLabel,
                span(
                  flexDirection.row,
                  transition := "all 140ms ease-out",
                  opacity    := 0.75,
                  Icons(if isOpen then Icons.Icon.ChevronDown else Icons.Icon.ChevronDown, 14)
                )
              ),
              if isOpen then
                div(
                  cls := "mp-action-menu-panel",
                  items.map { item =>
                    val toneCls = item.tone match
                      case ItemTone.Primary => "mp-action-menu-item mp-action-menu-item-primary"
                      case ItemTone.Amber   => "mp-action-menu-item mp-action-menu-item-amber"
                      case ItemTone.Danger  => "mp-action-menu-item mp-action-menu-item-danger"
                      case ItemTone.Default => "mp-action-menu-item"
                    div(
                      display.contents,
                      if item.dividerBefore then div(cls := "mp-action-menu-divider")
                      else emptyNode,
                      button(cls := toneCls, onClick.run(close *> item.onClick()), item.label)
                    )
                  }
                )
              else emptyNode
            )
          })
        )

  object Handle:
    def apply(): Handle = new Handle(VarRef(None))

    def make: UIO[Handle] = ZIO.succeed(apply())
