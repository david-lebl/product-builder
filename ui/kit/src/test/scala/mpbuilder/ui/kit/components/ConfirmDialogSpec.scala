package mpbuilder.ui.kit.components

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.testkit.Dom
import zio.*

object ConfirmDialogSpec extends ZSpec:

  "ConfirmDialog" - {
    "renders the modal shell only while open, with the typed reason and its error" in {
      val dialog = ConfirmDialog.Handle()
      for
        confirmed <- Ref.make[Option[Option[String]]](None)
        page      <- Dom.mount(dialog.render)
        closed0 = page.html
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
            onConfirm = r => confirmed.set(Some(r))
          )
        )
        initialHtml = page.html
        modal       = page.get(".mp-modal")
        _ <- page.fill("textarea", "Customer requested cancellation")
        afterType = page.html
        sameModal = page.get(".mp-modal") eq modal
        _ <- page.fill("textarea", "")
        _ <- page.clickText("button", "Confirm")
        withErr = page.html
        notYet <- confirmed.get
        _      <- page.fill("textarea", "Duplicate order")
        _      <- page.clickText("button", "Confirm")
        done   <- confirmed.get
        closedHtml = page.html
      yield
        assert(!closed0.contains("mp-modal-backdrop"))
        assert(initialHtml.contains("mp-modal-backdrop"))
        assert(initialHtml.contains("Cancel Order"))
        assert(initialHtml.contains("<textarea"))
        assert(afterType.contains("Customer requested cancellation"))
        assert(sameModal, "typing a reason does not re-render the modal")
        assert(withErr.contains("Reason is required"))
        assert(notYet.isEmpty)
        assert(done == Some(Some("Duplicate order")))
        assert(!closedHtml.contains("mp-modal-backdrop"))
    }
  }
