package mpbuilder.editor

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.editor.views.{EditorView, HomeView}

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
            button(cls := "mp-icon-btn mp-icon-btn-sm", aria.label := "Dismiss", onClick.run(ctrl.dismissToast), "×")
          )
      })
    )
