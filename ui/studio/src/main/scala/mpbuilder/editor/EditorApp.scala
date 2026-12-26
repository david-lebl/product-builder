package mpbuilder.editor

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.editor.views.{EditorView, EditorWidgets, HomeView}

/** Root of the Visual Editor: the home screen ("My designs" / templates) or the editing workspace. */
object EditorApp:

  def render(ctrl: EditorController, embedded: Boolean = false): UI =
    div(
      cls := (if embedded then "ve-root ve-embedded" else "ve-root"),
      ctrl.screen.render {
        case EditorScreen.Home    => HomeView.render(ctrl)
        case EditorScreen.Editing => EditorView.render(ctrl)
      },
      ctrl.toast.render {
        case None      => (UI.empty: UI)
        case Some(key) =>
          div(
            cls       := "mp-toast ve-toast",
            role      := "status",
            aria.live := "polite",
            span(ctrl.i18n.t(key)),
            EditorWidgets.closeButton(ctrl.i18n, ctrl.dismissToast)(cls := "mp-toast-close")
          )
      }
    )
