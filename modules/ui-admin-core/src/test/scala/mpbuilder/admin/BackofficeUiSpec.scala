package mpbuilder.admin

import kyo.*
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.admin.state.{AdminRoute, BackofficeState, StaffArtworkSlot}
import mpbuilder.ui.files.{BrowserPickedFile, UploadIssue, UploadState}
import mpbuilder.admin.theme.AdminTheme
import mpbuilder.backoffice.{BackofficeFacade, MarginSimulationCmd}
import mpbuilder.customers.*
import mpbuilder.identity.SessionToken
import mpbuilder.identity.sample.InMemoryOtpInbox
import mpbuilder.ordering.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.i18n.AppI18n
import mpbuilder.ui.storefront.{AppRoute, StorefrontState}
import kyo.test.*

class BackofficeUiSpec extends Test[Any]:

  private def withSharedClients[A](
      f: (StorefrontFacade, BackofficeClient) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    SampleShowcaseRuntime.make().map { rt =>
      f(rt.storefront, BackofficeClient.fromFacade(rt.backoffice))
    }

  private def renderHtml(ui: UI, i18n: AppI18n): String < Async =
    I18n.let(i18n.handle) {
      UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse(""))
    }

  "Kyo UI Backoffice & Unified Demo Spec" - {
    "AdminTheme stylesheet emits responsive breakpoints and backoffice layout rules" in {
      val css = AdminTheme.adminStylesheet.render
      assert(css.contains("@media (max-width: 960px)"))
      assert(css.contains("@media (max-width: 640px)"))
      assert(css.contains(".mp-admin-shell"))
      assert(css.contains(".mp-admin-sidebar"))
      assert(css.contains(".mp-kpi-grid"))
      assert(css.contains(".mp-timeline"))
    }

    "AdminTheme document CSS pins DataTable views to the viewport with an internally scrolling table" in {
      val css = AdminTheme.documentCss
      assert(css.contains(".mp-admin-workspace:has(.mp-dt-root){height:100vh"))
      assert(css.contains(".mp-dt-table-scroll{flex:1 1 0;min-height:0;overflow:auto}"))
      assert(css.contains(".mp-dt-th{position:sticky;top:0"))
      assert(css.contains("max-width:2400px"))
    }

    "AdminRoute hash routing round-trips both unified (#/admin/...) and standalone (#/...) prefixes" in {
      val ordId  = OrderId.unsafe("ord-seed-0901")
      val routes = List(
        AdminRoute.Dashboard,
        AdminRoute.Orders,
        AdminRoute.OrderDetail(ordId),
        AdminRoute.Catalog,
        AdminRoute.Pricing,
        AdminRoute.Customers,
        AdminRoute.StaffAndSettings
      )
      assert(
        routes.forall(r => AdminRoute.fromHash(AdminRoute.toHash(r, "#/admin"), requireAdminPrefix = true).contains(r))
      )
      assert(routes.forall(r => AdminRoute.fromHash(AdminRoute.toHash(r, "#"), requireAdminPrefix = false).contains(r)))
      assert(AdminRoute.fromHash("#/catalog", requireAdminPrefix = true).isEmpty)
      assert(AdminRoute.fromHash("#/admin", requireAdminPrefix = true).contains(AdminRoute.Dashboard))
    }

    "AdminTranslations renders EN & CS cleanly with zero missing-key markers" in {
      locally {
        for
          i18n    <- AdminTranslations.init(Language.En)
          enDash  <- I18n.let(i18n.handle)(i18n.now("adm-dash-title"))
          enBrand <- I18n.let(i18n.handle)(i18n.now("brand-name"))
          _       <- i18n.setLanguage(Language.Cs)
          csDash  <- I18n.let(i18n.handle)(i18n.now("adm-dash-title"))
          csOrd   <- I18n.let(i18n.handle)(i18n.now("adm-nav-orders"))
        yield {
          assert(enBrand == "PrintCraft Studio")
          assert(enDash == "Operations Dashboard")
          assert(csDash == "Provozní přehled")
          assert(csOrd == "Příjem objednávek")
          assert(!enDash.contains("‹") && !csDash.contains("‹"))
        }
      }
    }

    "Backoffice shell shows the network progress bar only while requests are in flight (EN/CS)" in {
      withSharedClients { (_, boClient) =>
        for
          i18n    <- AdminTranslations.init(Language.En)
          state   <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          counter <- Signal.initRef(0)
          ui      <- I18n.let(i18n.handle)(BackofficeApp.render(state, networkActivity = Some(counter)))
          idle    <- renderHtml(ui, i18n)
          _       <- counter.set(1)
          busyEn  <- renderHtml(ui, i18n)
          _       <- i18n.setLanguage(Language.Cs)
          busyCs  <- renderHtml(ui, i18n)
          _       <- counter.set(0)
          done    <- renderHtml(ui, i18n)
        yield
          assert(!idle.contains("mp-net-bar"))
          assert(
            busyEn.contains("mp-net-bar") && busyEn.contains("role=\"progressbar\"") && busyEn.contains("Loading…")
          )
          assert(busyCs.contains("Načítání…") && !busyCs.contains("‹") && !busyCs.contains("›"))
          assert(!done.contains("mp-net-bar"))
      }
    }

    "Staff login gate, RBAC read-only Prepress view, and full Admin EN/CS views render cleanly" in {
      withSharedClients { (_, boClient) =>
        for
          i18n      <- AdminTranslations.init(Language.En)
          state     <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          ui        <- I18n.let(i18n.handle)(BackofficeApp.render(state))
          loginHtml <- renderHtml(ui, i18n)
          // Log in as Prepress (read-only intake/management)
          prepress  <- I18n.let(i18n.handle)(state.login("prepress@printshop.cz", "staff1234"))
          _         <- I18n.let(i18n.handle)(state.navigate(AdminRoute.Orders))
          queueHtml <- renderHtml(ui, i18n)
          _         <- I18n.let(i18n.handle)(state.navigate(AdminRoute.OrderDetail(OrderId.unsafe("ord-seed-0902"))))
          prepHtml  <- renderHtml(ui, i18n)
          _         <- I18n.let(i18n.handle)(state.logout)
          // Log in as Admin
          admin      <- I18n.let(i18n.handle)(state.login("admin@printshop.cz", "staff1234"))
          _          <- I18n.let(i18n.handle)(state.navigate(AdminRoute.Dashboard))
          dashEnHtml <- renderHtml(ui, i18n)
          _          <- I18n.let(i18n.handle)(state.setLanguage(Language.Cs))
          dashCsHtml <- renderHtml(ui, i18n)
        yield {
          assert(loginHtml.contains("Staff Backoffice Sign In"))
          assert(loginHtml.contains("admin@printshop.cz"))
          assert(!loginHtml.contains("‹") && !loginHtml.contains("›"))
          assert(prepress.isRight)
          assert(prepHtml.contains("Read-only Intake (Prepress)"))
          // Intake queue flags orders with customer instructions and offers a filter for them
          assert(queueHtml.contains("Customer instructions · 1"))
          assert(queueHtml.contains("With instructions"))
          // Seeded ORD-2026-0902 carries customer production instructions on its line
          assert(prepHtml.contains("Customer production instructions"))
          assert(prepHtml.contains("Pantone 286 C"))
          assert(!prepHtml.contains("‹") && !prepHtml.contains("›"))
          assert(admin.isRight)
          assert(dashEnHtml.contains("Operations Dashboard"))
          assert(dashEnHtml.contains("ORD-2026-0901"))
          assert(!dashEnHtml.contains("‹") && !dashEnHtml.contains("›"))
          assert(dashCsHtml.contains("Provozní přehled"))
          assert(dashCsHtml.contains("Příjem objednávek"))
          assert(!dashCsHtml.contains("‹") && !dashCsHtml.contains("›"))
        }
      }
    }

    "Unified E2E: Storefront checkout lands live in Backoffice Order Intake, flows to Completed, and reflects back in Storefront" in {
      withSharedClients { (sfClient, boClient) =>
        for
          i18n <- AdminTranslations.init(Language.En)
          // 1. Customer logs in & places order in Storefront
          sfState <- I18n.let(i18n.handle)(
            StorefrontState
              .init(sfClient, i18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(sfClient), TestFiles.links)
          )
          cAuth <- sfState.sessionToken.map(
            sfClient.loginWithPassword(_, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
          )
          _      <- I18n.let(i18n.handle)(sfState.completeAuth(cAuth))
          draft0 <- sfState.configurator.draft.get
          artKey = draft0.components.head.key
          _ <- sfState
            .draftArtworkZone(artKey)
            .pick(
              mpbuilder.ui.components.ArtworkComponents
                .demoPrintReadyFile(artKey, draft0.specs.dimensions.finishedBoundingBox)
            )
          _           <- sfState.settled
          upState     <- sfState.draftArtworkZone(artKey).state.current
          draft       <- sfState.configurator.draft.get
          _           <- sfState.configurator.productionNote.set("Logo side is the front")
          _           <- I18n.let(i18n.handle)(sfState.addDraftToCart(draft))
          noteCleared <- sfState.configurator.productionNote.get
          _           <- I18n.let(i18n.handle)(sfState.startCartCheckout)
          sessOpt     <- sfState.checkoutSession.get
          sess        <- Abort.get(sessOpt.toRight("Expected checkout session"))
          _           <- sess.selectedPay.set(PaymentMethod.InvoiceOnAccount)
          _           <- I18n.let(i18n.handle)(sess.submitOrder(sfState))
          conf        <- sess.confirmationRef.get.flatMap(opt => Abort.get(opt.toRight("Expected confirmation")))
          newOrdId = conf.order.id

          // 2. Staff opens Backoffice on the SAME runtime, sees new order, accepts -> holds -> resumes -> completes
          boState  <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _        <- I18n.let(i18n.handle)(boState.login("manager@printshop.cz", "staff1234"))
          _        <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Orders))
          queue    <- boState.orders.get
          _        <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.OrderDetail(newOrdId)))
          staffArt <- boState.selectedOrderArtwork.get
          _        <- I18n.let(i18n.handle)(boState.acceptOrder(newOrdId, "Specs verified"))
          _        <- I18n.let(i18n.handle)(boState.putOrderOnHold(newOrdId, "Waiting for Pantone match"))
          _        <- I18n.let(i18n.handle)(boState.resumeOrderFromHold(newOrdId, "Pantone confirmed"))
          _        <- I18n.let(i18n.handle)(boState.advanceOrderStage(newOrdId, OrderStatus.InProduction, "Press #1"))
          _        <- I18n.let(i18n.handle)(boState.advanceOrderStage(newOrdId, OrderStatus.ReadyForDispatch))
          _        <- I18n.let(i18n.handle)(boState.advanceOrderStage(newOrdId, OrderStatus.Dispatched))
          _        <- I18n.let(i18n.handle)(boState.advanceOrderStage(newOrdId, OrderStatus.Completed))
          _        <- I18n.let(i18n.handle)(boState.addOrderNote(newOrdId, "Customer confirmed delivery"))
          finalOrd <- boState.selectedOrder.get

          // 3. Render OrderDetailView and also verify Storefront customer sees Completed status
          boUi     <- I18n.let(i18n.handle)(BackofficeApp.render(boState))
          detHtml  <- renderHtml(boUi, i18n)
          _        <- I18n.let(i18n.handle)(sfState.refreshOrders)
          _        <- sfState.settled
          sfOrders <- sfState.orders.get
        yield {
          assert(upState == UploadState.Done)
          assert(draft.artworks.contains(artKey))
          assert(
            staffArt.exists(a => a.componentKey == artKey && a.latestRevision.file.original.format == FileFormat.Pdf)
          )
          assert(conf.order.lines.head.productionNote.contains("Logo side is the front"))
          assert(noteCleared.isEmpty)
          assert(queue.exists(_.id == newOrdId))
          assert(finalOrd.exists(_.status == OrderStatus.Completed))
          assert(finalOrd.exists(_.internalNotes.exists(_.text.value.contains("Customer confirmed delivery"))))
          assert(finalOrd.exists(_.statusHistory.size >= 7))
          assert(detHtml.contains(conf.order.orderNumber.value))
          assert(detHtml.contains("Customer confirmed delivery"))
          assert(detHtml.contains("Status Audit Trail"))
          assert(!detHtml.contains("‹") && !detHtml.contains("›"))
          assert(sfOrders.find(_.id == newOrdId).exists(_.status == OrderStatus.Completed))
        }
      }
    }

    "Catalog, Pricing + Margin Simulator, Customers, and Staff/Settings screens render cleanly and mutate live" in {
      withSharedClients { (_, boClient) =>
        for
          i18n    <- AdminTranslations.init(Language.En)
          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _       <- I18n.let(i18n.handle)(boState.login("admin@printshop.cz", "staff1234"))
          boUi    <- I18n.let(i18n.handle)(BackofficeApp.render(boState))

          // Catalog
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Catalog))
          catHtml <- renderHtml(boUi, i18n)

          // Pricing & live Margin Simulator
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Pricing))
          priHtml <- renderHtml(boUi, i18n)
          catOpt  <- boState.catalog.get
          cat     <- Abort.get(catOpt.toRight("Expected catalog"))
          firstCat = cat.categories
            .get(CategoryId.unsafe("cat-business-cards"))
            .getOrElse(cat.categories.values.find(_.presets.nonEmpty).get)
          simRes <- I18n.let(i18n.handle)(
            boState.simulateMargin(
              MarginSimulationCmd(
                categoryId = firstCat.id,
                presetId = firstCat.presets.head.id,
                quantity = Quantity.unsafe(500),
                currency = Currency.CZK
              )
            )
          )

          // Customers
          _        <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Customers))
          custs    <- boState.customers.get
          _        <- I18n.let(i18n.handle)(boState.selectCustomer(custs.head.id))
          custHtml <- renderHtml(boUi, i18n)

          // Staff & Store Settings
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.StaffAndSettings))
          setHtml <- renderHtml(boUi, i18n)
        yield {
          assert(catHtml.contains("Catalog &amp; Capabilities Inspector"))
          assert(catHtml.contains("mp-tabs"))
          assert(catHtml.contains("mp-dt-table"))
          assert(!catHtml.contains("‹") && !catHtml.contains("›"))
          assert(priHtml.contains("Margin Simulator"))
          assert(priHtml.contains("mp-tabs"))
          assert(!priHtml.contains("‹") && !priHtml.contains("›"))
          assert(simRes.exists(_.quote.grossTotal.value > 0))
          assert(simRes.exists(_.margin.productionCostNet.value > 0))
          assert(custHtml.contains("Customer Accounts &amp; B2B Approvals"))
          assert(custHtml.contains("mp-dt-table"))
          assert(!custHtml.contains("‹") && !custHtml.contains("›"))
          assert(setHtml.contains("Staff Directory &amp; Store Settings"))
          assert(setHtml.contains("mp-tabs"))
          assert(setHtml.contains("admin@printshop.cz"))
          assert(!setHtml.contains("‹") && !setHtml.contains("›"))
        }
      }
    }

    "Margin Simulator re-renders with the chosen selections (option selected) and a digit-filtered quantity" in {
      withSharedClients { (_, boClient) =>
        for
          i18n    <- AdminTranslations.init(Language.En)
          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _       <- I18n.let(i18n.handle)(boState.login("admin@printshop.cz", "staff1234"))
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Pricing))
          catOpt  <- boState.catalog.get
          cat     <- Abort.get(catOpt.toRight("Expected catalog"))
          withPre = cat.categories.values.toList.filter(_.presets.nonEmpty).sortBy(_.id.value)
          // Pick a non-default category & its last preset, so a fallback to the first option would be visible.
          selCat = withPre.last
          selPre = selCat.presets.last
          catRef   <- Signal.initRef(selCat.id.value)
          preRef   <- Signal.initRef(selPre.id.value)
          qtyRef   <- Signal.initRef("1200")
          curRef   <- Signal.initRef[Currency](Currency.USD)
          spdRef   <- Signal.initRef[ManufacturingSpeed](ManufacturingSpeed.Express)
          tierRef  <- Signal.initRef("Gold")
          promoRef <- Signal.initRef("")
          resRef   <- Signal.initRef[Option[mpbuilder.backoffice.MarginSimulationResult]](None)
          ui = mpbuilder.admin.views.PricingManagerView.renderSimulator(
            boState,
            catOpt,
            catRef,
            preRef,
            qtyRef,
            curRef,
            spdRef,
            tierRef,
            promoRef,
            resRef,
            Language.En
          )
          html <- renderHtml(ui, i18n)
        yield {
          assert(withPre.size > 1)
          assert(html.contains(s"""value="${selCat.id.value}" selected"""))
          assert(html.contains(s"""value="${selPre.id.value}" selected"""))
          assert(html.contains("""value="USD" selected"""))
          assert(!html.contains("""value="CZK" selected"""))
          assert(html.contains("""value="Express" selected"""))
          assert(html.contains("""value="Gold" selected"""))
          assert(!html.contains("""value="None" selected"""))
          assert(html.contains("data-kyo-filter=\"digits\""))
          assert(!html.contains("type=\"number\""))
        }
      }
    }

    "Phase 2B refinements: Order Intake DataTable split filters, priority/deadline, payment toggle, line edit, artwork review, customer contacts/audit & pricing deep-link" in {
      withSharedClients { (_, boClient) =>
        for
          i18n    <- AdminTranslations.init(Language.En)
          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _       <- I18n.let(i18n.handle)(boState.login("admin@printshop.cz", "staff1234"))
          boUi    <- I18n.let(i18n.handle)(BackofficeApp.render(boState))

          // 1. Order Intake queue renders DataTable + split filter sections + Priority & Deadline
          _          <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Orders))
          ordersHtml <- renderHtml(boUi, i18n)

          // 2. Order Detail: decoupled payment toggle, line edit + plain-text spec note, artwork review
          ordId = OrderId.unsafe("ord-seed-0901")
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.OrderDetail(ordId)))
          ord1Opt <- boState.selectedOrder.get
          ord1    <- Abort.get(ord1Opt.toRight("Expected seeded order ord-seed-0901"))
          _ <- I18n.let(i18n.handle)(boState.markOrderPaymentStatus(ordId, PaymentStatus.Confirmed, "Wire settled"))
          _ <- I18n.let(i18n.handle)(
            boState.editOrderLine(
              EditOrderLineCmd(
                orderId = ordId,
                lineId = ord1.lines.head.lineId,
                speed = Some(ManufacturingSpeed.Express),
                specNote = Some(Some("Pantone 286 C spot check"))
              )
            )
          )
          ord2Opt <- boState.selectedOrder.get
          arts    <- boState.selectedOrderArtwork.get
          _       <- arts.headOption match
            case Some(a) => I18n.let(i18n.handle)(boState.requestArtworkChanges(ordId, a.id, "Increase to 300 DPI"))
            case None    => Kyo.unit
          detEnHtml <- renderHtml(boUi, i18n)

          // 3. Customers: multi-contact profile edit + Employee audit entry + Pricing deep-link
          _       <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Customers))
          custs   <- boState.customers.get
          b2bCust <- Abort.get(
            custs
              .find(_.segment.isB2b)
              .toRight("Expected B2B customer")
          )
          extraCp = ContactPerson(
            firstName = NonEmptyString.unsafe("Klára"),
            lastName = NonEmptyString.unsafe("Benešová"),
            email = EmailAddress.unsafe("klara@printshoppro.cz"),
            roleTitle = Some(NonEmptyString.unsafe("Production Coordinator"))
          )
          _ <- I18n.let(i18n.handle)(
            boState.updateCustomerProfile(
              UpdateCustomerProfileCmd(
                id = b2bCust.id,
                company = b2bCust.company,
                contact = b2bCust.contact,
                billingAddress = b2bCust.billingAddress,
                tags = b2bCust.tags,
                additionalContacts = Some(b2bCust.additionalContacts :+ extraCp)
              )
            )
          )
          custs2 <- boState.customers.get
          updatedB2b = custs2.find(_.id == b2bCust.id)
          _        <- I18n.let(i18n.handle)(boState.openCustomerPricing(b2bCust.id))
          focusTab <- boState.pricingFocusTab.get
          focusCid <- boState.pricingFocusCustomerId.get
          agrHtml  <- renderHtml(boUi, i18n)

          // 4. Switch to Promo Codes & Pricelists tabs + CS localization check
          _         <- boState.pricingFocusTab.set("promos")
          promoHtml <- renderHtml(boUi, i18n)
          _         <- boState.pricingFocusTab.set("pricelists")
          plHtml    <- renderHtml(boUi, i18n)
          _         <- I18n.let(i18n.handle)(boState.setLanguage(Language.Cs))
          plCsHtml  <- renderHtml(boUi, i18n)
          // 5. Embedded OrderDetailView renders compact inner sub-tabs (mp-tabs-sm)
          _          <- I18n.let(i18n.handle)(boState.setLanguage(Language.En))
          _          <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.OrderDetail(ordId)))
          embOrdUi   <- I18n.let(i18n.handle)(mpbuilder.admin.views.OrderDetailView.render(boState, embedded = true))
          embOrdHtml <- renderHtml(embOrdUi, i18n)
        yield {
          assert(ordersHtml.contains("mp-dt-root"))
          assert(ordersHtml.contains("mp-dt-table"))
          assert(ordersHtml.contains("Order # ↓"))
          assert(
            ordersHtml.indexOf("ORD-2026-0904") < ordersHtml.indexOf("ORD-2026-0903") &&
              ordersHtml.indexOf("ORD-2026-0903") < ordersHtml.indexOf("ORD-2026-0902") &&
              ordersHtml.indexOf("ORD-2026-0902") < ordersHtml.indexOf("ORD-2026-0901")
          )
          assert(ordersHtml.contains("mp-dt-header-top"))
          assert(ordersHtml.contains("mp-dt-title-block"))
          assert(ordersHtml.contains("mp-dt-header-filters"))
          assert(ordersHtml.contains("mp-dt-ms-wrap"))
          assert(ordersHtml.contains("mp-dt-check"))
          assert(!ordersHtml.contains(">Open<"))
          assert(ordersHtml.contains("Intake Status"))
          assert(ordersHtml.contains("Payment Status"))
          assert(ordersHtml.contains("Priority"))
          assert(!ordersHtml.contains("‹") && !ordersHtml.contains("›"))
          assert(ord2Opt.exists(_.isPaid))
          assert(ord2Opt.exists(_.priority == OrderPriority.Urgent))
          assert(ord2Opt.exists(_.lines.head.specNote.contains("Pantone 286 C spot check")))
          assert(detEnHtml.contains("mp-detail-head-row"))
          assert(detEnHtml.contains("mp-detail-tags-row"))
          assert(detEnHtml.contains("mp-action-bar"))
          assert(detEnHtml.contains("mp-action-menu-wrap"))
          assert(detEnHtml.contains("Next stage:"))
          assert(detEnHtml.contains("Pantone 286 C spot check"))
          // Full ordered configuration: physical spec + finish sides/settings of seeded ORD-2026-0901
          assert(detEnHtml.contains("mp-od-line-spec"))
          assert(detEnHtml.contains("Orientation: Landscape"))
          assert(detEnHtml.contains("Bleed: 3 mm"))
          assert(detEnHtml.contains("Delivery: Cut Singles"))
          assert(detEnHtml.contains("Matte Lamination (Both sides)"))
          assert(detEnHtml.contains("Rounded Corners (4 corners, r 3 mm)"))
          assert(detEnHtml.contains("Artwork &amp; Preflight Review"))
          assert(!detEnHtml.contains("‹") && !detEnHtml.contains("›"))
          assert(embOrdHtml.contains("mp-tabs-sm"))
          assert(embOrdHtml.contains("mp-detail-head-row"))
          assert(embOrdHtml.contains("mp-action-menu-wrap"))
          assert(updatedB2b.exists(_.additionalContacts.exists(_.email.value == "klara@printshoppro.cz")))
          assert(
            updatedB2b.exists(
              _.auditLog.exists(e => e.action == "ProfileUpdated" && e.actor.isInstanceOf[CustomerActor.Employee])
            )
          )
          assert(focusTab == "agreements")
          assert(focusCid.contains(b2bCust.id))
          assert(agrHtml.contains("mp-dt-table"))
          assert(promoHtml.contains("Lifecycle"))
          assert(plHtml.contains("mp-dt-table"))
          assert(!plHtml.contains("‹") && !plHtml.contains("›"))
          assert(!plCsHtml.contains("‹") && !plCsHtml.contains("›"))
        }
      }
    }

    "Artwork management in Backoffice: OrderDetail preview/download/copy-link/revisions/staff-upload and Customer Detail Artworks tab (EN & CS)" in {
      import mpbuilder.customers.sample.SampleCustomers
      import mpbuilder.ui.components.ArtworkComponents

      withSharedClients { (_, boClient) =>
        for
          i18n <- AdminTranslations.init(Language.En)
          bo   <- BackofficeState.init(boClient, i18n, AdminRoute.Dashboard)(TestFiles.staff(boClient), TestFiles.links)
          boUi <- I18n.let(i18n.handle)(BackofficeApp.render(bo, onBackToStorefront = None))
          _    <- I18n.let(i18n.handle)(bo.login("admin@printshop.cz", "staff1234"))

          // 1. Open seeded order ord-seed-0902 in OrderDetail -> verify thumbnail, preview, download, copy-link, rerun preflight, staff upload dropzone
          ord2Id = OrderId.unsafe("ord-seed-0902")
          _     <- I18n.let(i18n.handle)(bo.navigate(AdminRoute.OrderDetail(ord2Id)))
          odEn0 <- renderHtml(boUi, i18n)
          arts0 <- bo.selectedOrderArtwork.get
          art0 = arts0.head

          // 2. Staff uploads a prepress-fixed revision and opens the artwork preview lightbox modal
          fixFile = ArtworkComponents.demoPrintReadyFile(art0.componentKey, art0.latestRevision.extractedSpecs.trimSize)
          fixSlot = StaffArtworkSlot.Revision(ord2Id, art0.id, art0.latestRevision.extractedSpecs.trimSize)
          _ <- bo.staffUploads.zone(fixSlot).pick(fixFile)
          // Meanwhile, in another drop zone (picked before the first finished: the zones upload in parallel), a
          // rejected file (HTML bytes) fails with its reason.
          badSlot = StaffArtworkSlot.Line(ord2Id, 0, art0.componentKey, art0.latestRevision.extractedSpecs.trimSize)
          _ <- bo.staffUploads
            .zone(badSlot)
            .pick(BrowserPickedFile.inMemory("fix.pdf", "<html><script>x</script></html>".getBytes("UTF-8")))
          _     <- bo.settled
          fixed <- bo.staffUploads.stateOf(fixSlot).current
          badSt <- bo.staffUploads.stateOf(badSlot).current
          arts1 <- bo.selectedOrderArtwork.get
          updated = arts1.find(_.id == art0.id).get
          _        <- bo.artworkPreview.open(updated, contextTitle = Some("Order #0902 · Main"))
          prevHtml <- renderHtml(boUi, i18n)
          _        <- bo.artworkPreview.close

          // 3. Re-run preflight cleanly via state
          _     <- I18n.let(i18n.handle)(bo.rerunArtworkPreflight(ord2Id, art0.id))
          arts2 <- bo.selectedOrderArtwork.get
          rerun = arts2.find(_.id == art0.id).get

          // 4. Open Customers -> select Print Shop Pro -> verify CustomerDetail loads artworks with order link & createdAt
          _      <- I18n.let(i18n.handle)(bo.navigate(AdminRoute.Customers))
          _      <- I18n.let(i18n.handle)(bo.selectCustomer(SampleCustomers.printShopProId))
          selDet <- bo.selectedCustomer.get
          custEn <- renderHtml(boUi, i18n)
          _      <- I18n.let(i18n.handle)(bo.setLanguage(Language.Cs))
          custCs <- renderHtml(boUi, i18n)
          _      <- I18n.let(i18n.handle)(bo.navigate(AdminRoute.OrderDetail(ord2Id)))
          odCs   <- renderHtml(boUi, i18n)
        yield {
          assert(odEn0.contains("mp-art-thumb"))
          assert(odEn0.contains("data-mp-download-url"))
          assert(odEn0.contains("data-mp-copy-url"))
          assert(odEn0.contains("Upload Prepress Fix"))
          assert(odEn0.contains("Revision History ("))
          assert(odEn0.contains("Re-run Preflight"))
          assert(odEn0.contains("Preview"))
          assert(fixed == UploadState.Done)
          assert(updated.revisionCount == art0.revisionCount + 1)
          assert(
            badSt.isInstanceOf[UploadState.Failed] && badSt
              .asInstanceOf[UploadState.Failed]
              .issue
              .isInstanceOf[UploadIssue.UnsupportedFormat]
          )
          assert(rerun.revisionCount == updated.revisionCount)
          assert(rerun.latestRevision.preflight.isDefined)
          assert(prevHtml.contains("mp-art-preview-modal"))
          assert(prevHtml.contains("Order #0902 · Main"))
          assert(selDet.exists(_.artworks.nonEmpty))
          assert(selDet.exists(_.artworks.exists(_.orderId == ord2Id)))
          assert(!odEn0.contains("‹") && !odEn0.contains("›"))
          assert(!odCs.contains("‹") && !odCs.contains("›"))
          assert(!custEn.contains("‹") && !custEn.contains("›"))
          assert(!custCs.contains("‹") && !custCs.contains("›"))
        }
      }
    }

    "Catalog availability toggles across categories, showcases, materials, finishes, print methods, and rules reflect live on Storefront (EN & CS)" in {
      withSharedClients { (sfClient, boClient) =>
        for
          i18n    <- AdminTranslations.init(Language.En)
          sfState <- I18n.let(i18n.handle)(
            StorefrontState.init(sfClient, i18n)(TestFiles.storefront(sfClient), TestFiles.links)
          )
          boState <- BackofficeState.init(
            boClient,
            i18n,
            AdminRoute.Catalog,
            onDataMutated = () => sfState.refreshCatalog.andThen(sfState.settled)
          )(TestFiles.staff(boClient), TestFiles.links)
          boUi  <- I18n.let(i18n.handle)(BackofficeApp.render(boState, onBackToStorefront = None))
          _     <- I18n.let(i18n.handle)(boState.login("manager@printshop.cz", "staff1234"))
          _     <- I18n.let(i18n.handle)(boState.navigate(AdminRoute.Catalog))
          cat0  <- boState.catalog.get.flatMap(opt => Abort.get(opt.toRight("Expected catalog")))
          rs0   <- boState.ruleset.get.flatMap(opt => Abort.get(opt.toRight("Expected ruleset")))
          list0 <- sfState.listingsRef.get

          // 1. Disable a showcase listing -> disappears from storefront listings while category stays enabled
          scTarget = cat0.showcases.values.head
          _     <- I18n.let(i18n.handle)(boState.upsertShowcaseListing(scTarget.copy(enabled = false)))
          list1 <- sfState.listingsRef.get

          // 2. Disable another product category -> its showcase also disappears from storefront listings
          catTarget = cat0.categories.values.find(_.id != scTarget.categoryId).get
          _     <- I18n.let(i18n.handle)(boState.upsertCategory(catTarget.copy(enabled = false)))
          list2 <- sfState.listingsRef.get

          // 3. Disable a material, finish, printing method, and rule
          matTarget  = cat0.materials.values.head
          finTarget  = cat0.finishes.values.head
          pmTarget   = cat0.printingMethods.values.head
          ruleTarget = rs0.rules.head
          _ <- I18n.let(i18n.handle)(boState.upsertMaterial(matTarget.copy(enabled = false)))
          _ <- I18n.let(i18n.handle)(boState.upsertFinish(finTarget.copy(enabled = false)))
          _ <- I18n.let(i18n.handle)(boState.upsertPrintingMethod(pmTarget.copy(enabled = false)))
          _ <- I18n.let(i18n.handle)(boState.upsertRule(ruleTarget.copy(enabled = false)))

          cat1   <- boState.catalog.get.flatMap(opt => Abort.get(opt.toRight("Expected updated catalog")))
          rs1    <- boState.ruleset.get.flatMap(opt => Abort.get(opt.toRight("Expected updated ruleset")))
          enHtml <- renderHtml(boUi, i18n)
          _      <- I18n.let(i18n.handle)(boState.setLanguage(Language.Cs))
          csHtml <- renderHtml(boUi, i18n)

          // 4. Re-enable showcase & category -> restored on storefront
          _     <- I18n.let(i18n.handle)(boState.upsertShowcaseListing(scTarget.copy(enabled = true)))
          _     <- I18n.let(i18n.handle)(boState.upsertCategory(catTarget.copy(enabled = true)))
          list3 <- sfState.listingsRef.get
        yield {
          assert(list0.size == 15)
          assert(list1.size == 14)
          assert(!list1.exists(_.categoryId == scTarget.categoryId))
          assert(list2.size == 13)
          assert(!list2.exists(_.categoryId == catTarget.id))
          assert(!cat1.categories(catTarget.id).enabled)
          assert(!cat1.materials(matTarget.id).enabled)
          assert(!cat1.finishes(finTarget.id).enabled)
          assert(!cat1.printingMethods(pmTarget.id).enabled)
          assert(!cat1.showcases(scTarget.categoryId).enabled)
          assert(!rs1.rules.find(_.id == ruleTarget.id).get.enabled)
          assert(list3.size == 15)
          assert(enHtml.contains("Enabled"))
          assert(enHtml.contains("Disabled"))
          assert(enHtml.contains("Availability"))
          assert(!enHtml.contains("‹") && !enHtml.contains("›"))
          assert(csHtml.contains("Aktivní"))
          assert(csHtml.contains("Neaktivní"))
          assert(csHtml.contains("Dostupnost"))
          assert(!csHtml.contains("‹") && !csHtml.contains("›"))
        }
      }
    }

    "A reload resumes a saved staff session and loads its route; logout and expired tokens clear persistence" in {
      withSharedClients { (_, boClient) =>
        for
          i18n      <- AdminTranslations.init(Language.En)
          storedRef <- AtomicRef.init(Option.empty[SessionToken])
          persist = (tok: Option[SessionToken]) => storedRef.set(tok)

          // 1. Login persists the staff session token
          first <- BackofficeState.init(boClient, i18n, onSessionPersist = persist)(
            TestFiles.staff(boClient),
            TestFiles.links
          )
          loginRes <- I18n.let(i18n.handle)(first.login("admin@printshop.cz", "staff1234"))
          savedTok <- storedRef.get

          // 2. Reloading with the saved token resumes auth without logging in again and loads the route
          reloaded <- BackofficeState.init(
            boClient,
            i18n,
            initialRoute = AdminRoute.Orders,
            savedSession = savedTok,
            onSessionPersist = persist
          )(TestFiles.staff(boClient), TestFiles.links)
          resumedA <- reloaded.auth.get
          resumedO <- reloaded.orders.get

          // 2b. The unified SPA booting into the storefront resumes auth but defers staff data to the first navigate
          deferred <- BackofficeState.init(
            boClient,
            i18n,
            initialRoute = AdminRoute.Orders,
            savedSession = savedTok,
            onSessionPersist = persist,
            loadRouteData = false
          )(TestFiles.staff(boClient), TestFiles.links)
          deferredA <- deferred.auth.get
          deferredO <- deferred.orders.get
          _         <- I18n.let(i18n.handle)(deferred.navigate(AdminRoute.Orders, syncHash = false))
          loadedO   <- deferred.orders.get

          // 3. Logout revokes the session and clears persisted token
          _        <- I18n.let(i18n.handle)(reloaded.logout)
          afterOut <- storedRef.get

          // 4. Reloading with the revoked (or expired) token stays signed out and clears storage
          _     <- storedRef.set(savedTok)
          stale <- BackofficeState.init(
            boClient,
            i18n,
            savedSession = savedTok,
            onSessionPersist = persist
          )(TestFiles.staff(boClient), TestFiles.links)
          staleAuth <- stale.auth.get
          cleared   <- storedRef.get

          // 5. Server-side session revocation during an active session signs out and clears storage
          relogin   <- I18n.let(i18n.handle)(stale.login("admin@printshop.cz", "staff1234"))
          activeTok <- storedRef.get
          _         <- activeTok.fold(Kyo.unit: Unit < Async)(boClient.logoutStaff)
          _         <- stale.refreshOrders
          revAuth   <- stale.auth.get
          revStored <- storedRef.get
        yield {
          assert(loginRes.isRight)
          assert(savedTok.isDefined)
          assert(resumedA.map(_.employee.email.value).contains("admin@printshop.cz"))
          assert(resumedO.nonEmpty)
          assert(deferredA.isDefined && deferredO.isEmpty && loadedO.nonEmpty)
          assert(afterOut.isEmpty)
          assert(staleAuth.isEmpty)
          assert(cleared.isEmpty)
          assert(relogin.isRight)
          assert(revAuth.isEmpty)
          assert(revStored.isEmpty)
        }
      }
    }

    "Design Studio orders enqueue manufacturing PDFs in the background and support multi-RIP generation/download in EN & CS" in {
      SampleShowcaseRuntime.make().flatMap { rt =>
        val sfClient = rt.storefront
        val boClient = BackofficeClient.fromFacade(rt.backoffice)
        import mpbuilder.artwork.{ColorSpace, FileUpload, PartNumber, UploadPurpose}
        import mpbuilder.catalog.{ComponentSelection, ConfigurationId, ConfigureProductCmd}
        import mpbuilder.design.*
        import mpbuilder.storefront.{ArtworkUploadPayload, CheckoutSource, QuickOrderItem, SubmitCheckoutCmd}
        val stickerDoc = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)
        val designId   = DesignId.unsafe("design-ui-stk")
        val pngBytes   = Array[Byte](
          0x89.toByte,
          0x50,
          0x4e,
          0x47,
          0x0d,
          0x0a,
          0x1a,
          0x0a,
          0x00,
          0x00,
          0x00,
          0x0d,
          0x49,
          0x48,
          0x44,
          0x52,
          0x00,
          0x00,
          0x00,
          0x01,
          0x00,
          0x00,
          0x00,
          0x01,
          0x08,
          0x02,
          0x00,
          0x00,
          0x00,
          0x90.toByte,
          0x77,
          0x53,
          0xde.toByte,
          0x00,
          0x00,
          0x00,
          0x0c,
          0x49,
          0x44,
          0x41,
          0x54,
          0x08,
          0xd7.toByte,
          0x63,
          0xf8.toByte,
          0xcf.toByte,
          0xc0.toByte,
          0x00,
          0x00,
          0x03,
          0x01,
          0x01,
          0x00,
          0x18,
          0xdd.toByte,
          0x8d.toByte,
          0xb0.toByte,
          0x00,
          0x00,
          0x00,
          0x00,
          0x49,
          0x45,
          0x4e,
          0x44,
          0xae.toByte,
          0x42,
          0x60,
          0x82.toByte
        )

        for
          guest  <- sfClient.startSession
          _      <- sfClient.createDesign(guest.token, designId, "Studio Sticker", stickerDoc).orPanic
          ticket <- sfClient
            .beginUpload(
              guest.token,
              UploadPurpose.Original,
              NonEmptyString.unsafe("preview.png"),
              ByteSize.fromBytes(pngBytes.length.toLong)
            )
            .orPanic
          _ <- sfClient
            .receiveUpload(guest.token, ticket.id, PartNumber.First, BlobStorage.streamOf(pngBytes))
            .orPanic
          draftArt <- sfClient
            .uploadDraftArtwork(
              guest.token,
              ComponentKey.Main,
              Dimension2D(PositiveMm.unsafe(80), PositiveMm.unsafe(80)),
              None,
              ArtworkUploadPayload(
                file = FileUpload(ticket.id, None),
                resolutionDpi = 300,
                bleedMm = 2,
                colorSpace = ColorSpace.RGB,
                pageCount = Some(1),
                designId = Some(designId)
              )
            )
            .orPanic
          cat <- sfClient.getCatalog
          stkCat = cat.categories.values.find(_.id.value == "cat-stickers").get
          preset = stkCat.presets.head
          item   = QuickOrderItem(
            cmd = ConfigureProductCmd(
              configurationId = ConfigurationId.unsafe("cfg-ui-stk"),
              categoryId = stkCat.id,
              components = preset.components.map { cp =>
                ComponentSelection(cp.key, cp.materialId, cp.printingMethodId, cp.inkConfiguration, cp.finishes)
              },
              specs = preset.defaultSpecs
            ),
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            copies = Quantity.one,
            artworkIds = Map(ComponentKey.Main -> draftArt.id),
            productionNote = None
          )
          opts <- sfClient.getCheckoutOptions(guest.token, CheckoutSource.QuickSingleLine(item), Currency.CZK).orPanic
          pickup = opts.deliveryOptions.find(_.isPickup).get.id
          conf <- sfClient
            .submitCheckout(
              guest.token,
              SubmitCheckoutCmd(
                source = CheckoutSource.QuickSingleLine(item),
                customer = OrderCustomerSnapshot(
                  customerId = None,
                  segment = CustomerSegment.Individual,
                  fullName = NonEmptyString.unsafe("Guest Designer"),
                  email = EmailAddress.unsafe("guest@example.com")
                ),
                billingAddress = Address(
                  NonEmptyString.unsafe("Main 1"),
                  NonEmptyString.unsafe("Prague"),
                  NonEmptyString.unsafe("11000"),
                  NonEmptyString.unsafe("CZ")
                ),
                deliveryChoice = DeliveryOptionChoice.ShopPickup(pickup),
                paymentMethod = PaymentMethod.BankTransferQR
              )
            )
            .orPanic

          // Open in Backoffice UI: verify checkout enqueued RasterLink PDF (Queued + Refresh button),
          // run background worker -> Ready, then generate GoSign Split & download!
          dlRef <- AtomicRef.init(List.empty[(String, String, Int)])
          i18n  <- AdminTranslations.init(Language.En)
          state <- BackofficeState.init(
            boClient,
            i18n,
            onDownloadBytes = (name, ct, bytes) => dlRef.update((name, ct, bytes.length) :: _)
          )(TestFiles.staff(boClient), TestFiles.links)
          _           <- I18n.let(i18n.handle)(state.login("admin@printshop.cz", "staff1234"))
          _           <- I18n.let(i18n.handle)(state.navigate(AdminRoute.OrderDetail(conf.order.id), syncHash = false))
          snaps       <- state.selectedOrderSnapshots.get
          outsQueued  <- state.selectedOrderProductionOutputs.get
          enQueuedUi  <- mpbuilder.admin.views.OrderDetailView.render(state)
          enQueuedHtm <- renderHtml(enQueuedUi, i18n)
          bgReport    <- rt.production.processQueued()
          _           <- I18n.let(i18n.handle)(state.refreshOrderDetail(conf.order.id))
          outs1       <- state.selectedOrderProductionOutputs.get
          enUi        <- mpbuilder.admin.views.OrderDetailView.render(state)
          enHtml      <- renderHtml(enUi, i18n)
          _           <- I18n.let(i18n.handle)(
            state.generateProductionPdf(conf.order.id, snaps.head.id, ProductionProfiles.SummaGoSignSplit.id)
          )
          outs2 <- state.selectedOrderProductionOutputs.get
          gsOut = outs2.find(_.profileId == ProductionProfiles.SummaGoSignSplit.id).get
          _      <- I18n.let(i18n.handle)(state.downloadProductionPdf(gsOut.id, ProductionFileRole.Cut))
          dls    <- dlRef.get
          _      <- state.setLanguage(Language.Cs)
          csUi   <- mpbuilder.admin.views.OrderDetailView.render(state)
          csHtml <- renderHtml(csUi, i18n)
        yield {
          assert(snaps.size == 1 && outsQueued.size == 1 && outsQueued.head.status == ProductionOutputStatus.Queued)
          assert(enQueuedHtm.contains("Queued") && enQueuedHtm.contains("Refresh status") && !enQueuedHtm.contains("‹"))
          assert(bgReport == ProductionDispatchReport(processed = 1, ready = 1, failed = 0))
          assert(
            outs1.size == 1 && outs1.head.ripProvider == RipProvider.RasterLink && outs1.head.status == ProductionOutputStatus.Ready
          )
          assert(
            enHtml.contains("Manufacturing PDF (RIP)") && enHtml.contains("Mimaki RasterLink") && !enHtml.contains("‹")
          )
          assert(outs2.size == 2 && gsOut.files.map(_.role) == List(ProductionFileRole.Print, ProductionFileRole.Cut))
          assert(
            dls.size == 1 && dls.head._1.endsWith("-cut.pdf") && dls.head._2 == "application/pdf" && dls.head._3 > 100
          )
          assert(
            csHtml.contains("Výrobní PDF (RIP)") && csHtml.contains("Stáhnout ořezové PDF") && !csHtml.contains("‹")
          )
        }
      }
    }
  }
