package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.theme.KitTheme.Palette.*

/** Reusable compact dropdown action menu ("Actions ▾") for collapsing secondary
  * and destructive actions (Edit, Approve, Suspend, Deactivate, Put On Hold, Cancel, Delete)
  * into a single neat control on the detail header row.
  */
object ActionMenu:

  enum ItemTone:
    case Default, Primary, Amber, Danger

  final case class Item(
      label: UI,
      onClick: () => Unit < Async,
      tone: ItemTone = ItemTone.Default,
      dividerBefore: Boolean = false
  )

  /** Stateful handle tracking which menu key (if any) is currently open. */
  final class Handle(val openKey: Ref[Option[String]]):
    def toggle(key: String)(using Frame): Unit < Async =
      openKey.updateAndGet(cur => if cur.contains(key) then None else Some(key)).unit

    def close(using Frame): Unit < Async =
      openKey.set(None)

    def render(
        key: String,
        buttonLabel: UI,
        items: List[Item],
        buttonClass: String = "mp-btn mp-btn-secondary mp-btn-sm"
    ): UI =
      if items.isEmpty then UI.empty
      else
        openKey.render { activeKey =>
          val isOpen = activeKey.contains(key)
          div(
            cls := "mp-action-menu-wrap",
            if isOpen then div(cls := "mp-action-menu-backdrop", onClick.run(close))
            else UI.empty,
            button(
              cls        := buttonClass,
              whiteSpace := "nowrap",
              onClick.run(toggle(key)),
              buttonLabel,
              span(
                flexDirection.row,
                transition := "all 140ms ease-out",
                opacity    := "0.75",
                Icons(if isOpen then Icons.Icon.ChevronDown else Icons.Icon.ChevronDown, 14)
              )
            ),
            if isOpen then
              div(
                cls := "mp-action-menu-panel",
                UI.fragment(
                  items.map { item =>
                    val toneCls = item.tone match
                      case ItemTone.Primary => "mp-action-menu-item mp-action-menu-item-primary"
                      case ItemTone.Amber   => "mp-action-menu-item mp-action-menu-item-amber"
                      case ItemTone.Danger  => "mp-action-menu-item mp-action-menu-item-danger"
                      case ItemTone.Default => "mp-action-menu-item"
                    UI.fragment(
                      if item.dividerBefore then div(cls := "mp-action-menu-divider")
                      else UI.empty,
                      button(cls := toneCls, onClick.run(close.andThen(item.onClick())), item.label)
                    )
                  }*
                )
              )
            else UI.empty
          )
        }

  object Handle:
    def make(using Frame): Handle < Sync =
      Ref.init[Option[String]](None).map(new Handle(_))
