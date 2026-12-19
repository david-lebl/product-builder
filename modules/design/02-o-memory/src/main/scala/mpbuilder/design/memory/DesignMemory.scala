package mpbuilder.design.memory

import mpbuilder.design.*
import mpbuilder.design.core.*
import mpbuilder.shared.*
import java.util.concurrent.atomic.AtomicReference

final class InMemoryDesignRepository(ref: AtomicReference[Map[DesignId, DesignProject]]) extends DesignRepository:
  override def findById(id: DesignId): Option[DesignProject] =
    ref.get().get(id)

  override def findByOwner(owner: Shopper): List[DesignProject] =
    ref.get().values.filter(_.owner == owner).toList.sortBy(_.updatedAt).reverse

  override def save(project: DesignProject): Unit =
    ref.update(_ + (project.id -> project))

  override def delete(id: DesignId): Unit =
    ref.update(_ - id)

final class InMemoryDesignAssetRepository(
    assetsRef: AtomicReference[Map[AssetId, DesignAssetRecord]],
    ownersRef: AtomicReference[Map[Shopper, Set[AssetId]]]
) extends DesignAssetRepository:
  override def save(asset: DesignAssetRecord, owner: Shopper): Unit =
    assetsRef.update(m => if m.contains(asset.id) then m else m + (asset.id -> asset))
    ownersRef.update(m => m.updated(owner, m.getOrElse(owner, Set.empty) + asset.id))

  override def findOwnedById(owner: Shopper, id: AssetId): Option[DesignAssetRecord] =
    val owned = ownersRef.get().getOrElse(owner, Set.empty)
    if owned.contains(id) then assetsRef.get().get(id) else None

  override def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): List[DesignAssetRecord] =
    val wanted = sha256s.toSet
    val owned  = ownersRef.get().getOrElse(owner, Set.empty)
    val all    = assetsRef.get()
    owned.toList.flatMap(all.get).filter(a => wanted.contains(a.sha256))

  override def findByIds(ids: Set[AssetId]): Map[AssetId, DesignAssetRecord] =
    assetsRef.get().view.filterKeys(ids.contains).toMap

  override def transferOwner(from: Shopper, to: Shopper): Int =
    ownersRef.modify { m =>
      val moving = m.getOrElse(from, Set.empty)
      if moving.isEmpty then (0, m)
      else (moving.size, (m - from).updated(to, m.getOrElse(to, Set.empty) ++ moving))
    }

final class InMemoryDesignSnapshotRepository(ref: AtomicReference[Map[DesignSnapshotId, DesignSnapshot]])
    extends DesignSnapshotRepository:
  override def insert(snapshot: DesignSnapshot): Unit =
    ref.update(_ + (snapshot.id -> snapshot))

  override def findById(id: DesignSnapshotId): Option[DesignSnapshot] =
    ref.get().get(id)

  override def findByOrder(orderId: OrderId): List[DesignSnapshot] =
    ref.get().values.filter(_.orderId == orderId).toList.sortBy(s => (s.lineIndex, s.createdAt))

final class InMemoryProductionOutputRepository(
    ref: AtomicReference[Map[ProductionOutputId, (ProductionOutput, Option[java.time.Instant])]]
) extends ProductionOutputRepository:
  override def save(output: ProductionOutput): Unit =
    val now = Effects.now
    ref.update { m =>
      val prevStarted = m.get(output.id).flatMap(_._2)
      val started     = output.status match
        case ProductionOutputStatus.Generating => prevStarted.orElse(Some(now))
        case ProductionOutputStatus.Queued     => None
        case _                                 => prevStarted
      m + (output.id -> (output, started))
    }

  override def findById(id: ProductionOutputId): Option[ProductionOutput] =
    ref.get().get(id).map(_._1)

  override def findByOrder(orderId: OrderId): List[ProductionOutput] =
    ref.get().values.map(_._1).filter(_.orderId == orderId).toList.sortBy(_.createdAt).reverse

  override def claimQueued(limit: Int): List[ProductionOutput] =
    val bounded = math.max(1, limit)
    val now     = Effects.now
    ref.modify { m =>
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

  override def requeueStaleGenerating(olderThan: java.time.Instant): Int =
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

/** In-memory design adapter: repositories and the design services over them. */
object DesignMemory:

  final case class Repositories(
      projects: DesignRepository,
      assets: DesignAssetRepository,
      snapshots: DesignSnapshotRepository,
      outputs: ProductionOutputRepository
  )

  def repositories: Repositories =
    val projects  = InMemoryDesignRepository(new AtomicReference(Map.empty))
    val assets    = new AtomicReference(Map.empty[AssetId, DesignAssetRecord])
    val owners    = new AtomicReference(Map.empty[Shopper, Set[AssetId]])
    val snapshots = InMemoryDesignSnapshotRepository(new AtomicReference(Map.empty))
    val outputs   = InMemoryProductionOutputRepository(new AtomicReference(Map.empty))
    Repositories(projects, InMemoryDesignAssetRepository(assets, owners), snapshots, outputs)

  def services(
      blobs: BlobStorage,
      events: Option[EventBus] = None,
      renderer: PdfRenderer = StubPdfRenderer
  ): DesignServices =
    val repos = repositories
    DesignServices(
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
