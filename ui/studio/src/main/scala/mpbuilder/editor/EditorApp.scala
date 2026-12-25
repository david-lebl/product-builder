package mpbuilder.editor

import com.raquo.laminar.api.L.{Button as _, *, given}
import zio.*
import mpbuilder.ui.kit.reactive.*

import mpbuilder.ui.kit.components.ToastStack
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
      ToastStack(ctrl.toast)(using ctrl.i18n)
    )
