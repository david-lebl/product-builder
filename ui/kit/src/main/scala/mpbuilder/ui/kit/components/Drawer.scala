package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.*
import zio.*

/** Slide-over drawer / bottom sheet (`Right`, `Left`, or `Bottom`) with Escape & backdrop dismissal, mobile grabber,
  * pinned header, scrollable body, and optional pinned footer.
  */
object Drawer:

  enum Placement derives CanEqual:
    case Right, Left, Bottom

    def backdropClass: String = this match
      case Right  => "mp-drawer-backdrop"
      case Left   => "mp-drawer-backdrop mp-drawer-backdrop-left"
      case Bottom => "mp-drawer-backdrop mp-drawer-backdrop-bottom"

    def panelClass: String = this match
      case Right  => "mp-drawer mp-drawer-panel"
      case Left   => "mp-drawer mp-drawer-panel mp-drawer-panel-left"
      case Bottom => "mp-drawer mp-drawer-panel mp-drawer-panel-bottom"

  def render(
      open: Signal[Boolean],
      onClose: => UIO[Unit],
      title: Node,
      placement: Placement = Placement.Right,
      headerLeading: Option[Node] = None,
      footer: Option[Node] = None,
      closeOnBackdrop: Boolean = true,
      closeOnEscape: Boolean = true,
      extraBackdropClass: String = "",
      extraPanelClass: String = "",
      locale: Signal[Locale] = Val(Locale("en"))
  )(body: Mod[HtmlElement]*): Node =
    val backdropCls =
      List("mp-backdrop", placement.backdropClass, extraBackdropClass).filter(_.nonEmpty).mkString(" ")
    val panelCls =
      List(placement.panelClass, extraPanelClass).filter(_.nonEmpty).mkString(" ")

    div(
      display.contents,
      child <-- open.map { isOpen =>
        if !isOpen then emptyNode
        else
          div(
            cls := backdropCls,
            if closeOnBackdrop then
              onClick.filter(e => e.target == e.currentTarget).run(onClose)
            else emptyMod,
            if closeOnEscape then
              onKeyDown.runWith(ev => if ev.key == "Escape" then onClose else ZIO.unit)
            else emptyMod,
            div(
              cls                := panelCls,
              role               := "dialog",
              attr("aria-modal") := "true",
              tabIndex           := -1,
              div(cls := "mp-drawer-grabber", aria.hidden := true),
              div(
                cls := "mp-drawer-header",
                div(
                  rowSm,
                  headerLeading.getOrElse(emptyNode),
                  h2(sectionTitle, margin := "0", title)
                ),
                button(
                  typ := "button",
                  cls := "mp-icon-btn mp-icon-btn-sm",
                  aria.label <-- locale.map(l => KitLabels.of(l).close),
                  onClick.run(onClose),
                  Icons(Icon.Close, 17)
                )
              ),
              div(cls := "mp-drawer-body", body),
              footer.map(f => div(cls := "mp-drawer-footer", f)).getOrElse(emptyNode)
            )
          )
      }
    )
end Drawer
