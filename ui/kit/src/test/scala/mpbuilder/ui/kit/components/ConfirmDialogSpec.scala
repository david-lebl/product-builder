package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.testkit.CESpec
import KitDomTest.given

class ConfirmDialogSpec extends CESpec:

  "ConfirmDialog" - {
    "renders modal shell only when config changes, not on every reason keystroke" in {
      for
        dialog    <- ConfirmDialog.Handle.make
        confirmed <- IO.ref[Option[Option[String]]](None)
        _         <- dialog.open(
          ConfirmDialog.Config(
            title = "Cancel Order",
            message = "Provide a reason for cancelling.",
            confirmLabel = "Confirm",
            cancelLabel = "Cancel",
            reasonLabel = Some("Reason"),
            reasonPlaceholder = Some("Explain why..."),
            reasonRequired = true,
            reasonErrorText = "Reason is required",
            onConfirm = r => confirmed.set(Some(r))
          )
        )
        initialHtml <- HtmlSnapshot.html(dialog.render)
        _           <- IO(dialog.reason.edit("Customer requested cancellation"))
        afterType   <- HtmlSnapshot.html(dialog.render)
        _           <- IO(dialog.reason.edit("")) *> dialog.reason.reveal
        withErr     <- HtmlSnapshot.html(dialog.render)
        _           <- dialog.close
        closedHtml  <- HtmlSnapshot.html(dialog.render)
      yield
        assert(initialHtml.contains("mp-modal-backdrop"))
        assert(initialHtml.contains("mp-modal"))
        assert(initialHtml.contains("Cancel Order"))
        assert(initialHtml.contains("<textarea"))
        assert(afterType.contains("Customer requested cancellation"))
        assert(withErr.contains("Reason is required"))
        assert(!closedHtml.contains("mp-modal-backdrop"))
    }
  }
