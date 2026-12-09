package mpbuilder.app
package dev

import kyo.*
import mpbuilder.artwork.dev.ArtworkDevSeeder
import mpbuilder.customers.dev.CustomerDevSeeder
import mpbuilder.identity.{IdentityService, Principal, RegisterPasswordCmd}
import mpbuilder.identity.sample.SampleIdentity
import mpbuilder.ordering.dev.OrderingDevSeeder
import mpbuilder.platform.db.Database
import mpbuilder.shared.*

/** Local development DB seeder: fills an EMPTY database with catalog & pricing PLUS demo customers, orders, delivery
  * settings, artwork submissions and demo staff / customer logins (idempotent).
  */
object DemoSeeder:

  /** Registers demo customer & staff password credentials (idempotent). Returns how many were new. */
  def seedDemoCredentials(svc: IdentityService): Int < Async =
    val customers = SampleIdentity.demoCustomerLogins.map { case (cid, name, email) =>
      RegisterPasswordCmd(
        Principal.Customer(cid, NonEmptyString.unsafe(name), email),
        email,
        SampleIdentity.demoCustomerPassword
      )
    }
    val staff =
      SampleIdentity.demoStaff.map(emp => RegisterPasswordCmd(emp, emp.email, SampleIdentity.demoEmployeePassword))
    Kyo.foldLeft(customers ++ staff)(0)((n, cmd) =>
      svc.registerPasswordCredential(cmd).either.map(r => if r.isRight then n + 1 else n)
    )

  /** Seeds an empty database; the demo artworks' files go into `blobs`. */
  def seedIfEmpty(db: Database, identity: IdentityService, blobs: BlobStorage)(using
      Frame
  ): Unit < (Async & Abort[BlobError]) =
    for
      (catalog, pricing) <- PostgresRuntime.seedCatalogAndPricingIfEmpty(db)
      customers          <- CustomerDevSeeder.seedIfEmpty(db)
      ordering           <- OrderingDevSeeder.seedIfEmpty(db)
      artwork            <- ArtworkDevSeeder.seedIfEmpty(db, blobs)
      logins             <- seedDemoCredentials(identity)
      _                  <- Log.info(
        s"Dev DB seeder: catalog=$catalog pricing=$pricing customers=$customers ordering=$ordering " +
          s"artwork=$artwork newCredentials=$logins"
      )
    yield ()
