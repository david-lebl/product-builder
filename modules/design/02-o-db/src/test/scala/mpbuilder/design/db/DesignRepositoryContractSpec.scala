package mpbuilder.design
package db

import core.*
import mpbuilder.testkit.OxSpec
import mpbuilder.design.memory.DesignMemory
import mpbuilder.platform.db.PostgresTestSupport
import mpbuilder.shared.*
import ox.{Ox, supervised}

import java.time.Instant

class DesignRepositoryContractSpec extends OxSpec:

  private type FreshRepos = Ox ?=> DesignMemory.Repositories

  private def inMemory: FreshRepos = DesignMemory.repositories

  private def postgres: FreshRepos =
    val db = PostgresTestSupport.database(List(DesignDb.migrations))
    DesignMemory.Repositories(
      projects = DesignDb.projectRepository(db),
      assets = DesignDb.assetRepository(db),
      snapshots = DesignDb.snapshotRepository(db),
      outputs = DesignDb.outputRepository(db)
    )

  private val t0       = Instant.parse("2026-12-08T10:00:00Z")
  private val guest    = Shopper.Guest(GuestId.unsafe("guest-1"))
  private val customer = Shopper.Customer(CustomerId.unsafe("cust-1"))
  private val sticker  = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)

  private def contract(label: String, make: FreshRepos): Unit =
    def fresh(using Ox): DesignMemory.Repositories = make
    label - {
      "projects round-trip across Draft, Submitted, Archived and owner queries" in supervised {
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
        val repos  = fresh
        repos.projects.save(p1)
        val found1 = repos.projects.findById(p1.id)
        val byG    = repos.projects.findByOwner(guest)
        repos.projects.save(p1Sub)
        val found2 = repos.projects.findById(p1.id)
        val byG2   = repos.projects.findByOwner(guest)
        val byC    = repos.projects.findByOwner(customer)
        repos.projects.delete(p1.id)
        val gone   = repos.projects.findById(p1.id)
        assert(found1.contains(p1))
        assert(byG == List(p1))
        assert(found2.contains(p1Sub))
        assert(byG2.isEmpty)
        assert(byC == List(p1Sub))
        assert(gone.isEmpty)
      }

      "assets enforce per-owner visibility and transfer cleanly from guest to customer" in supervised {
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
        val repos   = fresh
        repos.assets.save(rec, guest)
        val gFound  = repos.assets.findOwnedById(guest, rec.id)
        val cHidden = repos.assets.findOwnedById(customer, rec.id)
        val byShaG  = repos.assets.findOwnedBySha256s(guest, List(sha))
        val moved   = repos.assets.transferOwner(guest, customer)
        val gAfter  = repos.assets.findOwnedById(guest, rec.id)
        val cAfter  = repos.assets.findOwnedById(customer, rec.id)
        val byIds   = repos.assets.findByIds(Set(rec.id))
        assert(gFound.contains(rec))
        assert(cHidden.isEmpty)
        assert(byShaG == List(rec))
        assert(moved == 1)
        assert(gAfter.isEmpty)
        assert(cAfter.contains(rec))
        assert(byIds == Map(rec.id -> rec))
      }

      "snapshots and production outputs with multiple files round-trip by id and order" in supervised {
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
        val repos    = fresh
        repos.snapshots.insert(snap)
        val gotSnap  = repos.snapshots.findById(snap.id)
        val byOrdS   = repos.snapshots.findByOrder(orderId)
        repos.outputs.save(out)
        val gotOut   = repos.outputs.findById(out.id)
        val byOrdO   = repos.outputs.findByOrder(orderId)
        repos.outputs.save(queuedOut)
        val claim1   = repos.outputs.claimQueued(10)
        val claim2   = repos.outputs.claimQueued(10)
        val requeued = repos.outputs.requeueStaleGenerating(Instant.now().plusSeconds(60))
        val claim3   = repos.outputs.claimQueued(10)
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

  contract("In-memory design repositories", inMemory)
  contract("PostgreSQL design repositories", postgres)
