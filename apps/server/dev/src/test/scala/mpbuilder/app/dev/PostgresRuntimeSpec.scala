package mpbuilder.app
package dev

import mpbuilder.artwork.{ArtworkStoragePolicy, FileUpload, UploadPurpose}
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.demo.SampleCompanyRegistry
import mpbuilder.identity.{SessionSubject, SessionToken}
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.notifications.{DeliveryStatus, NotificationChannel, NotificationKind}
import mpbuilder.ordering.*
import mpbuilder.ordering.demo.SampleDeliveryCatalog
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.{Database, DbConfig, PostgresTestSupport}
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.testkit.OxSpec
import mpbuilder.ui.files.{BrowserPickedFile, FileSlicer, UploadTransport}
import ox.{Ox, supervised}

import java.nio.file.{Files, Path}
import scala.concurrent.duration.*

/** Phase 3: the facades running entirely on PostgreSQL — seeded, exercised, and rebuilt
  * from scratch against the same database (simulated server restart).
  */
class PostgresRuntimeSpec extends OxSpec:

  private val adminEmail = SampleIdentity.adminEmployeePrincipal.email
  private val staffPass  = SampleIdentity.demoEmployeePassword
  private val pdf        = "%PDF-1.7\n%%EOF".getBytes("UTF-8")

  final case class FirstRun(
      orderId: OrderId,
      history: List[OrderStatusEvent],
      artworkKey: BlobKey,
      seededOrders: Int,
      guestSession: SessionToken
  )

  /** Opens a pool on `cfg` (closed with the scope) and wires every PostgreSQL-backed service on it. */
  private def runtime(cfg: DbConfig, blobDir: Path)(using Ox): PostgresRuntime.PostgresServices =
    val db = Database.make(cfg, PostgresRuntime.migrationSets).orDieAny
    PostgresRuntime.services(
      db,
      new LocalFileBlobStorage(blobDir),
      ArtworkStoragePolicy.default,
      SampleCompanyRegistry.registry
    )

  private def firstRun(rt: PostgresRuntime.PostgresServices): FirstRun =
    val sf     = rt.storefront
    val bo     = rt.backoffice
    val _      = DemoSeeder.seedIfEmpty(rt.db, rt.identity, rt.blobs).orDieAny
    val admin  = bo.loginStaff(adminEmail, staffPass).orDieAny
    val seeded = bo.listOrders(admin.session.token, OrderFilter()).orDieAny
    val cat    = sf.getCatalog
    val bcCat  = cat.categories(SampleCatalog.businessCardsId)
    val cmd    = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-pg"), bcCat.id, bcCat.presets.head)
    val _      = sf.configureAndQuote(cmd, Currency.CZK, ManufacturingSpeed.Standard, None, None, Language.En).orDieAny
    val guest  = sf.startSession
    val upload = UploadTransport
      .ofStorefront(sf, FileSlicer.inMemory)
      .upload(guest.token, UploadPurpose.Original, BrowserPickedFile.inMemory("front.pdf", pdf), _ => ())
      .orDieAny
    val draft = sf
      .uploadDraftArtwork(
        guest.token,
        cmd.components.head.key,
        Dimension2D.unsafeMm(90, 50),
        Some(2),
        ArtworkUploadPayload(FileUpload(upload))
      )
      .orDieAny
    val item    = QuickOrderItem(cmd, Currency.CZK)
    val confirm = sf
      .submitCheckout(
        guest.token,
        SubmitCheckoutCmd(
          source = CheckoutSource.QuickSingleLine(item),
          customer = OrderCustomerSnapshot(
            customerId = None,
            segment = CustomerSegment.Individual,
            fullName = NonEmptyString.unsafe("Tereza Persistent"),
            email = EmailAddress.unsafe("tereza@example.cz")
          ),
          billingAddress = Address(
            NonEmptyString.unsafe("Spálená 12"),
            NonEmptyString.unsafe("Praha"),
            NonEmptyString.unsafe("11000"),
            NonEmptyString.unsafe("CZ")
          ),
          deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
          paymentMethod = PaymentMethod.BankTransferQR,
          customerNote = None
        )
      )
      .orDieAny
    val orderId = confirm.order.id
    val _       = bo.acceptOrder(admin.session.token, orderId, None).orDieAny
    val _       = bo.advanceOrderStage(admin.session.token, orderId, OrderStatus.InProduction, None).orDieAny
    val noted   = bo.addOrderInternalNote(admin.session.token, orderId, NonEmptyString.unsafe("persist me")).orDieAny
    FirstRun(orderId, noted.statusHistory, draft.latestRevision.file.original.key, seeded.size, guest.token)

  "Phase 3 — facades on PostgreSQL" - {
    "seeded database serves the facades and all state survives a full runtime rebuild".timeout(5.minutes) in {
      val cfg     = PostgresTestSupport.freshDatabaseConfig()
      val blobDir = Files.createTempDirectory("pg-blobs-")
      val first   = supervised(firstRun(runtime(cfg, blobDir)))
      val (order, total, guest, due, mails) = supervised {
        val rt    = runtime(cfg, blobDir)
        val _     = DemoSeeder.seedIfEmpty(rt.db, rt.identity, rt.blobs).orDieAny // must be a no-op now
        val admin = rt.backoffice.loginStaff(adminEmail, staffPass).orDieAny
        val order = rt.backoffice.getOrder(admin.session.token, first.orderId).orDieAny
        val all   = rt.backoffice.listOrders(admin.session.token, OrderFilter()).orDieAny
        val guest = rt.storefront.currentSession(first.guestSession).orDieAny
        val due   = rt.notifications.dispatchDue
        val mails = rt.notifications.listForOrder(first.orderId)
        (order, all.size, guest, due, mails)
      }
      val stored = Files.readAllBytes(blobDir.resolve(first.artworkKey.value))
      assert(first.seededOrders == 4)
      assert(order.status == OrderStatus.InProduction)
      assert(order.statusHistory == first.history)
      assert(order.internalNotes.exists(_.text.value == "persist me"))
      assert(total == 5)
      assert(guest.session.subject.isInstanceOf[SessionSubject.Guest]) // guest sessions survive restarts
      assert(stored.sameElements(pdf))
      // restart-safe IDs come from platform.id_sequence (starts at 10000)
      assert(first.orderId.value.stripPrefix("ord-").toLongOption.exists(_ >= 10000L))
      // Customer notifications queued before restart survive in PostgreSQL and dispatch after rebuild.
      assert(due.sent == 2 && due.failed == 0)
      assert(mails.map(_.kind).toSet == Set(NotificationKind.OrderReceived, NotificationKind.OrderAccepted))
      assert(mails.forall(n => n.channel == NotificationChannel.Email && n.status == DeliveryStatus.Sent))
    }
  }
