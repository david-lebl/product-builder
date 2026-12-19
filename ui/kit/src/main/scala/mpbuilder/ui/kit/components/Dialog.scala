package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{*, given}
import mpbuilder.ui.kit.components.Icons.Icon
import mpbuilder.ui.kit.i18n.{KitLabels, Locale}
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme.Palette.*
import zio.*

/** Unified modal dialog shell (`role="dialog"`, `aria-modal="true"`) with size presets, Escape-to-close, optional
  * backdrop click dismissal, and consistent header / scrollable body / footer slots.
  */
object Dialog:

  enum Size derives CanEqual:
    case Sm, Md, Lg, Fullscreen

    def cssClass: String = this match
      case Sm         => "mp-modal-sm"
      case Md         => ""
      case Lg         => "mp-modal-lg"
      case Fullscreen => "mp-modal-full"

  def render(
      open: Signal[Boolean],
      onClose: => UIO[Unit],
      title: Node,
      size: Size = Size.Md,
      closeOnBackdrop: Boolean = true,
      closeOnEscape: Boolean = true,
      showCloseButton: Boolean = true,
      headerLeading: Option[Node] = None,
      footer: Option[Node] = None,
      extraBackdropClass: String = "",
      extraModalClass: String = "",
      locale: Signal[Locale] = Val(Locale("en"))
  )(body: Mod[HtmlElement]*): Node =
    val backdropCls =
      if extraBackdropClass.isEmpty then "mp-modal-backdrop" else s"mp-modal-backdrop $extraBackdropClass"
    val modalCls =
      List("mp-modal", size.cssClass, extraModalClass).filter(_.nonEmpty).mkString(" ")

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
              cls                := modalCls,
              role               := "dialog",
              attr("aria-modal") := "true",
              tabIndex           := -1,
              div(
                cls := "mp-modal-header",
                div(
                  flexDirection.row,
                  alignItems := "center",
                  gap        := "10px",
                  minWidth   := "0",
                  headerLeading.getOrElse(emptyNode),
                  h3(margin := "0", fontSize := "18px", fontWeight := "800", color := ink, title)
                ),
                if showCloseButton then
                  button(
                    typ := "button",
                    cls := "mp-icon-btn mp-icon-btn-sm",
                    aria.label <-- locale.map(l => KitLabels.of(l).close),
                    onClick.run(onClose),
                    Icons(Icon.Close, 16)
                  )
                else emptyNode
              ),
              div(cls := "mp-modal-body", body),
              footer.map(f => div(cls := "mp-modal-footer", f)).getOrElse(emptyNode)
            )
          )
      }
    )
end Dialog
