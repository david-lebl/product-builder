package mpbuilder.ui.kit.components

import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.KitI18n
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

object ConfirmDialogSpec extends ZSpec:

  private def config(confirm: Option[String] => UIO[Unit]): ConfirmDialog.Config =
    ConfirmDialog.Config(
      title = "Cancel Order",
      message = "Provide a reason for cancelling.",
      confirmLabel = "Confirm",
      cancelLabel = "Back",
      tone = ConfirmDialog.DialogTone.Danger,
      onConfirm = confirm
    )

  "ConfirmDialog" - {
    "shows the dialog only while open, with the typed reason and its issue" in {
      given i18n: AppI18n[String] = KitI18n.make()
      val dialog                  = ConfirmDialog.Handle()
      for
        confirmed <- Ref.make[Option[Option[String]]](None)
        page      <- Dom.mount(dialog.render)
        closed0 = page.find("[role=dialog]")
        _ <- dialog.open(
          config(reason => confirmed.set(Some(reason))).copy(
            reasonLabel = Some("Reason"),
            reasonPlaceholder = Some("Explain why..."),
            reasonRequired = true
          )
        )
        initialHtml = page.html
        modal       = page.get("[role=dialog]")
        focused     = dom.document.activeElement.id
        _ <- page.fill("textarea", "Customer requested cancellation")
        afterType = page.html
        sameModal = page.get("[role=dialog]") eq modal
        _ <- page.fill("textarea", "")
        _ <- page.clickText("button", "Confirm")
        issue = page.get("#confirm-dialog-reason-error").textContent
        _ <- i18n.setLanguage("cs")
        czech = page.get("#confirm-dialog-reason-error").textContent
        notYet <- confirmed.get
        _      <- page.fill("textarea", "Duplicate order")
        _      <- page.clickText("button", "Confirm")
        done   <- confirmed.get
      yield
        assert(closed0.isEmpty)
        assert(initialHtml.contains("Cancel Order"))
        assert(focused == "confirm-dialog-reason")
        assert(afterType.contains("Customer requested cancellation"))
        assert(sameModal, "typing a reason does not re-render the dialog")
        assert(issue == "This field is required")
        assert(czech == "Toto pole je povinné")
        assert(notYet.isEmpty)
        assert(done == Some(Some("Duplicate order")))
        assert(page.find("[role=dialog]").isEmpty)
    }

    "focuses the harmless button of a dangerous question" in {
      given AppI18n[String] = KitI18n.make()
      val dialog            = ConfirmDialog.Handle()
      for
        confirmed <- Ref.make(0)
        page      <- Dom.mount(dialog.render)
        _         <- dialog.open(config(_ => confirmed.update(_ + 1)))
        danger = dom.document.activeElement.textContent
        _ <- dialog.open(config(_ => confirmed.update(_ + 1)).copy(tone = ConfirmDialog.DialogTone.Primary))
        plain = dom.document.activeElement.textContent
        _ <- page.clickText("button", "Confirm")
        n <- confirmed.get
      yield
        assert(danger == "Back")
        assert(plain == "Confirm")
        assert(n == 1)
        assert(page.find("[role=dialog]").isEmpty)
    }
  }
