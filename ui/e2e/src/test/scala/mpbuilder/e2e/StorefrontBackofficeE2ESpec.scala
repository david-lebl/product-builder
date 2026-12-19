package mpbuilder.e2e

import mpbuilder.admin.BackofficeApp
import mpbuilder.admin.i18n.AdminTranslations
import mpbuilder.admin.state.{AdminRoute, BackofficeState}
import mpbuilder.customers.*
import mpbuilder.ordering.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.testkit.OxSpec
import mpbuilder.ui.configurator.i18n.ConfiguratorTranslations
import mpbuilder.ui.files.{BackofficeClient, BlobLinks, FileSlicer, StorefrontClient, UploadTransport}
import mpbuilder.ui.kit.i18n.AppI18n
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.shared.files.UploadState
import mpbuilder.ui.shared.i18n.Languages
import mpbuilder.ui.storefront.{AppRoute, StorefrontState}
import mpbuilder.ui.storefront.i18n.StorefrontTranslations
import mpbuilder.ui.testkit.Dom

import scala.concurrent.{ExecutionContext, Future}

/** Flows spanning apps over ONE in-memory showcase runtime (as in the unified demo): storefront orders landing in the
  * backoffice and backoffice changes reflecting back on the storefront.
  */
class StorefrontBackofficeE2ESpec extends OxSpec:

  private given ExecutionContext = scala.concurrent.ExecutionContext.Implicits.global

  private object UnifiedTranslations:
    def init(lang: Language): AppI18n[Language] =
      Languages.init(lang, ConfiguratorTranslations.bundles, StorefrontTranslations.bundles, AdminTranslations.bundles)

  private object TestFiles:
    val links: BlobLinks                                      = key => Some(s"/test-blobs/${key.value}")
    def storefront(client: StorefrontClient): UploadTransport =
      UploadTransport.ofStorefront(client, FileSlicer.inMemory)
    def staff(client: BackofficeClient): UploadTransport = UploadTransport.ofBackoffice(client, FileSlicer.inMemory)

  private def withSharedClients[A](f: (StorefrontClient, BackofficeClient) => UiScope ?=> Future[A]): Future[A] =
    given scope: UiScope = autoClose(new UiScope)
    val rt               = SampleShowcaseRuntime.make()
    f(StorefrontClient.fromSync(rt.storefront), BackofficeClient.fromSync(rt.backoffice))

  "Unified Storefront ↔ Backoffice E2E Spec" - {
    "Unified E2E: Storefront checkout lands live in Backoffice Order Intake, flows to Completed, and reflects back in Storefront" in {
      withSharedClients { (sfClient, boClient) =>
        val i18n = UnifiedTranslations.init(Language.En)
        for
          sfState <- StorefrontState
            .init(sfClient, i18n, initialRoute = AppRoute.Builder())(TestFiles.storefront(sfClient), TestFiles.links)
          cAuthRes <- sfClient.loginWithPassword(
            sfState.sessionToken,
            EmailAddress.unsafe("jan@printshoppro.cz"),
            NonEmptyString.unsafe("demo1234")
          )
          cAuth = cAuthRes.orDieAny
          _ <- sfState.completeAuth(cAuth)
          draft0 = sfState.configurator.draft.get
          artKey = draft0.components.head.key
          _ = sfState
            .draftArtworkZone(artKey)
            .pick(
              mpbuilder.ui.shared.components.ArtworkComponents
                .demoPrintReadyFile(artKey, draft0.specs.dimensions.finishedBoundingBox)
            )
          _ <- sfState.settled
          upState = sfState.draftArtworkZone(artKey).state.current
          draft   = sfState.configurator.draft.get
          _       = sfState.configurator.productionNote.set("Logo side is the front")
          _ <- sfState.addDraftToCart(draft)
          noteCleared = sfState.configurator.productionNote.get
          _ <- sfState.startCartCheckout
          sess = sfState.checkoutSession.get.getOrElse(fail("Expected checkout session"))
          _    = sess.selectedPay.set(PaymentMethod.InvoiceOnAccount)
          _ <- sess.submitOrder(sfState)
          conf = sess.confirmationRef.get.getOrElse(fail("Expected confirmation"))
          newOrdId = conf.order.id

          boState <- BackofficeState.init(boClient, i18n)(TestFiles.staff(boClient), TestFiles.links)
          _       <- boState.login("manager@printshop.cz", "staff1234")
          _       <- boState.navigate(AdminRoute.Orders)
          queue = boState.orders.get
          _ <- boState.navigate(AdminRoute.OrderDetail(newOrdId))
          staffArt = boState.selectedOrderArtwork.get
          _ <- boState.acceptOrder(newOrdId, "Specs verified")
          _ <- boState.putOrderOnHold(newOrdId, "Waiting for Pantone match")
          _ <- boState.resumeOrderFromHold(newOrdId, "Pantone confirmed")
          _ <- boState.advanceOrderStage(newOrdId, OrderStatus.InProduction, "Press #1")
          _ <- boState.advanceOrderStage(newOrdId, OrderStatus.ReadyForDispatch)
          _ <- boState.advanceOrderStage(newOrdId, OrderStatus.Dispatched)
          _ <- boState.advanceOrderStage(newOrdId, OrderStatus.Completed)
          _ <- boState.addOrderNote(newOrdId, "Customer confirmed delivery")
          finalOrd = boState.selectedOrder.get

          boUi    = BackofficeApp.render(boState)
          detHtml = Dom.renderHtml(boUi)
          _       = sfState.refreshOrders
          _ <- sfState.settled
          sfOrders = sfState.orders.get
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
        val i18n = UnifiedTranslations.init(Language.En)
        for
          sfState <- StorefrontState.init(sfClient, i18n)(TestFiles.storefront(sfClient), TestFiles.links)
          boState <- BackofficeState.init(
            boClient,
            i18n,
            AdminRoute.Catalog,
            onDataMutated = () => { sfState.refreshCatalog; sfState.settled }
          )(TestFiles.staff(boClient), TestFiles.links)
          boUi = BackofficeApp.render(boState, onBackToStorefront = None)
          _ <- boState.login("manager@printshop.cz", "staff1234")
          _ <- boState.navigate(AdminRoute.Catalog)
          cat0  = boState.catalog.get.getOrElse(fail("Expected catalog"))
          rs0   = boState.ruleset.get.getOrElse(fail("Expected ruleset"))
          list0 = sfState.listingsRef.get

          scTarget = cat0.showcases.values.head
          _ <- boState.upsertShowcaseListing(scTarget.copy(enabled = false))
          _ <- sfState.settled
          list1 = sfState.listingsRef.get

          catTarget = cat0.categories.values.find(_.id != scTarget.categoryId).get
          _ <- boState.upsertCategory(catTarget.copy(enabled = false))
          _ <- sfState.settled
          list2 = sfState.listingsRef.get

          matTarget  = cat0.materials.values.head
          finTarget  = cat0.finishes.values.head
          pmTarget   = cat0.printingMethods.values.head
          ruleTarget = rs0.rules.head
          _ <- boState.upsertMaterial(matTarget.copy(enabled = false))
          _ <- boState.upsertFinish(finTarget.copy(enabled = false))
          _ <- boState.upsertPrintingMethod(pmTarget.copy(enabled = false))
          _ <- boState.upsertRule(ruleTarget.copy(enabled = false))

          cat1   = boState.catalog.get.getOrElse(fail("Expected updated catalog"))
          rs1    = boState.ruleset.get.getOrElse(fail("Expected updated ruleset"))
          enHtml = Dom.renderHtml(boUi)
          _      = boState.setLanguage(Language.Cs)
          csHtml = Dom.renderHtml(boUi)

          _ <- boState.upsertShowcaseListing(scTarget.copy(enabled = true))
          _ <- boState.upsertCategory(catTarget.copy(enabled = true))
          _ <- sfState.settled
          list3 = sfState.listingsRef.get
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
