package mpbuilder.app

import kyo.*
import kyo.test.*
import mpbuilder.artwork.ArtworkStoragePolicy
import mpbuilder.catalog.sample.SampleCatalog
import mpbuilder.customers.{CompanyLookupError, CompanyRegistry, CustomerFilter, Ico, RegisteredCompany}
import mpbuilder.customers.db.CustomersDb
import mpbuilder.notifications.NotificationSender
import mpbuilder.notifications.templates.{BrandingSettings, EmailNotificationRenderer}
import mpbuilder.ordering.OrderFilter
import mpbuilder.ordering.db.OrderingDb
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.platform.blob.LocalFileBlobStorage
import mpbuilder.platform.db.Database
import mpbuilder.shared.*

import java.nio.file.Files

/** Verifies the production Postgres bootstrap seeds catalog & pricing ONLY (idempotently) and never
  * creates demo users, customers, or orders.
  */
class ProdRuntimeSpec extends Test[Any]:

  private val stubRegistry: CompanyRegistry = new CompanyRegistry:
    override def lookup(ico: Ico): RegisteredCompany < (Async & Abort[CompanyLookupError]) =
      Abort.fail(CompanyLookupError.NotFound(ico.value))

  "Prod PostgresRuntime" - {
    "seeds catalog and pricing idempotently without seeding demo customers, orders, or credentials".timeout(5.minutes) in {
      for
        dbCfg   <- PostgresTestSupport.freshDatabaseConfig
        blobDir <- Sync.defer(Files.createTempDirectory("prod-blobs-"))
        result  <- Scope.run {
                     for
                       db     <- Database.init(dbCfg, PostgresRuntime.migrationSets)
                       svc    <- PostgresRuntime.services(
                                   db = db,
                                   blobs = new LocalFileBlobStorage(blobDir, Some("/api/v1/blobs")),
                                   storagePolicy = ArtworkStoragePolicy.default,
                                   companyRegistry = stubRegistry,
                                   notificationRenderer = new EmailNotificationRenderer(BrandingSettings()),
                                   notificationSender = NotificationSender.logging,
                                 )
                       first  <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
                       second <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
                       cat    <- svc.storefront.getCatalog
                       custs  <- CustomersDb.service(db, svc.eventBus).listCustomers(CustomerFilter())
                       orders <- OrderingDb.services(db, svc.eventBus).orders.listOrders(OrderFilter())
                       login  <- svc.backoffice.loginStaff(
                                   EmailAddress.unsafe("admin@printshop.cz"),
                                   NonEmptyString.unsafe("staff1234"),
                                 ).either
                     yield (first, second, cat, custs, orders, login)
                   }
      yield
        val (first, second, cat, custs, orders, login) = result
        assert(first == (true, true))
        assert(second == (false, false))
        assert(cat.categories.contains(SampleCatalog.businessCardsId))
        assert(custs.isEmpty)
        assert(orders.isEmpty)
        assert(login.isLeft)
    }
  }
