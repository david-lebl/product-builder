package mpbuilder.e2e

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import cats.effect.{IO, Resource}
import cats.data.EitherT
import cats.syntax.all.*
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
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
import mpbuilder.ui.ports.{BlobLinks, FileSlicer, UploadTransport}
import mpbuilder.ui.shared.files.UploadState
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.storefront.{AppRoute, StorefrontApp, StorefrontState}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.testkit.CESpec

/** Flows spanning apps over ONE in-memory showcase runtime (as in the unified demo): storefront orders landing in the
  * backoffice and backoffice changes reflecting back on the storefront.
  */
class StorefrontBackofficeE2ESpec extends CESpec:

  /** The unified demo's bundles: shared + configurator + storefront + backoffice. */
  private object UnifiedTranslations:
    def init(lang: Language): IO[AppI18n[Language]] =
      Languages.init(lang, ConfiguratorTranslations.bundles, StorefrontTranslations.bundles, AdminTranslations.bundles)

  private object TestFiles:
    val links: BlobLinks                                      = key => Some(s"/test-blobs/${key.value}")
    def storefront(client: StorefrontFacade): UploadTransport =
      UploadTransport.ofStorefront(client, FileSlicer.inMemory)
    def staff(client: BackofficeFacade): UploadTransport = UploadTransport.ofBackoffice(client, FileSlicer.inMemory)

  private def withSharedClients[A](
      f: (StorefrontFacade, BackofficeFacade) => IO[A]
  ): IO[A] =
    SampleShowcaseRuntime.make().flatMap(rt => f(rt.storefront, rt.backoffice))

  private def renderHtml(ui: UI, i18n: AppI18n[Language]): IO[String] = {
    HtmlSnapshot.html(ui)
  }

  "Unified Storefront ↔ Backoffice E2E Spec" - {
    "Unified E2E: Storefront checkout lands live in Backoffice Order Intake, flows to Completed, and reflects back in Storefront" in {
      withSharedClients { (sfClient, boClient) =>
        for
          i18n <- UnifiedTranslations.init(Language.En)
          // 1. Customer logs in & places order in Storefront
          sfState <- (
            StorefrontState
              .init(sfClient, i18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(sfClient), TestFiles.links)
              .scoped
          )
          cAuth <- sfState.sessionToken.flatMap(
            sfClient
              .loginWithPassword(_, EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
              .ok
          )
          _      <- (sfState.completeAuth(cAuth))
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
          _           <- (sfState.addDraftToCart(draft))
          noteCleared <- sfState.configurator.productionNote.get
          _           <- (sfState.startCartCheckout)
          sessOpt     <- sfState.checkoutSession.get
          sess        <- IO.fromOption(sessOpt)(new AssertionError("Expected checkout session"))
          _           <- sess.selectedPay.set(PaymentMethod.InvoiceOnAccount)
          _           <- (sess.submitOrder)
          conf        <- sess.confirmationRef.get.flatMap(opt =>
            IO.fromOption(opt)(new AssertionError("Expected confirmation"))
          )
          newOrdId = conf.order.id

          // 2. Staff opens Backoffice on the SAME runtime, sees new order, accepts -> holds -> resumes -> completes
          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links).scoped
          _ <- boState.login(EmailAddress.unsafe("manager@printshop.cz"), NonEmptyString.unsafe("staff1234")).orPanic
          _ <- (boState.navigate(AdminRoute.Orders))
          queue    <- boState.orders.get
          _        <- (boState.navigate(AdminRoute.OrderDetail(newOrdId)))
          staffArt <- boState.selectedOrderArtwork.get
          _        <- (boState.acceptOrder(newOrdId, "Specs verified"))
          _        <- (boState.putOrderOnHold(newOrdId, "Waiting for Pantone match"))
          _        <- (boState.resumeOrderFromHold(newOrdId, "Pantone confirmed"))
          _        <- (boState.advanceOrderStage(newOrdId, OrderStatus.InProduction, "Press #1"))
          _        <- (boState.advanceOrderStage(newOrdId, OrderStatus.ReadyForDispatch))
          _        <- (boState.advanceOrderStage(newOrdId, OrderStatus.Dispatched))
          _        <- (boState.advanceOrderStage(newOrdId, OrderStatus.Completed))
          _        <- (boState.addOrderNote(newOrdId, NonEmptyString.unsafe("Customer confirmed delivery")))
          finalOrd <- boState.selectedOrder.get

          // 3. Render OrderDetailView and also verify Storefront customer sees Completed status
          boUi     <- (BackofficeApp.render(boState))
          detHtml  <- renderHtml(boUi, i18n)
          _        <- (sfState.refreshOrders)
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
          sfState <- (
            StorefrontState.init(sfClient, i18n)(TestFiles.storefront(sfClient), TestFiles.links).scoped
          )
          boState <- BackofficeState
            .init(
              boClient,
              i18n,
              AdminRoute.Catalog,
              onDataMutated = () => sfState.refreshCatalog.flatMap(_ => sfState.settled)
            )(TestFiles.staff(boClient), TestFiles.links)
            .scoped
          boUi <- (BackofficeApp.render(boState, onBackToStorefront = None))
          _    <- boState.login(EmailAddress.unsafe("manager@printshop.cz"), NonEmptyString.unsafe("staff1234")).orPanic
          _    <- (boState.navigate(AdminRoute.Catalog))
          cat0 <- boState.catalog.get.flatMap(opt => IO.fromOption(opt)(new AssertionError("Expected catalog")))
          rs0  <- boState.ruleset.get.flatMap(opt => IO.fromOption(opt)(new AssertionError("Expected ruleset")))
          list0 <- sfState.listingsRef.get

          // 1. Disable a showcase listing -> disappears from storefront listings while category stays enabled
          scTarget = cat0.showcases.values.head
          _     <- (boState.upsertShowcaseListing(scTarget.copy(enabled = false)))
          list1 <- sfState.listingsRef.get

          // 2. Disable another product category -> its showcase also disappears from storefront listings
          catTarget = cat0.categories.values.find(_.id != scTarget.categoryId).get
          _     <- (boState.upsertCategory(catTarget.copy(enabled = false)))
          list2 <- sfState.listingsRef.get

          // 3. Disable a material, finish, printing method, and rule
          matTarget  = cat0.materials.values.head
          finTarget  = cat0.finishes.values.head
          pmTarget   = cat0.printingMethods.values.head
          ruleTarget = rs0.rules.head
          _ <- (boState.upsertMaterial(matTarget.copy(enabled = false)))
          _ <- (boState.upsertFinish(finTarget.copy(enabled = false)))
          _ <- (boState.upsertPrintingMethod(pmTarget.copy(enabled = false)))
          _ <- (boState.upsertRule(ruleTarget.copy(enabled = false)))

          cat1 <- boState.catalog.get.flatMap(opt => IO.fromOption(opt)(new AssertionError("Expected updated catalog")))
          rs1  <- boState.ruleset.get.flatMap(opt => IO.fromOption(opt)(new AssertionError("Expected updated ruleset")))
          enHtml <- renderHtml(boUi, i18n)
          _      <- (boState.setLanguage(Language.Cs))
          csHtml <- renderHtml(boUi, i18n)

          // 4. Re-enable showcase & category -> restored on storefront
          _     <- (boState.upsertShowcaseListing(scTarget.copy(enabled = true)))
          _     <- (boState.upsertCategory(catTarget.copy(enabled = true)))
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
