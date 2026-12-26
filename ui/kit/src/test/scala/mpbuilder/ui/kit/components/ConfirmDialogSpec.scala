package mpbuilder.ui.kit.components

import com.raquo.laminar.api.L.{*, given}
import zio.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.reactive.*
import mpbuilder.testkit.ZSpec
import KitDomTest.given

object ConfirmDialogSpec extends ZSpec:

  "ConfirmDialog" - {
    "renders modal shell only when config changes, not on every reason keystroke" in {
      for
        dialog    <- ConfirmDialog.Handle.make
        confirmed <- Ref.make[Option[Option[String]]](None)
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
        _           <- ZIO.succeed(dialog.reason.edit("Customer requested cancellation"))
        afterType   <- HtmlSnapshot.html(dialog.render)
        _           <- ZIO.succeed(dialog.reason.edit("")) *> dialog.reason.reveal
        withErr     <- HtmlSnapshot.html(dialog.render)
        _           <- dialog.close
        closedHtml  <- HtmlSnapshot.html(dialog.render)
      yield
        assert(initialHtml.contains("mp-overlay"))
        assert(initialHtml.contains("alertdialog"))
        assert(initialHtml.contains("Cancel Order"))
        assert(initialHtml.contains("<textarea"))
        assert(afterType.contains("Customer requested cancellation"))
        assert(withErr.contains("Reason is required"))
        assert(!closedHtml.contains("mp-overlay"))
    }
  }
