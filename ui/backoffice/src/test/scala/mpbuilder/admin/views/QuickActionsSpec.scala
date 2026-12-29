package mpbuilder.admin.views

import zio.*
import mpbuilder.admin.{BackofficeApp, TestFiles}
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.customers.{CustomerStatus, PaymentTerms}
import mpbuilder.customers.demo.SampleCustomers
import mpbuilder.ordering.{OrderActor, OrderStatus, OrderStatusEvent, OrderStatusKind, OrderView}
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.shared.Effects.*
import mpbuilder.testkit.ZSpec
import mpbuilder.ui.kit.components.StepState
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.testkit.Dom
import mpbuilder.ui.testkit.Dom.Page
import org.scalajs.dom

/** The ways through the backoffice, clicked in the whole app: questions before what cannot be taken back, figures that
  * open what they count, links between orders and customers, and details on the whole page.
  */
object QuickActionsSpec extends ZSpec:

  private def withApp[A](route: AdminRoute)(f: (BackofficeState, Page) => ZIO[Scope, Any, A]): ZIO[Scope, Any, A] =
    for
      rt    <- SampleShowcaseRuntime.make()
      i18n  <- AdminTranslations.init(Language.En)
      state <- BackofficeState.init(rt.backoffice, i18n)(TestFiles.staff(rt.backoffice), TestFiles.links)
      _     <- state.login(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
      _     <- state.navigate(route)
      page  <- Dom.mount(BackofficeApp.render(state))
      res   <- f(state, page)
    yield res

  private val dialog  = "[role=alertdialog]"
  private val content = ".mp-admin-content"

  extension (page: Page)
    private def dialogText: String               = page.find(dialog).fold("")(_.textContent)
    private def answer(button: String)           = page.clickText(s"$dialog button", button)
    private def tab(name: String): UIO[Unit]     = page.clickText("[role=tab]", name)
    private def crumbs: String                   = page.get("nav.mp-crumbs").textContent
    private def rowsShown: Int                   = page.all(".mp-dt-table tbody tr").size
    private def openRow(text: String): UIO[Unit] = page.clickText(".mp-dt-table tbody tr", text)
    private def menuItems: List[String]          = page.all("[role=menuitem]").map(_.textContent)

  private def currencyValue(page: Page, name: String): String =
    page
      .all("#adm-sim-currency option")
      .find(_.textContent == name)
      .getOrElse(throw new AssertionError(s"no $name"))
      .asInstanceOf[dom.HTMLOptionElement]
      .value

  private val order2 = OrderId.unsafe("ord-seed-0902")

  "Destructive actions ask first" - {
    "a pickup location and a courier are deleted only once confirmed" in {
      withApp(AdminRoute.StaffAndSettings) { (state, page) =>
        def places   = state.deliverySettings.get.map(_.toList.flatMap(_.pickupLocations))
        def couriers = state.deliverySettings.get.map(_.toList.flatMap(_.couriersByCurrency.values.flatten))
        for
          _      <- page.tab("Pickup & Couriers")
          before <- places
          _      <- page.clickText(s"$content button", "Delete")
          asked = page.dialogText
          _     <- page.answer("Cancel")
          kept  <- places
          _     <- page.clickText(s"$content button", "Delete")
          _     <- page.answer("Delete")
          after <- places
          // The remaining delete buttons, the last one being a courier's
          had <- couriers
          _   <- ZIO.succeed(page.all(s"$content button").filter(_.textContent == "Delete").last.click()) *> Dom.idle
          text = page.dialogText
          same <- couriers
          _    <- page.answer("Delete")
          left <- couriers
        yield
          assert(asked.contains("Delete Pickup Location") && asked.contains(before.head.name(Language.En)))
          assert(kept == before && after == before.tail)
          assert(text.contains("Delete Courier Option") && same == had && left.size == had.size - 1)
          assert(page.find(dialog).isEmpty)
      }
    }

    "a staff member is deactivated once confirmed, and activated again at once" in {
      withApp(AdminRoute.StaffAndSettings) { (state, page) =>
        def inactive = state.staffMembers.get.map(_.count(!_.isActive))
        // The own account is not the one to try this on
        def button(label: String) = ZIO.succeed(
          page.all(s"$content button").filter(_.textContent == label).last.click()
        ) *> Dom.idle
        for
          before <- inactive
          _      <- button("Deactivate")
          asked = page.dialogText
          open <- inactive
          _    <- page.answer("Deactivate")
          off  <- inactive
          _    <- button("Activate")
          on   <- inactive
        yield
          assert(asked.contains("Deactivate Staff Member") && open == before)
          assert(off == before + 1 && on == before)
      }
    }

    "a catalog item is disabled once confirmed, and enabled again at once (EN & CS)" in {
      withApp(AdminRoute.Catalog) { (state, page) =>
        def disabled = state.catalog.get.map(_.toList.flatMap(_.categories.values).filterNot(_.enabled).map(_.id))
        for
          before <- disabled
          _      <- page.click(".mp-dt-table tbody tr")
          _      <- page.clickText(".mp-detail-head button", "Disable")
          asked = page.dialogText
          open <- disabled
          _    <- state.setLanguage(Language.Cs)
          cs = page.dialogText
          _   <- state.setLanguage(Language.En)
          _   <- page.answer("Disable")
          off <- disabled
          _   <- page.clickText(".mp-detail-head button", "Enable")
          on  <- disabled
        yield
          assert(asked.contains("customers can no longer choose it") && open == before)
          assert(cs.contains("Zakázat položku katalogu") && !cs.contains("‹"))
          assert(off.size == before.size + 1 && on == before)
      }
    }
  }

  "Figures of the dashboard open what they count" - {
    "each order figure filters the queue; the whole queue has no filter" in {
      withApp(AdminRoute.Dashboard) { (state, page) =>
        val figures = List(
          "Needs Intake Review" -> Set(
            OrderStatusKind.Placed,
            OrderStatusKind.AwaitingPayment,
            OrderStatusKind.Confirmed
          ),
          "Awaiting Payment" -> Set(OrderStatusKind.AwaitingPayment),
          "In Progress"      -> Set(OrderStatusKind.InProduction),
          "On Hold"          -> Set(OrderStatusKind.OnHold)
        )
        for
          _     <- state.navigate(AdminRoute.Orders) *> state.putOrderOnHold(order2, "Waiting for data")
          _     <- state.ordersTable.update(_.copy(search = "nothing like this", selectedKey = Some(order2)))
          shown <- ZIO.foreach(figures) { (label, kinds) =>
            for
              _     <- state.navigate(AdminRoute.Dashboard)
              count <- ZIO.succeed(page.all(".mp-kpi").find(_.textContent.contains(label)).get)
              number = count.querySelector(".mp-kpi-number").textContent.toInt
              _      <- page.clickText(".mp-kpi", label)
              route  <- state.route.get
              table  <- state.ordersTable.get
              orders <- state.orders.get
            yield
              assert(route == AdminRoute.Orders)
              assert(table.activeFilters == Map("status" -> kinds.map(_.toString)))
              assert(table.search.isEmpty && table.selectedKey.isEmpty)
              assert(orders.count(o => kinds(o.status.kind)) == number)
              // An empty table has one row that says so
              assert(if number == 0 then page.text.contains("No orders match") else page.rowsShown == number)
              number
          }
          _   <- state.navigate(AdminRoute.Dashboard)
          _   <- page.clickText("button", "Open Order Queue")
          all <- state.orders.get
        yield
          assert(shown.last == 1)
          assert(page.rowsShown == all.size.min(10))
      }
    }

    "pending approvals open the customers that wait for one" in {
      withApp(AdminRoute.Dashboard) { (state, page) =>
        for
          _     <- page.clickText(".mp-kpi", "Pending B2B")
          route <- state.route.get
          all   <- state.customers.get
        yield
          val pending = all.count(_.status == CustomerStatus.PendingApproval)
          assert(route == AdminRoute.Customers)
          assert(pending > 0 && page.rowsShown == pending)
      }
    }

    "the queue can be filtered by orders just placed" in {
      withApp(AdminRoute.Orders) { (state, page) =>
        for
          orders <- state.orders.get
          _      <- state.orders.set(orders.head.copy(status = OrderStatus.Placed) :: orders.tail)
          _      <- state.ordersTable.update(_.copy(activeFilters = Map("status" -> Set("Placed"))))
        yield assert(page.rowsShown == 1 && page.text.contains(orders.head.orderNumber.value))
      }
    }
  }

  "An order" - {
    "has a way back to the queue in the topbar" in {
      withApp(AdminRoute.OrderDetail(order2)) { (state, page) =>
        val shown = page.crumbs
        for
          _     <- page.clickText(".mp-crumb-link", "Orders")
          route <- state.route.get
        yield
          assert(shown == "Orders#ORD-2026-0902")
          assert(route == AdminRoute.Orders && page.crumbs == "Order Intake" && page.find(".mp-crumb-link").isEmpty)
      }
    }

    "opens its customer, again after another one was open" in {
      withApp(AdminRoute.Customers) { (state, page) =>
        for
          customers <- state.customers.get
          orders    <- state.orders.get
          order = orders.find(_.customer.customerId.contains(SampleCustomers.printShopProId)).get
          other = customers.find(_.id == SampleCustomers.pendingCoId).get
          _     <- state.openCustomer(other.id)
          _     <- page.tab("Pricing & Terms")
          _     <- state.navigate(AdminRoute.OrderDetail(order.id))
          _     <- page.clickText(s"$content button", order.customer.fullName.value)
          route <- state.route.get
        yield
          assert(route == AdminRoute.Customers)
          assert(page.get(".mp-dt-detail-title").textContent.contains(SampleCustomers.printShopProId.value))
          assert(!page.get(".mp-dt-detail-pane").textContent.contains(other.id.value))
          // The terms on the open tab are this customer's, too
          val terms = customers.find(_.id == SampleCustomers.printShopProId).get.paymentTerms
          val days  = page.get("#cust-terms-days").asInstanceOf[dom.HTMLInputElement].value
          assert(terms match
            case PaymentTerms.NetInvoice(due, _) => days == due.toString
            case PaymentTerms.PrepaidOnly        => false)
      }
    }

    "keeps the usual artwork actions in sight and the others in a menu" in {
      withApp(AdminRoute.OrderDetail(order2)) { (state, page) =>
        for
          _ <- page.clickText("[aria-haspopup=menu]", "More actions")
          items = page.menuItems
          _ <- page.clickText("[role=menuitem]", "Revision History")
          _ <- page.clickText("[aria-haspopup=menu]", "More actions")
          again = page.menuItems
          _ <- page.clickText("[role=menuitem]", "Reject Artwork")
        yield
          def offers(name: String) = items.exists(_.contains(name))
          assert(offers("Re-run Preflight") && offers("Upload Prepress Fix") && offers("Reject Artwork"))
          assert(again.contains("Hide Revision History"))
          assert(!page.all(".mp-action-bar button").exists(_.textContent.contains("Re-run Preflight")))
          assert(page.dialogText.contains("Rejection reason"))
      }
    }

    "shows how far it is, also when it stopped" in {
      withApp(AdminRoute.OrderDetail(order2)) { (state, page) =>
        def at(o: OrderView, now: OrderStatus, before: OrderStatus*): Seq[StepState] =
          val events = before.map(s => OrderStatusEvent(None, s, OrderActor.System, None, o.placedAt)).toList
          OrderProgress.steps(o.copy(status = now, statusHistory = events), Language.En).map(_.state)
        val reason = NonEmptyString.unsafe("why")
        import OrderStatus.*
        import StepState.{Current, Done, Failed, Upcoming, Waiting}
        for o <- state.selectedOrder.get.map(_.get)
        yield
          assert(page.all(".mp-step").size == 6 && page.find(".mp-step[aria-current=step]").isDefined)
          assert(at(o, AwaitingPayment) == Seq(Current) ++ Seq.fill(5)(Upcoming))
          assert(at(o, InProduction) == Seq(Done, Done, Current, Upcoming, Upcoming, Upcoming))
          assert(at(o, Completed) == Seq.fill(6)(Done))
          val held = Seq(Placed, Accepted, InProduction, OnHold(reason))
          assert(at(o, OnHold(reason), held*) == Seq(Done, Done, Waiting, Upcoming, Upcoming, Upcoming))
          assert(
            at(o, Cancelled(reason), Placed, Accepted, OnHold(reason), Cancelled(reason)) ==
              Seq(Done, Failed, Upcoming, Upcoming, Upcoming, Upcoming)
          )
      }
    }
  }

  "The detail on the whole page" - {
    "shows a customer without the list, until the way back or another customer" in {
      withApp(AdminRoute.Customers) { (state, page) =>
        for
          _ <- state.openCustomer(SampleCustomers.printShopProId)
          _ <- page.clickText(".mp-dt-detail-actions button", "Full View")
          full = page.find(".mp-dt-table").isEmpty && page.find(".mp-kpi-row").isDefined
          _ <- page.clickText(s"$content button", "Back to list")
          back = page.find(".mp-dt-table").isDefined && page.find(".mp-dt-detail-pane").isDefined
          _ <- page.clickText(".mp-dt-detail-actions button", "Full View")
          _ <- state.openCustomer(SampleCustomers.pendingCoId)
        yield
          assert(full && back)
          assert(page.get(".mp-dt-detail-title").textContent.contains(SampleCustomers.pendingCoId.value))
      }
    }

    "keeps what is typed into an agreement, which is saved and not created there" in {
      withApp(AdminRoute.Pricing) { (state, page) =>
        def submits = page.all(s"$content button[type=submit]").map(_.textContent)
        def input   = page.get("#agr-edit-global")
        for
          _ <- page.tab("Agreements")
          _ <- page.clickText(s"$content button", "Create Agreement")
          creating = submits
          _ <- page.click(".mp-dt-table tbody tr")
          _ <- page.clickText(".mp-dt-detail-pane button", "Edit Agreement")
          _ <- page.fill("#agr-edit-global", "17")
          before = input
          _ <- page.clickText(".mp-dt-detail-actions button", "Full View")
          full    = page.find(".mp-dt-table").isEmpty
          same    = (input eq before) && page.html.contains("value=\"17\"")
          editing = submits
          _     <- page.clickText(s"$content button", "Save Agreement")
          saved <- state.agreements.get
        yield
          assert(creating == List("Create Agreement"))
          assert(full && same && editing == List("Save Agreement"))
          assert(saved.exists(_.globalDiscount.exists(_.value == BigDecimal(17))))
      }
    }

    "is there for promo codes and pricelist entries" in {
      withApp(AdminRoute.Pricing) { (state, page) =>
        ZIO
          .foreach(List("promos", "pricelists")) { tab =>
            for
              _ <- state.pricingFocusTab.set(tab)
              _ <- page.click(".mp-dt-table tbody tr")
              _ <- page.clickText(".mp-dt-detail-actions button", "Full View")
            yield page.find(".mp-dt-table").isEmpty && page.find(".mp-detail-head").isDefined
          }
          .map(full => assert(full.forall(identity)))
      }
    }
  }

  "The margin simulator offers EUR and says when it has no prices" in {
    withApp(AdminRoute.Pricing) { (state, page) =>
      for
        _      <- page.fill("#adm-sim-currency", currencyValue(page, "EUR"))
        _      <- page.clickText(s"$content button[type=submit]", "")
        lists  <- state.pricelists.get
        banner <- state.errorBanner.get
      yield assert(lists.exists(_.currency == Currency.EUR) || banner.exists(_.contains("EUR")))
    }
  }

  "While data loads, every page shows a placeholder that says so (EN & CS)" in {
    withApp(AdminRoute.Dashboard) { (state, page) =>
      def labels = page.all("[role=status][aria-busy=true]").map(_.textContent)
      def on(route: AdminRoute, prepare: UIO[Unit] = ZIO.unit): UIO[(List[String], List[String])] =
        for
          _  <- state.route.set(route) *> prepare
          en <- ZIO.succeed(labels)
          _  <- state.setLanguage(Language.Cs)
          cs <- ZIO.succeed(labels)
          _  <- state.setLanguage(Language.En)
        yield (en, cs)
      for
        _     <- state.dashboard.set(None) *> state.catalog.set(None) *> state.selectedOrder.set(None)
        _     <- state.deliverySettings.set(None)
        dash  <- on(AdminRoute.Dashboard)
        order <- on(AdminRoute.OrderDetail(order2))
        cat   <- on(AdminRoute.Catalog)
        price <- on(AdminRoute.Pricing)
        deliv <- on(AdminRoute.StaffAndSettings, page.tab("Pickup & Couriers"))
        bank  <- on(AdminRoute.StaffAndSettings, page.tab("Bank QR Accounts"))
      yield
        assert(dash == (List("Loading dashboard…"), List("Načítání přehledu…")))
        assert(order == (List("Loading order…"), List("Načítání objednávky…")))
        assert(cat == (List("Loading catalog…"), List("Načítání katalogu…")) && price == cat)
        assert(deliv == (List("Loading settings…"), List("Načítání nastavení…")))
        assert(bank == (List("Loading bank accounts…"), List("Načítání bankovních účtů…")))
    }
  }
end QuickActionsSpec
