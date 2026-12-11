package mpbuilder.design.memory

import mpbuilder.design.*
import mpbuilder.design.core.*
import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*

final class InMemoryDesignRepository(ref: Ref[IO, Map[DesignId, DesignProject]]) extends DesignRepository:
  override def findById(id: DesignId): IO[Option[DesignProject]] =
    ref.get.map(_.get(id))

  override def findByOwner(owner: Shopper): IO[List[DesignProject]] =
    ref.get.map(_.values.filter(_.owner == owner).toList.sortBy(_.updatedAt).reverse)

  override def save(project: DesignProject): IO[Unit] =
    ref.update(_ + (project.id -> project))

  override def delete(id: DesignId): IO[Unit] =
    ref.update(_ - id)

final class InMemoryDesignAssetRepository(
    assetsRef: Ref[IO, Map[AssetId, DesignAssetRecord]],
    ownersRef: Ref[IO, Map[Shopper, Set[AssetId]]]
) extends DesignAssetRepository:
  override def save(asset: DesignAssetRecord, owner: Shopper): IO[Unit] =
    assetsRef.update(m => if m.contains(asset.id) then m else m + (asset.id -> asset)) *>
      ownersRef.update(m => m.updated(owner, m.getOrElse(owner, Set.empty) + asset.id))

  override def findOwnedById(owner: Shopper, id: AssetId): IO[Option[DesignAssetRecord]] =
    for
      owned <- ownersRef.get.map(_.getOrElse(owner, Set.empty))
      rec   <- if owned.contains(id) then assetsRef.get.map(_.get(id)) else IO.pure(None)
    yield rec

  override def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): IO[List[DesignAssetRecord]] =
    val wanted = sha256s.toSet
    for
      owned <- ownersRef.get.map(_.getOrElse(owner, Set.empty))
      all   <- assetsRef.get
    yield owned.toList.flatMap(all.get).filter(a => wanted.contains(a.sha256))

  override def findByIds(ids: Set[AssetId]): IO[Map[AssetId, DesignAssetRecord]] =
    assetsRef.get.map(_.view.filterKeys(ids.contains).toMap)

  override def transferOwner(from: Shopper, to: Shopper): IO[Int] =
    ownersRef.modify { m =>
      val moving = m.getOrElse(from, Set.empty)
      if moving.isEmpty then (m, 0)
      else ((m - from).updated(to, m.getOrElse(to, Set.empty) ++ moving), moving.size)
    }

final class InMemoryDesignSnapshotRepository(ref: Ref[IO, Map[DesignSnapshotId, DesignSnapshot]])
    extends DesignSnapshotRepository:
  override def insert(snapshot: DesignSnapshot): IO[Unit] =
    ref.update(_ + (snapshot.id -> snapshot))

  override def findById(id: DesignSnapshotId): IO[Option[DesignSnapshot]] =
    ref.get.map(_.get(id))

  override def findByOrder(orderId: OrderId): IO[List[DesignSnapshot]] =
    ref.get.map(_.values.filter(_.orderId == orderId).toList.sortBy(s => (s.lineIndex, s.createdAt)))

final class InMemoryProductionOutputRepository(
    ref: Ref[IO, Map[ProductionOutputId, (ProductionOutput, Option[java.time.Instant])]]
) extends ProductionOutputRepository:
  override def save(output: ProductionOutput): IO[Unit] =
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

  override def findById(id: ProductionOutputId): IO[Option[ProductionOutput]] =
    ref.get.map(_.get(id).map(_._1))

  override def findByOrder(orderId: OrderId): IO[List[ProductionOutput]] =
    ref.get.map(_.values.map(_._1).filter(_.orderId == orderId).toList.sortBy(_.createdAt).reverse)

  override def claimQueued(limit: Int): IO[List[ProductionOutput]] =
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
        (updated, toClaim)
      }
    yield claimed

  override def requeueStaleGenerating(olderThan: java.time.Instant): IO[Int] =
    ref.modify { m =>
      var count   = 0
      val updated = m.map { case (id, (out, started)) =>
        val effectiveStart = started.getOrElse(out.createdAt)
        if out.status == ProductionOutputStatus.Generating && effectiveStart.isBefore(olderThan) then
          count += 1
          id -> (out.copy(status = ProductionOutputStatus.Queued), None)
        else id -> (out, started)
      }
      (updated, count)
    }

/** In-memory design adapter: repositories and the design services over them. */
object DesignMemory:

  final case class Repositories(
      projects: DesignRepository,
      assets: DesignAssetRepository,
      snapshots: DesignSnapshotRepository,
      outputs: ProductionOutputRepository
  )

  def repositories: IO[Repositories] =
    for
      projects  <- IO.ref(Map.empty[DesignId, DesignProject]).map(InMemoryDesignRepository(_))
      assets    <- IO.ref(Map.empty[AssetId, DesignAssetRecord])
      owners    <- IO.ref(Map.empty[Shopper, Set[AssetId]])
      snapshots <- IO.ref(Map.empty[DesignSnapshotId, DesignSnapshot]).map(InMemoryDesignSnapshotRepository(_))
      outputs   <- IO
        .ref(Map.empty[ProductionOutputId, (ProductionOutput, Option[java.time.Instant])])
        .map(InMemoryProductionOutputRepository(_))
    yield Repositories(projects, InMemoryDesignAssetRepository(assets, owners), snapshots, outputs)

  def services(
      blobs: BlobStorage,
      events: Option[EventBus] = None,
      renderer: PdfRenderer = StubPdfRenderer
  ): IO[DesignServices] =
    repositories.map { repos =>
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
    }
