package mpbuilder.app
package dev

import kyo.*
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
  def seedIfEmpty(db: Database, identity: IdentityService, blobs: BlobStorage)(using
      Frame
  ): Unit < (Async & Abort[BlobError]) =
    for
      (catalog, pricing) <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
      customers          <- CustomerDevSeeder.seedIfEmpty(db)
      ordering           <- OrderingDevSeeder.seedIfEmpty(db)
      artwork            <- ArtworkDevSeeder.seedIfEmpty(db, blobs)
      logins             <- CallContext.asSystem("dev-seeder")(SampleIdentity.registerDemoCredentials(identity))
      _                  <- Log.info(
        s"Dev DB seeder: catalog=$catalog pricing=$pricing customers=$customers ordering=$ordering " +
          s"artwork=$artwork newCredentials=$logins"
      )
    yield ()
