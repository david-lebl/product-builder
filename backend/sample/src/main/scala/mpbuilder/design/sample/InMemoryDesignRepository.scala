package mpbuilder.design.sample

import mpbuilder.design.*
import mpbuilder.design.core.*
import mpbuilder.shared.*
import kyo.*

final class InMemoryDesignRepository(ref: AtomicRef[Map[DesignId, DesignProject]]) extends DesignRepository:
  override def findById(id: DesignId): Option[DesignProject] < Async =
    ref.get.map(_.get(id))

  override def findByOwner(owner: Shopper): List[DesignProject] < Async =
    ref.get.map(_.values.filter(_.owner == owner).toList.sortBy(_.updatedAt).reverse)

  override def save(project: DesignProject): Unit < Async =
    ref.update(_ + (project.id -> project))

  override def delete(id: DesignId): Unit < Async =
    ref.update(_ - id)

final class InMemoryDesignAssetRepository(
    assetsRef: AtomicRef[Map[AssetId, DesignAssetRecord]],
    ownersRef: AtomicRef[Map[Shopper, Set[AssetId]]]
) extends DesignAssetRepository:
  override def save(asset: DesignAssetRecord, owner: Shopper): Unit < Async =
    assetsRef.update(m => if m.contains(asset.id) then m else m + (asset.id -> asset)) *>
      ownersRef.update(m => m.updated(owner, m.getOrElse(owner, Set.empty) + asset.id))

  override def findOwnedById(owner: Shopper, id: AssetId): Option[DesignAssetRecord] < Async =
    for
      owned <- ownersRef.get.map(_.getOrElse(owner, Set.empty))
      rec   <- if owned.contains(id) then assetsRef.get.map(_.get(id)) else Kyo.lift(None)
    yield rec

  override def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): List[DesignAssetRecord] < Async =
    val wanted = sha256s.toSet
    for
      owned <- ownersRef.get.map(_.getOrElse(owner, Set.empty))
      all   <- assetsRef.get
    yield owned.toList.flatMap(all.get).filter(a => wanted.contains(a.sha256))

  override def findByIds(ids: Set[AssetId]): Map[AssetId, DesignAssetRecord] < Async =
    assetsRef.get.map(_.view.filterKeys(ids.contains).toMap)

  override def transferOwner(from: Shopper, to: Shopper): Int < Async =
    ownersRef.modify { m =>
      val moving = m.getOrElse(from, Set.empty)
      if moving.isEmpty then (0, m)
      else (moving.size, (m - from).updated(to, m.getOrElse(to, Set.empty) ++ moving))
    }

final class InMemoryDesignSnapshotRepository(ref: AtomicRef[Map[DesignSnapshotId, DesignSnapshot]])
    extends DesignSnapshotRepository:
  override def insert(snapshot: DesignSnapshot): Unit < Async =
    ref.update(_ + (snapshot.id -> snapshot))

  override def findById(id: DesignSnapshotId): Option[DesignSnapshot] < Async =
    ref.get.map(_.get(id))

  override def findByOrder(orderId: OrderId): List[DesignSnapshot] < Async =
    ref.get.map(_.values.filter(_.orderId == orderId).toList.sortBy(s => (s.lineIndex, s.createdAt)))

final class InMemoryProductionOutputRepository(
    ref: AtomicRef[Map[ProductionOutputId, (ProductionOutput, Option[java.time.Instant])]]
) extends ProductionOutputRepository:
  override def save(output: ProductionOutput): Unit < Async =
    for
      now <- Effects.now
      _   <- ref.update { m =>
        val prevStarted = m.get(output.id).flatMap(_._2)
        val started     = output.status match
          case ProductionOutputStatus.Generating => prevStarted.orElse(Some(now))
          case ProductionOutputStatus.Queued     => None
          case _                                 => prevStarted
        m + (output.id -> (output, started))
      }
    yield ()

  override def findById(id: ProductionOutputId): Option[ProductionOutput] < Async =
    ref.get.map(_.get(id).map(_._1))

  override def findByOrder(orderId: OrderId): List[ProductionOutput] < Async =
    ref.get.map(_.values.map(_._1).filter(_.orderId == orderId).toList.sortBy(_.createdAt).reverse)

  override def claimQueued(limit: Int): List[ProductionOutput] < Async =
    val bounded = math.max(1, limit)
    for
      now     <- Effects.now
      claimed <- ref.modify { m =>
        val toClaim = m.values
          .map(_._1)
          .filter(_.status == ProductionOutputStatus.Queued)
          .toList
          .sortBy(o => (o.createdAt, o.id.value))
          .take(bounded)
          .map(_.copy(status = ProductionOutputStatus.Generating))
        val updated = toClaim.foldLeft(m)((acc, o) => acc + (o.id -> (o, Some(now))))
        (toClaim, updated)
      }
    yield claimed

  override def requeueStaleGenerating(olderThan: java.time.Instant): Int < Async =
    ref.modify { m =>
      var count   = 0
      val updated = m.map { case (id, (out, started)) =>
        val effectiveStart = started.getOrElse(out.createdAt)
        if out.status == ProductionOutputStatus.Generating && effectiveStart.isBefore(olderThan) then
          count += 1
          id -> (out.copy(status = ProductionOutputStatus.Queued), None)
        else id -> (out, started)
      }
      (count, updated)
    }

object DesignSampleWiring:

  final case class Repositories(
      projects: DesignRepository,
      assets: DesignAssetRepository,
      snapshots: DesignSnapshotRepository,
      outputs: ProductionOutputRepository
  )

  final case class Services(
      designs: DesignService,
      production: DesignProductionService
  )

  def makeRepositories: Repositories < Sync =
    for
      projects  <- AtomicRef.init(Map.empty[DesignId, DesignProject]).map(InMemoryDesignRepository(_))
      assets    <- AtomicRef.init(Map.empty[AssetId, DesignAssetRecord])
      owners    <- AtomicRef.init(Map.empty[Shopper, Set[AssetId]])
      snapshots <- AtomicRef.init(Map.empty[DesignSnapshotId, DesignSnapshot]).map(InMemoryDesignSnapshotRepository(_))
      outputs   <- AtomicRef
        .init(Map.empty[ProductionOutputId, (ProductionOutput, Option[java.time.Instant])])
        .map(InMemoryProductionOutputRepository(_))
    yield Repositories(projects, InMemoryDesignAssetRepository(assets, owners), snapshots, outputs)

  def services(
      blobs: BlobStorage,
      events: Option[EventBus] = None,
      renderer: PdfRenderer = StubPdfRenderer
  ): Services < Sync =
    makeRepositories.map { repos =>
      Services(
        designs = DesignServiceLive.make(repos.projects, repos.assets, repos.snapshots, blobs, events),
        production = DesignProductionServiceLive.make(
          repos.snapshots,
          repos.assets,
          repos.outputs,
          blobs,
          renderer,
          events
        )
      )
    }
