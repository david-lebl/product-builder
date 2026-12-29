package mpbuilder.editor

import com.raquo.laminar.api.L.{*, given}
import mpbuilder.editor.views.{EditorView, HomeView}
import mpbuilder.ui.kit.components.ToastStack
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.i18n.AppI18n

/** Root of the Visual Editor: the home screen ("My designs" / templates) or the editing workspace. */
object EditorApp:

  def render(ctrl: EditorController, embedded: Boolean = false): HtmlElement =
    given AppI18n[?] = ctrl.i18n
    div(
      cls := (if embedded then "ve-root ve-embedded" else "ve-root"),
      ctrl.screen.render {
        case EditorScreen.Home    => HomeView.render(ctrl)
        case EditorScreen.Editing => EditorView.render(ctrl)
      },
      ctrl.confirm.render,
      ToastStack(ctrl.toast)
    )
