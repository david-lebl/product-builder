package mpbuilder.artwork
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.artwork.sample.ArtworkSampleWiring
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*

class ArtworkRepositoryContractSpec extends Test[Any]:

  private type Fresh = ArtworkRepository < (Async & Scope & Abort[Throwable])

  private def inMemory: Fresh = ArtworkSampleWiring.repository(seedSampleArtworks = false)
  private def postgres: Fresh = PostgresTestSupport.database(List(ArtworkDb.migrations)).map(ArtworkDb.repository)

  private val seeds = ArtworkSampleWiring.seedArtworks.values.toList.sortBy(_.id.value)

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "sample submissions (with revisions & preflight reports) round-trip" in {
        for
          repo <- fresh
          _    <- Kyo.foreachDiscard(seeds)(repo.save)
          back <- Kyo.foreach(seeds)(s => repo.findById(s.id))
        yield assert(back == seeds.map(Some(_)))
      }

      "status changes, new revisions and re-evaluated preflight round-trip" in {
        val base = seeds.head
        val t0   = java.time.Instant.parse("2026-04-01T08:00:00Z")
        val req  = PreflightRequirement(expectedTrimSize = base.latest.extractedSpecs.trimSize, requiredBleed = NonNegativeMm.unsafe(3))
        def ok[A](e: Either[ArtworkError, A]): A = e.fold(err => throw new RuntimeException(err.message), identity)
        val changes  = ok(base.requestChanges(NonEmptyString.unsafe("Bleed missing")))
        val revised  = ok(changes.addRevision(base.latest.file, base.latest.extractedSpecs, None, t0)).withPreflight(req, t0.plusSeconds(5))
        val approved = ok(revised.approve(EmployeeId.unsafe("emp-3"), overrideFailures = true, t0.plusSeconds(10)))
        val rejected = ok(base.copy(id = ArtworkId.unsafe("art-rej")).reject(NonEmptyString.unsafe("Wrong product")))
        for
          repo  <- fresh
          _     <- repo.save(changes)
          back1 <- repo.findById(base.id)
          _     <- repo.save(revised)
          back2 <- repo.findById(base.id)
          _     <- repo.save(approved)
          back3 <- repo.findById(base.id)
          _     <- repo.save(rejected)
          back4 <- repo.findById(rejected.id)
        yield
          assert(back1.contains(changes))
          assert(back2.contains(revised))
          assert(back3.contains(approved))
          assert(back4.contains(rejected))
      }

      "find by owner distinguishes guest drafts, customer drafts with the same ref, and order lines, and transfers drafts" in {
        val guestShopper = Shopper.Guest(GuestId.unsafe("same-42"))
        val custShopper  = Shopper.Customer(CustomerId.unsafe("same-42"))
        val draftGuest   = seeds.head.copy(id = ArtworkId.unsafe("art-draft-g"), owner = ArtworkOwner.Draft(guestShopper))
        val draftCust    = seeds.head.copy(id = ArtworkId.unsafe("art-draft-c"), owner = ArtworkOwner.Draft(custShopper))
        val line0        = seeds.head.copy(id = ArtworkId.unsafe("art-l0"), owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 0))
        val line1        = seeds.head.copy(id = ArtworkId.unsafe("art-l1"), owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 1))
        for
          repo  <- fresh
          _     <- Kyo.foreachDiscard(List(draftGuest, draftCust, line0, line1))(repo.save)
          gList <- repo.findByOwner(ArtworkOwner.Draft(guestShopper))
          cList <- repo.findByOwner(ArtworkOwner.Draft(custShopper))
          l1    <- repo.findByOwner(ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 1))
          moved <- repo.reassignDraftOwner(guestShopper, custShopper)
          gPost <- repo.findByOwner(ArtworkOwner.Draft(guestShopper))
          cPost <- repo.findByOwner(ArtworkOwner.Draft(custShopper))
          _     <- repo.delete(draftCust.id)
          cRem  <- repo.findByOwner(ArtworkOwner.Draft(custShopper))
        yield
          assert(gList.map(_.id) == List(draftGuest.id))
          assert(cList.map(_.id) == List(draftCust.id))
          assert(l1.map(_.id) == List(line1.id))
          assert(moved == 1)
          assert(gPost.isEmpty)
          assert(cPost.map(_.id).toSet == Set(draftGuest.id, draftCust.id))
          assert(cRem.map(_.id) == List(draftGuest.id))
      }
    }

  "Artwork repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
  }
