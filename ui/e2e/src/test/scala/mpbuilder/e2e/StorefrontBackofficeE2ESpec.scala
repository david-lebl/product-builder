package mpbuilder.e2e

import kyo.*
import mpbuilder.admin.BackofficeApp
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.customers.*
import mpbuilder.identity.SessionToken
import mpbuilder.ordering.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.shared.files.{BlobLinks, FileSlicer, UploadState, UploadTransport}
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.storefront.{AppRoute, StorefrontApp, StorefrontState}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import kyo.test.*

/** Flows spanning apps over ONE in-memory showcase runtime (as in the unified demo): storefront orders landing in the
  * backoffice and backoffice changes reflecting back on the storefront.
  */
class StorefrontBackofficeE2ESpec extends Test[Any]:

  /** The unified demo's bundles: shared + configurator + storefront + backoffice. */
  private object UnifiedTranslations:
    def init(lang: Language): AppI18n[Language] < Sync =
      Languages.init(lang, ConfiguratorTranslations.bundles, StorefrontTranslations.bundles, AdminTranslations.bundles)

  private object TestFiles:
    val links: BlobLinks                                      = key => Some(s"/test-blobs/${key.value}")
    def storefront(client: StorefrontFacade): UploadTransport =
      UploadTransport.ofStorefront(client, FileSlicer.inMemory)
    def staff(client: BackofficeFacade): UploadTransport = UploadTransport.ofBackoffice(client, FileSlicer.inMemory)

  private def withSharedClients[A](
      f: (StorefrontFacade, BackofficeFacade) => A < (Abort[Any] & Async & Scope)
  ): A < (Abort[Any] & Async & Scope) =
    SampleShowcaseRuntime.make().map(rt => f(rt.storefront, rt.backoffice))

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): String < Async =
    I18n.let(i18n.handle) {
      UI.runRender(ui).take(1).run.map(_.headMaybe.getOrElse(""))
    }

  "Unified Storefront ↔ Backoffice E2E Spec" - {
    "Unified E2E: Storefront checkout lands live in Backoffice Order Intake, flows to Completed, and reflects back in Storefront" in {
      withSharedClients { (sfClient, boClient) =>
        for
          i18n <- UnifiedTranslations.init(Language.En)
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
              mpbuilder.ui.shared.components.ArtworkComponents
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
          _           <- sfState.settled
          conf        <- sess.confirmationRef.get.flatMap(opt => Abort.get(opt.toRight("Expected confirmation")))
          newOrdId = conf.order.id

          // 2. Staff opens Backoffice on the SAME runtime, sees new order, accepts -> holds -> resumes -> completes
          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _       <- I18n.let(i18n.handle)(
            boState.login(EmailAddress.unsafe("manager@printshop.cz"), NonEmptyString.unsafe("staff1234"))
          )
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
          _        <- I18n.let(i18n.handle)(
            boState.addOrderNote(newOrdId, NonEmptyString.unsafe("Customer confirmed delivery"))
          )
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

    "Catalog availability toggles across categories, showcases, materials, finishes, print methods, and rules reflect live on Storefront (EN & CS)" in {
      withSharedClients { (sfClient, boClient) =>
        for
          i18n    <- UnifiedTranslations.init(Language.En)
          sfState <- I18n.let(i18n.handle)(
            StorefrontState.init(sfClient, i18n)(TestFiles.storefront(sfClient), TestFiles.links)
          )
          boState <- BackofficeState.init(
            boClient,
            i18n,
            AdminRoute.Catalog,
            onDataMutated = () => sfState.refreshCatalog.andThen(sfState.settled)
          )(TestFiles.staff(boClient), TestFiles.links)
          boUi <- I18n.let(i18n.handle)(BackofficeApp.render(boState, onBackToStorefront = None))
          _    <- I18n.let(i18n.handle)(
            boState.login(EmailAddress.unsafe("manager@printshop.cz"), NonEmptyString.unsafe("staff1234"))
          )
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
  }
