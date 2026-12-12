package mpbuilder.artwork
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.artwork.demo.SampleArtworks
import mpbuilder.artwork.memory.ArtworkMemory
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*

class ArtworkRepositoryContractSpec extends Test[Any]:

  private type Fresh = ArtworkRepository < (Async & Scope & Abort[Throwable])

  private def inMemory: Fresh = ArtworkMemory.repository()
  private def postgres: Fresh = PostgresTestSupport.database(List(ArtworkDb.migrations)).map(ArtworkDb.repository)

  private type FreshUploads = StagedUploadRepository < (Async & Scope & Abort[Throwable])

  private def inMemoryUploads: FreshUploads = StagedUploadRepository.inMemory
  private def postgresUploads: FreshUploads =
    PostgresTestSupport.database(List(ArtworkDb.migrations)).map(ArtworkDb.stagedUploads)

  private val seeds = SampleArtworks.submissions

  private def contract(label: String, fresh: => Fresh): Unit =
    label - {
      "sample submissions (with revisions & preflight reports) round-trip" in {
        CallContext.asSystem("test") {
          for
            repo <- fresh
            _    <- Kyo.foreachDiscard(seeds)(repo.save)
            back <- Kyo.foreach(seeds)(s => repo.findById(s.id))
          yield assert(back == seeds.map(Some(_)))
        }
      }

      "status changes, new revisions and re-evaluated preflight round-trip" in {
        val base = seeds.head
        val t0   = java.time.Instant.parse("2026-04-01T08:00:00Z")
        val req  = PreflightRequirement(
          expectedTrimSize = base.latest.extractedSpecs.trimSize,
          requiredBleed = NonNegativeMm.unsafe(3)
        )
        def ok[A](e: Either[ArtworkError, A]): A = e.fold(err => throw new RuntimeException(err.message), identity)
        val changes                              = ok(base.requestChanges(NonEmptyString.unsafe("Bleed missing")))
        val revised = ok(changes.addRevision(base.latest.file, base.latest.extractedSpecs, None, t0, cap = None))
          .withPreflight(req, t0.plusSeconds(5))
        val approved = ok(revised.approve(EmployeeId.unsafe("emp-3"), overrideFailures = true, t0.plusSeconds(10)))
        val rejected = ok(base.copy(id = ArtworkId.unsafe("art-rej")).reject(NonEmptyString.unsafe("Wrong product")))
        CallContext.asSystem("test") {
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
      }

      "find by owner distinguishes guest drafts, customer drafts and order lines" in {
        val guest    = ArtworkOwner.Draft(Shopper.Guest(GuestId.unsafe("guest-42")))
        val customer = ArtworkOwner.Draft(Shopper.Customer(CustomerId.unsafe("guest-42")))
        val draft    = seeds.head.copy(id = ArtworkId.unsafe("art-draft-x"), owner = guest)
        val custDft  = seeds.head.copy(id = ArtworkId.unsafe("art-draft-c"), owner = customer)
        val line0    = seeds.head.copy(
          id = ArtworkId.unsafe("art-l0"),
          owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 0)
        )
        val line1 = seeds.head.copy(
          id = ArtworkId.unsafe("art-l1"),
          owner = ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 1)
        )
        CallContext.asSystem("test") {
          for
            repo  <- fresh
            _     <- Kyo.foreachDiscard(List(draft, custDft, line0, line1))(repo.save)
            d     <- repo.findByOwner(guest)
            c     <- repo.findByOwner(customer)
            l1    <- repo.findByOwner(ArtworkOwner.OrderLineRef(OrderId.unsafe("ord-x"), 1))
            _     <- repo.delete(draft.id)
            dGone <- repo.findByOwner(guest)
          yield
            assert(d.map(_.id) == List(draft.id))
            assert(c.map(_.id) == List(custDft.id))
            assert(l1.map(_.id) == List(line1.id))
            assert(dGone.isEmpty)
        }
      }
    }

  private def uploadsContract(label: String, fresh: => FreshUploads): Unit =
    label - {
      val t0 = java.time.Instant.parse("2026-04-01T08:00:00Z")
      def staged(
          n: Int,
          owner: UploadOwner,
          expiresAt: java.time.Instant,
          transfer: UploadTransfer = UploadTransfer.ThroughApi(512.bytes)
      ) =
        StagedUpload(
          id = UploadId.unsafe(f"upl_$n%032x"),
          owner = owner,
          purpose = if n % 2 == 0 then UploadPurpose.Original else UploadPurpose.Preview,
          fileName = NonEmptyString.unsafe(s"file-$n.pdf"),
          declaredSize = ByteSize.fromBytes(1000L + n),
          transfer = transfer,
          state = StagedUploadState.Receiving(PartNumber.First),
          createdAt = t0,
          expiresAt = expiresAt
        )
      val guest    = staged(1, UploadOwner.Shopper(Shopper.Guest(GuestId.unsafe("guest-1"))), t0.plusSeconds(60))
      val customer = staged(2, UploadOwner.Shopper(Shopper.Customer(CustomerId.unsafe("cust-1"))), t0.plusSeconds(120))
      val staff   = staged(3, UploadOwner.Staff(EmployeeId.unsafe("emp-1")), t0.plusSeconds(180), UploadTransfer.Direct)
      val content = VerifiedContent(FileFormat.Pdf, ByteSize.fromBytes(1002L), Sha256.digest("x".getBytes("UTF-8")))
      val other   = VerifiedContent(FileFormat.Png, ByteSize.fromBytes(1002L), Sha256.digest("y".getBytes("UTF-8")))
      def receiving(n: Int) = StagedUploadState.Receiving(PartNumber(n).toOption.get)

      "staged uploads round-trip in every state and transfer mode, for every owner kind" in {
        CallContext.asSystem("test") {
          for
            repo  <- fresh
            _     <- Kyo.foreachDiscard(List(guest, customer, staff))(repo.insert)
            back0 <- Kyo.foreach(List(guest, customer, staff))(u => repo.find(u.id))
            _     <- repo.transition(guest.id, receiving(0), receiving(2))
            _     <- repo.transition(customer.id, receiving(0), StagedUploadState.Received(content))
            _     <- repo.transition(staff.id, receiving(0), StagedUploadState.Claiming(content))
            back1 <- Kyo.foreach(List(guest, customer, staff))(u => repo.find(u.id).map(_.map(_.state)))
            none  <- repo.find(UploadId.unsafe("upl_" + "f" * 32))
          yield
            assert(back0 == List(Some(guest), Some(customer), Some(staff)))
            assert(
              back1 == List(
                Some(receiving(2)),
                Some(StagedUploadState.Received(content)),
                Some(StagedUploadState.Claiming(content))
              )
            )
            assert(none.isEmpty)
        }
      }

      "transition is a compare-and-set on the whole state that never rewrites anything else" in {
        CallContext.asSystem("test") {
          for
            repo     <- fresh
            _        <- repo.insert(guest)
            advanced <- repo.transition(guest.id, receiving(0), receiving(1))
            stale    <- repo.transition(guest.id, receiving(0), receiving(5))
            same     <- repo.transition(guest.id, receiving(1), receiving(1))
            received <- repo.transition(guest.id, receiving(1), StagedUploadState.Received(content))
            wrongC   <- repo.transition(guest.id, StagedUploadState.Received(other), StagedUploadState.Claiming(other))
            claiming <- repo.transition(
              guest.id,
              StagedUploadState.Received(content),
              StagedUploadState.Claiming(content)
            )
            twice <- repo.transition(guest.id, StagedUploadState.Received(content), StagedUploadState.Claiming(content))
            released <- repo.transition(
              guest.id,
              StagedUploadState.Claiming(content),
              StagedUploadState.Received(content)
            )
            restart <- repo.transition(guest.id, StagedUploadState.Received(content), receiving(0))
            back    <- repo.find(guest.id)
          yield
            assert(advanced && !stale && same && received && !wrongC && claiming && !twice && released && restart)
            assert(back.contains(guest))
        }
      }

      "a removed upload is never resurrected by a transition" in {
        CallContext.asSystem("test") {
          for
            repo    <- fresh
            _       <- repo.insert(guest)
            removed <- repo.remove(guest.id)
            moved   <- repo.transition(guest.id, receiving(0), receiving(1))
            back    <- repo.find(guest.id)
            unknown <- repo.transition(UploadId.unsafe("upl_" + "e" * 32), receiving(0), receiving(1))
          yield assert(removed && !moved && back.isEmpty && !unknown)
        }
      }

      "countOpen counts an owner's unexpired uploads" in {
        val guest2 = staged(4, guest.owner, t0.plusSeconds(30))
        CallContext.asSystem("test") {
          for
            repo   <- fresh
            _      <- Kyo.foreachDiscard(List(guest, guest2, customer, staff))(repo.insert)
            early  <- repo.countOpen(guest.owner, t0)
            later  <- repo.countOpen(guest.owner, t0.plusSeconds(30))
            gone   <- repo.countOpen(guest.owner, t0.plusSeconds(60))
            staffN <- repo.countOpen(staff.owner, t0)
            nobody <- repo.countOpen(UploadOwner.Staff(EmployeeId.unsafe("emp-9")), t0)
          yield assert(early == 2 && later == 1 && gone == 0 && staffN == 1 && nobody == 0)
        }
      }

      "transferOwner moves only the given owner's uploads" in {
        val guest2 = staged(4, guest.owner, t0.plusSeconds(60))
        val other  = staged(5, UploadOwner.Shopper(Shopper.Guest(GuestId.unsafe("guest-9"))), t0.plusSeconds(60))
        val to     = UploadOwner.Shopper(Shopper.Customer(CustomerId.unsafe("cust-7")))
        CallContext.asSystem("test") {
          for
            repo  <- fresh
            _     <- Kyo.foreachDiscard(List(guest, guest2, other, staff))(repo.insert)
            moved <- repo.transferOwner(guest.owner, to)
            back  <- Kyo.foreach(List(guest, guest2, other, staff))(u => repo.find(u.id))
          yield
            assert(moved == 2)
            assert(back.flatten.map(_.owner) == List(to, to, other.owner, staff.owner))
        }
      }

      "remove succeeds once; expired lists uploads at or past their expiry" in {
        CallContext.asSystem("test") {
          for
            repo    <- fresh
            _       <- Kyo.foreachDiscard(List(guest, customer, staff))(repo.insert)
            first   <- repo.remove(guest.id)
            second  <- repo.remove(guest.id)
            gone    <- repo.find(guest.id)
            expired <- repo.expired(t0.plusSeconds(120))
          yield
            assert(first && !second && gone.isEmpty)
            assert(expired.map(_.id) == List(customer.id))
        }
      }
    }

  "Artwork repository contract" - {
    contract("in-memory", inMemory)
    contract("postgres", postgres)
    uploadsContract("staged uploads in-memory", inMemoryUploads)
    uploadsContract("staged uploads postgres", postgresUploads)
  }
