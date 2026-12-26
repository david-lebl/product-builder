package mpbuilder.editor

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.ui.kit.components.ToastStack
import mpbuilder.editor.views.{EditorView, HomeView}

/** Root of the Visual Editor: the home screen ("My designs" / templates) or the editing workspace. */
object EditorApp:

  def render(ctrl: EditorController, embedded: Boolean = false): UI =
    div(
      cls := (if embedded then "ve-root ve-embedded" else "ve-root"),
      ctrl.screen.render {
        case EditorScreen.Home    => HomeView.render(ctrl)
        case EditorScreen.Editing => EditorView.render(ctrl)
      },
      ToastStack(ctrl.toast)(using ctrl.i18n)
    )
