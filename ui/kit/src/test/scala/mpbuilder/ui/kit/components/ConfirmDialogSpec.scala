package mpbuilder.ui.kit.components

import kyo.*
import mpbuilder.ui.kit.form.*
import mpbuilder.ui.kit.i18n.AppI18n

class ConfirmDialogSpec extends KitTest:

  "ConfirmDialog asks for a required reason, then closes and passes it on" in {
    for
      given AppI18n[Locale] <- initI18n
      dialog                <- ConfirmDialog.Handle.make
      confirmed             <- AtomicRef.init[Option[Option[String]]](None)
      _                     <- dialog.open(
        ConfirmDialog.Config(
          title = "Cancel Order",
          message = "Provide a reason for cancelling.",
          confirmLabel = "Confirm",
          cancelLabel = "Keep it",
          tone = ButtonTone.Danger,
          reasonLabel = Some("Reason"),
          reasonRequired = true,
          reasonErrorText = "Reason is required",
          onConfirm = r => confirmed.set(Some(r))
        )
      )
      opened  <- html(dialog.render)
      _       <- dialog.confirm
      refused <- html(dialog.render)
      early   <- confirmed.get
      _       <- dialog.reason.edit(" Customer changed their mind ")
      _       <- dialog.confirm
      reason  <- confirmed.get
      closed  <- html(dialog.render)
    yield
      assert(opened.contains("Cancel Order") && opened.contains("<textarea") && opened.contains("mp-btn-danger"))
      assert(!opened.contains("Reason is required") && refused.contains("Reason is required"))
      assert(early == None)
      assert(reason == Some(Some("Customer changed their mind")))
      assert(!closed.contains("mp-dialog"))
  }

  "ConfirmDialog without a reason confirms at once" in {
    for
      given AppI18n[Locale] <- initI18n
      dialog                <- ConfirmDialog.Handle.make
      confirmed             <- AtomicRef.init[Option[Option[String]]](None)
      _                     <- dialog.open(
        ConfirmDialog.Config("Send?", "It goes out now.", "Send", "Back", onConfirm = r => confirmed.set(Some(r)))
      )
      _      <- dialog.confirm
      reason <- confirmed.get
    yield assert(reason == Some(None))
  }
end ConfirmDialogSpec
