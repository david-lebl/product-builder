package mpbuilder.admin

import mpbuilder.admin.TestPages.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import org.scalajs.dom
import zio.*

/** Forms of the mounted backoffice: inputs outlive typing and every refresh, issues come from the fields. */
object BackofficeFormsSpec extends ZSpec:

  private val orderId = OrderId.unsafe("ord-seed-0901")

  private def withApp[A](signIn: Boolean = true)(
      f: (BackofficeState, Dom.Page) => ZIO[Scope, Any, A]
  ): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _     <- ZIO.whenDiscard(signIn)(
        state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      )
      page   <- Dom.mount(BackofficeApp.render(state))
      result <- f(state, page)
    yield result

  private def refreshEverything(state: BackofficeState): UIO[Unit] =
    state.refreshDashboard *> state.refreshOrders *> state.refreshCurrentRoute *> state.showToast("Something happened")

  /** Types into `selector`, refreshes everything, and expects the same element with the same text. */
  private def survives(state: BackofficeState, page: Dom.Page, selector: String, text: String): UIO[Unit] =
    for
      _      <- page.fill(selector, text)
      before <- ZIO.succeed(page.get(selector))
      _      <- refreshEverything(state)
      _      <- page.fill(selector, s"$text!")
      _      <- page.fill(selector, text)
    yield
      assert(page.get(selector) eq before, selector)
      assert(before.asInstanceOf[dom.HTMLInputElement].value == text, selector)

  "Backoffice forms" - {
    "sign-in reports the issue at its field, translates it, and says when the password is wrong" in {
      withApp(signIn = false) { (state, page) =>
        for
          _ <- page.fill("#staff-email", "nobody")
          input = page.get("#staff-email")
          _ <- page.fill("#staff-password", "")
          _ <- page.click("button[type=submit]")
          focused = page.focusedId
          en      = page.text
          _ <- state.setLanguage(Language.Cs)
          cs = page.text
          _ <- state.setLanguage(Language.En)
          _ <- page.fill("#staff-email", "admin@printshop.cz")
          _ <- page.fill("#staff-password", "wrong-password")
          _ <- page.click("button[type=submit]")
          wrong = page.text
          same  = page.get("#staff-email") eq input
          _    <- page.fill("#staff-password", "staff1234")
          _    <- page.click("button[type=submit]")
          auth <- state.auth.get
        yield
          assert(focused == "staff-email")
          assert(en.contains("valid email"), en)
          assert(cs.contains("platný e-mail"), cs)
          assert(wrong.contains("Email or password is not correct."), wrong)
          assert(same)
          assert(auth.isDefined)
      }
    }

    "inputs of every page survive typing, refreshes and toasts" in {
      withApp() { (state, page) =>
        for
          _ <- state.navigate(AdminRoute.Orders)
          _ <- survives(state, page, "#orders-intake-search", "print")
          _ <- state.navigate(AdminRoute.OrderDetail(orderId))
          _ <- survives(state, page, "#order-note", "Call the customer")
          _ <- state.navigate(AdminRoute.Pricing)
          _ <- state.pricingFocusTab.set("simulator")
          _ <- survives(state, page, "#simulator-promo", "SAVE10")
          _ <- state.navigate(AdminRoute.StaffAndSettings)
          _ <- survives(state, page, "#staff-new-name", "Jana Nová")
        yield ()
      }
    }

    "an order line editor keeps its input and saves what was typed" in {
      withApp() { (state, page) =>
        for
          _ <- state.navigate(AdminRoute.OrderDetail(orderId))
          _ <- page.clickText("button", "Edit")
          focused = page.focusedId
          _ <- page.fill("#order-line-1-quantity", "")
          input = page.get("#order-line-1-quantity")
          _ <- page.click("form button[type=submit]")
          stillOpen = page.find("#order-line-1-quantity").exists(_ eq input)
          invalid   = page.all("[aria-invalid=true]").map(_.id)
          _ <- page.fill("#order-line-1-quantity", "750")
          _ <- state.refreshOrderDetail(orderId)
          kept = page.get("#order-line-1-quantity") eq input
          _     <- page.fill("#order-line-1-note", "Pantone 286 C")
          _     <- page.click("form button[type=submit]")
          order <- state.selectedOrder.get
        yield
          assert(focused == "order-line-1-quantity")
          assert(stillOpen && kept)
          assert(invalid == List("order-line-1-quantity"))
          assert(order.exists(_.lines.head.runQuantity.value == 750))
          assert(order.exists(_.lines.head.specNote.contains("Pantone 286 C")))
          assert(page.find("#order-line-1-quantity").isEmpty)
      }
    }

    "a new staff account whose email is taken is refused at the field; the form clears only once it is created" in {
      withApp() { (state, page) =>
        for
          _      <- state.navigate(AdminRoute.StaffAndSettings)
          _      <- page.fill("#staff-new-name", "Jana Nová")
          _      <- page.fill("#staff-new-email", "manager@printshop.cz")
          _      <- page.fill("#staff-new-password", "secret-password")
          _      <- page.click("form button[type=submit]")
          name   <- ZIO.succeed(page.get("#staff-new-name").asInstanceOf[dom.HTMLInputElement])
          kept   <- ZIO.succeed(name.value)
          bad    <- ZIO.succeed(page.all("[aria-invalid=true]").map(_.id))
          before <- state.staffMembers.get
          _      <- page.fill("#staff-new-email", "jana@printshop.cz")
          _      <- page.click("form button[type=submit]")
          after  <- state.staffMembers.get
        yield
          assert(kept == "Jana Nová")
          assert(bad == List("staff-new-email"))
          assert(after.size == before.size + 1)
          assert(name.value.isEmpty)
      }
    }
  }
