package mpbuilder.design
package db

import core.*
import kyo.*
import kyo.test.*
import mpbuilder.design.memory.DesignMemory
import mpbuilder.platform.PostgresTestSupport
import mpbuilder.shared.*

import java.time.Instant

class DesignRepositoryContractSpec extends Test[Any]:

  private type FreshRepos = DesignMemory.Repositories < (Async & Scope & Abort[Throwable])

  private def inMemory: FreshRepos = DesignMemory.repositories

  private def postgres: FreshRepos =
    PostgresTestSupport.database(List(DesignDb.migrations)).map { db =>
      DesignMemory.Repositories(
        projects = DesignDb.projectRepository(db),
        assets = DesignDb.assetRepository(db),
        snapshots = DesignDb.snapshotRepository(db),
        outputs = DesignDb.outputRepository(db)
      )
    }

  private val t0       = Instant.parse("2026-12-08T10:00:00Z")
  private val guest    = Shopper.Guest(GuestId.unsafe("guest-1"))
  private val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))
  private val sticker  = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)

  private def contract(label: String, fresh: => FreshRepos): Unit =
    label - {
      "projects round-trip across Draft, Submitted, Archived and owner queries" in {
        val p1 = DesignProject(
          DesignId.unsafe("d-1"),
          "Sticker 1",
          guest,
          sticker,
          1L,
          DesignStatus.Draft,
          t0,
          t0
        )
        val p1Sub = p1.copy(
          owner = customer,
          revision = 2L,
          status = DesignStatus.Submitted(ArtworkId.unsafe("art-1"), t0.plusSeconds(30)),
          updatedAt = t0.plusSeconds(30)
        )
        CallContext.asSystem("test") {
          for
            repos  <- fresh
            _      <- repos.projects.save(p1)
            found1 <- repos.projects.findById(p1.id)
            byG    <- repos.projects.findByOwner(guest)
            _      <- repos.projects.save(p1Sub)
            found2 <- repos.projects.findById(p1.id)
            byG2   <- repos.projects.findByOwner(guest)
            byC    <- repos.projects.findByOwner(customer)
            _      <- repos.projects.delete(p1.id)
            gone   <- repos.projects.findById(p1.id)
          yield
            assert(found1.contains(p1))
            assert(byG == List(p1))
            assert(found2.contains(p1Sub))
            assert(byG2.isEmpty)
            assert(byC == List(p1Sub))
            assert(gone.isEmpty)
        }
      }

      "assets enforce per-owner visibility and transfer cleanly from guest to customer" in {
        val sha = Sha256.digest("photo-bytes".getBytes("UTF-8"))
        val rec = DesignAssetRecord(
          id = DesignAssetRecord.idForSha256(sha),
          sha256 = sha,
          storageKey = DesignAssetArea.assetKey(sha).toOption.get,
          fileName = NonEmptyString.unsafe("logo.png"),
          format = FileFormat.Png,
          pixelWidth = 1000,
          pixelHeight = 1000,
          size = ByteSize.fromBytes(2048),
          createdAt = t0
        )
        CallContext.asSystem("test") {
          for
            repos   <- fresh
            _       <- repos.assets.save(rec, guest)
            gFound  <- repos.assets.findOwnedById(guest, rec.id)
            cHidden <- repos.assets.findOwnedById(customer, rec.id)
            byShaG  <- repos.assets.findOwnedBySha256s(guest, List(sha))
            moved   <- repos.assets.transferOwner(guest, customer)
            gAfter  <- repos.assets.findOwnedById(guest, rec.id)
            cAfter  <- repos.assets.findOwnedById(customer, rec.id)
            byIds   <- repos.assets.findByIds(Set(rec.id))
          yield
            assert(gFound.contains(rec))
            assert(cHidden.isEmpty)
            assert(byShaG == List(rec))
            assert(moved == 1)
            assert(gAfter.isEmpty)
            assert(cAfter.contains(rec))
            assert(byIds == Map(rec.id -> rec))
        }
      }

      "snapshots and production outputs with multiple files round-trip by id and order" in {
        val orderId = OrderId.unsafe("ord-99")
        val snap    = DesignSnapshot(
          id = DesignSnapshotId.unsafe("snap-99"),
          designId = DesignId.unsafe("d-99"),
          sourceRevision = 4L,
          name = "Die-cut sticker",
          document = sticker,
          orderId = orderId,
          lineIndex = 0,
          componentKey = ComponentKey.Main,
          artworkId = ArtworkId.unsafe("art-99"),
          createdAt = t0
        )
        val out = ProductionOutput(
          id = ProductionOutputId.unsafe("out-99"),
          snapshotId = snap.id,
          orderId = orderId,
          lineIndex = 0,
          componentKey = ComponentKey.Main,
          artworkId = snap.artworkId,
          profileId = ProductionProfiles.SummaGoSignSplit.id,
          profileName = ProductionProfiles.SummaGoSignSplit.name,
          ripProvider = RipProvider.GoSign,
          packaging = OutputPackaging.SeparatePrintAndCut,
          status = ProductionOutputStatus.Ready,
          files = List(
            ProductionFile(
              ProductionFileRole.Cut,
              NonEmptyString.unsafe("sticker-cut.pdf"),
              BlobKey.unsafe("production/ord-99/out-99/cut.pdf"),
              FileFormat.Pdf,
              ByteSize.fromBytes(512),
              Sha256.digest("cut".getBytes("UTF-8"))
            ),
            ProductionFile(
              ProductionFileRole.Print,
              NonEmptyString.unsafe("sticker-print.pdf"),
              BlobKey.unsafe("production/ord-99/out-99/print.pdf"),
              FileFormat.Pdf,
              ByteSize.fromBytes(1024),
              Sha256.digest("print".getBytes("UTF-8"))
            )
          ),
          requestedBy = Some(EmployeeId.unsafe("emp-1")),
          createdAt = t0,
          completedAt = Some(t0.plusSeconds(2)),
          includeWhiteUnderprint = true
        )
        val queuedOut = out.copy(
          id = ProductionOutputId.unsafe("out-queued"),
          status = ProductionOutputStatus.Queued,
          files = Nil,
          requestedBy = None,
          completedAt = None
        )
        CallContext.asSystem("test") {
          for
            repos    <- fresh
            _        <- repos.snapshots.insert(snap)
            gotSnap  <- repos.snapshots.findById(snap.id)
            byOrdS   <- repos.snapshots.findByOrder(orderId)
            _        <- repos.outputs.save(out)
            gotOut   <- repos.outputs.findById(out.id)
            byOrdO   <- repos.outputs.findByOrder(orderId)
            _        <- repos.outputs.save(queuedOut)
            claim1   <- repos.outputs.claimQueued(10)
            claim2   <- repos.outputs.claimQueued(10)
            requeued <- repos.outputs.requeueStaleGenerating(Instant.now().plusSeconds(60))
            claim3   <- repos.outputs.claimQueued(10)
          yield
            assert(gotSnap.contains(snap))
            assert(byOrdS == List(snap))
            assert(gotOut.contains(out))
            assert(byOrdO == List(out))
            assert(claim1.map(_.id) == List(queuedOut.id))
            assert(claim1.head.status == ProductionOutputStatus.Generating && claim1.head.includeWhiteUnderprint)
            assert(claim2.isEmpty)
            assert(requeued == 1)
            assert(claim3.map(_.id) == List(queuedOut.id))
        }
      }
    }

  contract("In-memory design repositories", inMemory)
  contract("PostgreSQL design repositories", postgres)
