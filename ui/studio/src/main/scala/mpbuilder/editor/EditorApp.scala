package mpbuilder.editor

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.editor.views.{EditorView, HomeView}
import mpbuilder.ui.kit.components.Button
import mpbuilder.ui.kit.components.Icons.Icon

/** Root of the Visual Editor: the home screen ("My designs" / templates) or the editing workspace. */
object EditorApp:

  def render(ctrl: EditorController, embedded: Boolean = false): HtmlElement =
    div(
      cls := (if embedded then "ve-root ve-embedded" else "ve-root"),
      child <-- ctrl.screen.map({
        case EditorScreen.Home    => HomeView.render(ctrl)
        case EditorScreen.Editing => EditorView.render(ctrl)
      }),
      child <-- ctrl.toast.signal.map({
        case None      => (emptyNode: Node)
        case Some(key) =>
          div(
            cls       := "mp-toast ve-toast",
            role      := "status",
            aria.live := "polite",
            span(child.text <-- ctrl.i18n.t(key)),
            Button.icon(Icon.Close, "Dismiss", ctrl.dismissToast).small.ui
          )
      })
    )
