package mpbuilder.app
package dev

import mpbuilder.artwork.dev.ArtworkDevSeeder
import mpbuilder.customers.dev.CustomerDevSeeder
import mpbuilder.identity.IdentityService
import mpbuilder.identity.demo.SampleIdentity
import mpbuilder.ordering.dev.OrderingDevSeeder
import mpbuilder.platform.db.Database
import mpbuilder.shared.*

/** Local development DB seeder: fills an EMPTY database with catalog & pricing PLUS demo customers, orders, delivery
  * settings, artwork submissions and demo staff / customer logins (idempotent).
  */
object DemoSeeder:

  /** Seeds an empty database; the demo artworks' files go into `blobs`. */
  def seedIfEmpty(db: Database, identity: IdentityService, blobs: BlobStorage): Either[BlobError, Unit] =
    either {
      val (catalog, pricing) = PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
      val customers          = CustomerDevSeeder.seedIfEmpty(db)
      val ordering           = OrderingDevSeeder.seedIfEmpty(db)
      val artwork            = ArtworkDevSeeder.seedIfEmpty(db, blobs).ok
      val logins             = SampleIdentity.registerDemoCredentials(identity)
      PlatformLog.info(
        s"Dev DB seeder: catalog=$catalog pricing=$pricing customers=$customers ordering=$ordering " +
          s"artwork=$artwork newCredentials=$logins"
      )
    }
