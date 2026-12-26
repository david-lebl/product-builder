package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.reactive.*
import zio.*

/** Anchored floating panel with click-outside and Escape dismissal. */
object Popover:

  enum Placement derives CanEqual:
    case BottomStart, BottomEnd, TopStart, TopEnd

    def cssClass: String = this match
      case BottomStart => "mp-popover-bottom-start"
      case BottomEnd   => "mp-popover-bottom-end"
      case TopStart    => "mp-popover-top-start"
      case TopEnd      => "mp-popover-top-end"

  final class Handle(val open: VarRef[Boolean]):
    def toggle: UIO[Unit] = open.update(!_)
    def show: UIO[Unit]   = open.set(true)
    def close: UIO[Unit]  = open.set(false)

  object Handle:
    def apply(): Handle = new Handle(VarRef(false))

  def render(
      handle: Handle = Handle(),
      placement: Placement = Placement.BottomStart,
      trigger: Handle => Node
  )(content: Handle => Node): Node =
    div(
      cls := "mp-popover-wrap",
      onKeyDown.runWith(ev => if ev.key == "Escape" then handle.close else ZIO.unit),
      trigger(handle),
      child <-- handle.open.signal.map { isOpen =>
        if !isOpen then emptyNode
        else
          div(
            display.contents,
            div(cls := "mp-action-menu-backdrop", onClick.run(handle.close)),
            div(
              cls  := s"mp-popover-panel ${placement.cssClass}",
              role := "dialog",
              content(handle)
            )
          )
      }
    )
end Popover
