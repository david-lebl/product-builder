package mpbuilder.app
package dev

import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.backoffice.*
import mpbuilder.catalog.*
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.identity.{SessionSubject, SessionToken}
import mpbuilder.identity.sample.SampleIdentity
import mpbuilder.notifications.{DeliveryStatus, NotificationChannel, NotificationKind, NotificationSender}
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.*
import mpbuilder.ordering.sample.SampleDeliveryCatalog
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.{Database, DbConfig}
import mpbuilder.shared.*
import mpbuilder.storefront.*
import kyo.*
import kyo.test.*

import java.nio.file.{Files, Path}

/** Phase 3: the facades running entirely on PostgreSQL — seeded, exercised, and rebuilt
  * from scratch against the same database (simulated server restart).
  */
class PostgresRuntimeSpec extends Test[Any]:

  private val adminEmail = SampleIdentity.adminEmployeePrincipal.email
  private val staffPass  = SampleIdentity.demoEmployeePassword
  private val pdf        = Chunk.from("%PDF-1.7\n%%EOF".getBytes("UTF-8"))

  final case class FirstRun(
      orderId: OrderId,
      history: List[OrderStatusEvent],
      artworkKey: String,
      seededOrders: Int,
      guestSession: SessionToken,
  )

  /** Opens a pool on `cfg` (closed with the scope) and wires every PostgreSQL-backed service on it. */
  private def runtime(cfg: DbConfig, blobDir: Path) =
    Database.init(cfg, PostgresRuntime.migrationSets).map(db =>
      PostgresRuntime.services(
        db = db,
        blobs = new LocalFileBlobStorage(blobDir, Some("/api/v1/blobs")),
        storagePolicy = ArtworkStoragePolicy.default,
        companyRegistry = SampleCompanyRegistry.registry,
        notificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
        notificationSender = NotificationSender.logging,
      )
    )

  private def firstRun(rt: PostgresRuntime.PostgresServices) =
    val sf = rt.storefront
    val bo = rt.backoffice
    for
      _       <- DemoSeeder.seedIfEmpty(rt.db, rt.identity)
      admin   <- bo.loginStaff(adminEmail, staffPass)
      seeded  <- bo.listOrders(admin.session.token, OrderFilter())
      cat     <- sf.getCatalog
      bcCat    = cat.categories(SampleCatalog.businessCardsId)
      cmd      = StorefrontTranslators.presetToConfigureCmd(ConfigurationId.unsafe("cfg-pg"), bcCat.id, bcCat.presets.head)
      quote   <- sf.configureAndQuote(cmd, Currency.CZK, ManufacturingSpeed.Standard, None, None, Language.En)
      guest   <- sf.startSession
      draft   <- sf.uploadDraftArtwork(
                   guest.token,
                   cmd.components.head.key,
                   Dimension2D.unsafeMm(90, 50),
                   Some(2),
                   ArtworkUploadPayload(
                     fileName = NonEmptyString.unsafe("front.pdf"),
                     downloadUrl = Some(NonEmptyString.unsafe(DataUrl.encode("application/pdf", pdf))),
                   ),
                 )
      item     = QuickOrderItem(cmd, Currency.CZK)
      confirm <- sf.submitCheckout(
                   guest.token,
                   SubmitCheckoutCmd(
                     source = CheckoutSource.QuickSingleLine(item),
                     customer = OrderCustomerSnapshot(
                       customerId = None,
                       segment = CustomerSegment.Individual,
                       fullName = NonEmptyString.unsafe("Tereza Persistent"),
                       email = EmailAddress.unsafe("tereza@example.cz"),
                     ),
                     billingAddress = Address(
                       NonEmptyString.unsafe("Spálená 12"), NonEmptyString.unsafe("Praha"),
                       NonEmptyString.unsafe("11000"), NonEmptyString.unsafe("CZ"),
                     ),
                     deliveryChoice = DeliveryOptionChoice.ShopPickup(SampleDeliveryCatalog.shopPragueId),
                     paymentMethod = PaymentMethod.BankTransferQR,
                     customerNote = None,
                   )
                 )
      orderId  = confirm.order.id
      _       <- bo.acceptOrder(admin.session.token, orderId, None)
      _       <- bo.advanceOrderStage(admin.session.token, orderId, OrderStatus.InProduction, None)
      noted   <- bo.addOrderInternalNote(admin.session.token, orderId, NonEmptyString.unsafe("persist me"))
    yield FirstRun(orderId, noted.statusHistory, draft.latestRevision.file.storageKey.value, seeded.size, guest.token)

  "Phase 3 — facades on PostgreSQL" - {
    "seeded database serves the facades and all state survives a full runtime rebuild".timeout(5.minutes) in {
      for
        cfg     <- PostgresTestSupport.freshDatabaseConfig
        blobDir <- Sync.defer(Files.createTempDirectory("pg-blobs-"))
        first   <- Scope.run(runtime(cfg, blobDir).map(firstRun))
        second  <- Scope.run {
                     runtime(cfg, blobDir).map { rt =>
                       for
                         _     <- DemoSeeder.seedIfEmpty(rt.db, rt.identity) // must be a no-op now
                         admin <- rt.backoffice.loginStaff(adminEmail, staffPass)
                         order <- rt.backoffice.getOrder(admin.session.token, first.orderId)
                         all   <- rt.backoffice.listOrders(admin.session.token, OrderFilter())
                         guest <- rt.storefront.currentSession(first.guestSession)
                         due   <- rt.notifications.dispatchDue
                         mails <- rt.notifications.listForOrder(first.orderId)
                       yield (order, all.size, guest, due, mails)
                     }
                   }
        (order, total, guest, due, mails) = second
        stored  <- Sync.defer(Files.readAllBytes(blobDir.resolve(first.artworkKey)))
      yield
        assert(first.seededOrders == 4)
        assert(order.status == OrderStatus.InProduction)
        assert(order.statusHistory == first.history)
        assert(order.internalNotes.exists(_.text.value == "persist me"))
        assert(total == 5)
        assert(guest.session.subject.isInstanceOf[SessionSubject.Guest]) // guest sessions survive restarts
        assert(Chunk.from(stored) == pdf)
        // restart-safe IDs come from platform.id_sequence (starts at 10000)
        assert(first.orderId.value.stripPrefix("ord-").toLongOption.exists(_ >= 10000L))
        // Customer notifications queued before restart survive in PostgreSQL and dispatch after rebuild.
        assert(due.sent == 2 && due.failed == 0)
        assert(mails.map(_.kind).toSet == Set(NotificationKind.OrderReceived, NotificationKind.OrderAccepted))
        assert(mails.forall(n => n.channel == NotificationChannel.Email && n.status == DeliveryStatus.Sent))
    }
  }
