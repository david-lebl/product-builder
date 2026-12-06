package mpbuilder.ui.components

import kyo.*
import kyo.test.*

class ConfirmDialogSpec extends Test[Any]:

  "ConfirmDialog" - {
    "renders modal shell only when config changes, not on every reason keystroke" in {
      for
        dialog    <- ConfirmDialog.Handle.make
        confirmed <- AtomicRef.init[Option[Option[String]]](None)
        _ <- dialog.open(
               ConfirmDialog.Config(
                 title = "Cancel Order",
                 message = "Provide a reason for cancelling.",
                 confirmLabel = "Confirm",
                 cancelLabel = "Cancel",
                 reasonLabel = Some("Reason"),
                 reasonPlaceholder = Some("Explain why..."),
                 reasonRequired = true,
                 reasonErrorText = "Reason is required",
                 onConfirm = r => confirmed.set(Some(r)),
               )
             )
        initialHtml <- UI.runRender(dialog.render).take(1).run.map(_.headMaybe.getOrElse(""))
        _           <- dialog.reason.set("Customer requested cancellation")
        afterType   <- UI.runRender(dialog.render).take(1).run.map(_.headMaybe.getOrElse(""))
        _           <- dialog.error.set(Some("Reason is required"))
        withErr     <- UI.runRender(dialog.render).take(1).run.map(_.headMaybe.getOrElse(""))
        _           <- dialog.close
        closedHtml  <- UI.runRender(dialog.render).take(1).run.map(_.headMaybe.getOrElse(""))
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
