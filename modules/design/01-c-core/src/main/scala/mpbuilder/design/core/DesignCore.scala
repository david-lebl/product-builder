package mpbuilder.design
package core

import mpbuilder.shared.*
import kyo.*

// ── Outbound Persistence Ports ──────────────────────────────────────────────

/** Outbound persistence port for editable design projects (in-memory in `sample`, PostgreSQL in `design/02-o-db`). */
private[design] trait DesignRepository:
  def findById(id: DesignId): AppIO[Option[DesignProject]]
  def findByOwner(owner: Shopper): AppIO[List[DesignProject]]

  /** Inserts or replaces the project (revision checks happen in the service; adapters may add a guard). */
  def save(project: DesignProject): AppIO[Unit]
  def delete(id: DesignId): AppIO[Unit]

/** Outbound persistence port for content-addressed Design Studio photo originals and per-shopper access grants. */
private[design] trait DesignAssetRepository:
  def save(asset: DesignAssetRecord, owner: Shopper): AppIO[Unit]
  def findOwnedById(owner: Shopper, id: AssetId): AppIO[Option[DesignAssetRecord]]
  def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): AppIO[List[DesignAssetRecord]]
  def findByIds(ids: Set[AssetId]): AppIO[Map[AssetId, DesignAssetRecord]]
  def transferOwner(from: Shopper, to: Shopper): AppIO[Int]

/** Outbound persistence port for immutable checkout snapshots. */
private[design] trait DesignSnapshotRepository:
  def insert(snapshot: DesignSnapshot): AppIO[Unit]
  def findById(id: DesignSnapshotId): AppIO[Option[DesignSnapshot]]
  def findByOrder(orderId: OrderId): AppIO[List[DesignSnapshot]]

/** Outbound persistence port for backoffice-only manufacturing PDF outputs. */
private[design] trait ProductionOutputRepository:
  def save(output: ProductionOutput): AppIO[Unit]
  def findById(id: ProductionOutputId): AppIO[Option[ProductionOutput]]
  def findByOrder(orderId: OrderId): AppIO[List[ProductionOutput]]

  /** Atomically claims up to `limit` oldest `Queued` jobs, transitioning them to `Generating`. */
  def claimQueued(limit: Int): AppIO[List[ProductionOutput]]

  /** Resets `Generating` jobs started before `olderThan` back to `Queued` (crash recovery). */
  def requeueStaleGenerating(olderThan: java.time.Instant): AppIO[Int]

// ── Service Implementations ─────────────────────────────────────────────────

final class DesignServiceLive private[design] (
    repo: DesignRepository,
    assets: DesignAssetRepository,
    snapshots: DesignSnapshotRepository,
    blobs: BlobStorage,
    events: Option[EventBus] = None
) extends DesignService:

  private def validName(name: String): String < Abort[DesignError] =
    val t = name.trim
    if t.isEmpty || t.length > 120 then Abort.fail(DesignError.InvalidName(name)) else (t: String < Abort[DesignError])

  private def validDocument(doc: DesignDocument): DesignDocument < Abort[DesignError] =
    DesignValidation
      .validate(DesignOps.pruneAssets(doc))
      .fold(
        errs => Abort.fail(DesignError.InvalidDocument(errs.toList)),
        d => (d: DesignDocument < Abort[DesignError])
      )

  private def load(id: DesignId): DesignProject < (App & Abort[DesignError]) =
    repo.findById(id).map {
      case Some(p) => (p: DesignProject < Abort[DesignError])
      case None    => Abort.fail(DesignError.NotFound(id))
    }

  private def owned(id: DesignId, requester: Shopper): DesignProject < (App & Abort[DesignError]) =
    load(id).map(p =>
      if p.owner == requester then (p: DesignProject < Abort[DesignError]) else Abort.fail(DesignError.AccessDenied(id))
    )

  override def create(cmd: CreateDesignCmd): DesignProject < (App & Abort[DesignError]) =
    for
      existing <- repo.findById(cmd.id)
      _        <- if existing.isDefined then Abort.fail(DesignError.AlreadyExists(cmd.id)) else Kyo.unit
      name     <- validName(cmd.name)
      doc      <- validDocument(cmd.document)
      now      <- Effects.now
      project = DesignProject(cmd.id, name, cmd.owner, doc, 1L, DesignStatus.Draft, now, now)
      _ <- repo.save(project)
    yield project

  override def save(cmd: SaveDesignCmd): DesignProject < (App & Abort[DesignError]) =
    for
      current <- owned(cmd.id, cmd.requester)
      _       <- if !current.isEditable then Abort.fail(DesignError.NotEditable(cmd.id)) else Kyo.unit
      _       <-
        if current.revision != cmd.expectedRevision then
          Abort.fail(DesignError.RevisionConflict(cmd.id, cmd.expectedRevision, current.revision))
        else Kyo.unit
      name <- validName(cmd.name)
      doc  <- validDocument(cmd.document)
      now  <- Effects.now
      next = current.copy(name = name, document = doc, revision = current.revision + 1, updatedAt = now)
      _ <- repo.save(next)
    yield next

  override def get(id: DesignId, requester: Shopper): DesignProject < (App & Abort[DesignError]) =
    owned(id, requester)

  override def listByOwner(owner: Shopper): AppIO[List[DesignSummary]] =
    repo
      .findByOwner(owner)
      .map(_.filterNot(_.status == DesignStatus.Archived).sortBy(_.updatedAt).reverse.map(_.summary))

  override def rename(
      id: DesignId,
      requester: Shopper,
      name: String
  ): DesignProject < (App & Abort[DesignError]) =
    for
      current <- owned(id, requester)
      n       <- validName(name)
      now     <- Effects.now
      next = current.copy(name = n, revision = current.revision + 1, updatedAt = now)
      _ <- repo.save(next)
    yield next

  override def duplicate(
      id: DesignId,
      newId: DesignId,
      requester: Shopper,
      name: String
  ): DesignProject < (App & Abort[DesignError]) =
    for
      source <- owned(id, requester)
      copy   <- create(CreateDesignCmd(newId, requester, name, source.document))
    yield copy

  override def delete(id: DesignId, requester: Shopper): Unit < (App & Abort[DesignError]) =
    for
      current <- owned(id, requester)
      _       <- (current.status match
        case _: DesignStatus.Submitted =>
          // Keep submitted designs for production; hide them from the owner instead.
          Effects.now.map(now => repo.save(current.copy(status = DesignStatus.Archived, updatedAt = now)))
        case _ => repo.delete(id)
      ): AppIO[Unit]
    yield ()

  override def markSubmitted(
      id: DesignId,
      requester: Shopper,
      artworkId: ArtworkId
  ): DesignProject < (App & Abort[DesignError]) =
    for
      current <- owned(id, requester)
      now     <- Effects.now
      next = current.copy(status = DesignStatus.Submitted(artworkId, now), updatedAt = now)
      _ <- repo.save(next)
      _ <- events match
        case Some(bus) => bus.publish(DesignSubmitted(id, artworkId, next.revision, now))
        case None      => (Kyo.unit: Unit < Sync)
    yield next

  override def transferDesigns(from: Shopper, to: Shopper): AppIO[Int] =
    for
      designs <- repo.findByOwner(from)
      now     <- Effects.now
      _ <- Kyo.foreachDiscard(designs)(p => repo.save(p.copy(owner = to, revision = p.revision + 1, updatedAt = now)))
      _ <- assets.transferOwner(from, to)
    yield designs.size

  override def getForProduction(id: DesignId): DesignProject < (App & Abort[DesignError.NotFound]) =
    repo.findById(id).map {
      case Some(p) => (p: DesignProject < Abort[DesignError.NotFound])
      case None    => Abort.fail(DesignError.NotFound(id))
    }

  override def checkAssets(owner: Shopper, sha256s: List[Sha256Digest]): AppIO[Map[Sha256Digest, DesignAssetRecord]] =
    if sha256s.isEmpty then Map.empty
    else assets.findOwnedBySha256s(owner, sha256s.distinct).map(_.map(a => a.sha256 -> a).toMap)

  override def registerAsset(cmd: RegisterDesignAssetCmd): DesignAssetRecord < (App & Abort[DesignError]) =
    for
      now <- Effects.now
      record = DesignAssetRecord(
        id = DesignAssetRecord.idForSha256(cmd.sha256),
        sha256 = cmd.sha256,
        storageKey = cmd.storageKey,
        fileName = cmd.fileName,
        format = cmd.format,
        pixelWidth = math.max(1, cmd.pixelWidth),
        pixelHeight = math.max(1, cmd.pixelHeight),
        size = cmd.size,
        createdAt = now
      )
      _ <- assets.save(record, cmd.owner)
    yield record

  override def getAsset(assetId: AssetId, requester: Shopper): DesignAssetRecord < (App & Abort[DesignError]) =
    assets.findOwnedById(requester, assetId).someOrFail(DesignError.AssetNotFound(assetId))

  override def openAsset(
      assetId: AssetId,
      requester: Shopper
  ): (DesignAssetRecord, BlobContent) < (App & Abort[DesignError]) =
    for
      record  <- getAsset(assetId, requester)
      content <- blobs
        .open(record.storageKey)
        .mapAbort((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .someOrFail[DesignError](DesignError.AssetNotFound(assetId))
    yield (record, content)

  override def createSnapshot(cmd: CreateSnapshotCmd): DesignSnapshot < (App & Abort[DesignError]) =
    for
      project <- owned(cmd.designId, cmd.requester)
      pruned  = DesignOps.pruneAssets(project.document)
      pending = pruned.pendingUploads
      _   <- Effects.failWhen(pending.nonEmpty)(DesignError.PendingAssetUploads(cmd.designId, pending.map(_.id).toList))
      now <- Effects.now
      snapshot = DesignSnapshot(
        id = cmd.snapshotId,
        designId = project.id,
        sourceRevision = project.revision,
        name = project.name,
        document = pruned,
        orderId = cmd.orderId,
        lineIndex = cmd.lineIndex,
        componentKey = cmd.componentKey,
        artworkId = cmd.artworkId,
        createdAt = now
      )
      _ <- snapshots.insert(snapshot)
      _ <- events match
        case Some(bus) =>
          bus.publish(
            DesignSnapshotCreated(
              snapshot.id,
              snapshot.designId,
              snapshot.orderId,
              snapshot.lineIndex,
              snapshot.componentKey,
              snapshot.artworkId,
              now
            )
          )
        case None => (Kyo.unit: Unit < Sync)
    yield snapshot

  override def getSnapshot(snapshotId: DesignSnapshotId): DesignSnapshot < (App & Abort[DesignError]) =
    snapshots.findById(snapshotId).someOrFail(DesignError.SnapshotNotFound(snapshotId))

  override def listSnapshotsByOrder(orderId: OrderId): AppIO[List[DesignSnapshot]] =
    snapshots.findByOrder(orderId)

object DesignServiceLive:
  def make(
      repo: DesignRepository,
      assets: DesignAssetRepository,
      snapshots: DesignSnapshotRepository,
      blobs: BlobStorage,
      events: Option[EventBus] = None
  ): DesignService =
    new DesignServiceLive(repo, assets, snapshots, blobs, events)

final class DesignProductionServiceLive private[design] (
    snapshots: DesignSnapshotRepository,
    assets: DesignAssetRepository,
    outputs: ProductionOutputRepository,
    blobs: BlobStorage,
    renderer: PdfRenderer,
    events: Option[EventBus] = None
) extends DesignProductionService:

  override def listProfiles: List[ProductionProfile] = ProductionProfiles.all

  override def recommendProfile(snapshotId: DesignSnapshotId): ProductionProfile < (App & Abort[DesignError]) =
    snapshots
      .findById(snapshotId)
      .someOrFail[DesignError](DesignError.SnapshotNotFound(snapshotId))
      .map(s => ProductionProfiles.recommendFor(s.document))

  private def buildOutput(
      cmd: GenerateProductionPdfCmd,
      snapshot: DesignSnapshot,
      profile: ProductionProfile,
      status: ProductionOutputStatus,
      now: java.time.Instant
  ): ProductionOutput =
    ProductionOutput(
      id = cmd.outputId,
      snapshotId = snapshot.id,
      orderId = snapshot.orderId,
      lineIndex = snapshot.lineIndex,
      componentKey = snapshot.componentKey,
      artworkId = snapshot.artworkId,
      profileId = profile.id,
      profileName = profile.name,
      ripProvider = profile.ripProvider,
      packaging = profile.packaging,
      status = status,
      files = Nil,
      requestedBy = cmd.requestedBy,
      createdAt = now,
      completedAt = None,
      includeWhiteUnderprint = cmd.includeWhiteUnderprint
    )

  override def enqueue(cmd: GenerateProductionPdfCmd): ProductionOutput < (App & Abort[DesignError]) =
    for
      snapshot <- snapshots
        .findById(cmd.snapshotId)
        .someOrFail[DesignError](DesignError.SnapshotNotFound(cmd.snapshotId))
      profile <- ProductionProfiles.find(cmd.profileId).orFail[DesignError](DesignError.ProfileNotFound(cmd.profileId))
      now     <- Effects.now
      queued = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Queued, now)
      _ <- outputs.save(queued)
    yield queued

  override def generate(cmd: GenerateProductionPdfCmd): ProductionOutput < (App & Abort[DesignError]) =
    for
      snapshot <- snapshots
        .findById(cmd.snapshotId)
        .someOrFail[DesignError](DesignError.SnapshotNotFound(cmd.snapshotId))
      profile <- ProductionProfiles.find(cmd.profileId).orFail[DesignError](DesignError.ProfileNotFound(cmd.profileId))
      now     <- Effects.now
      initial = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Generating, now)
      _           <- outputs.save(initial)
      finalOutput <- renderClaimed(initial, snapshot, profile)
    yield finalOutput

  override def processQueued(limit: Int = 8): AppIO[ProductionDispatchReport] =
    val bounded = math.max(1, limit)
    for
      claimed <- outputs.claimQueued(bounded)
      results <- Kyo.foreach(claimed) { job =>
        for
          snapOpt <- snapshots.findById(job.snapshotId)
          profOpt = ProductionProfiles.find(job.profileId)
          done <- (snapOpt, profOpt) match
            case (Some(snap), Some(profile)) =>
              renderClaimed(job, snap, profile)
            case (None, _) =>
              markFailed(job, s"Design snapshot '${job.snapshotId.value}' not found")
            case (_, None) =>
              markFailed(job, s"Production profile '${job.profileId.value}' not found")
        yield done.status
      }
    yield
      val ready  = results.count(_ == ProductionOutputStatus.Ready)
      val failed = results.count(_.isInstanceOf[ProductionOutputStatus.Failed])
      ProductionDispatchReport(processed = results.size, ready = ready, failed = failed)

  override def recoverStaleGenerating(olderThan: java.time.Instant): AppIO[Int] =
    outputs.requeueStaleGenerating(olderThan)

  private def renderClaimed(
      initial: ProductionOutput,
      snapshot: DesignSnapshot,
      profile: ProductionProfile
  ): AppIO[ProductionOutput] =
    for
      assetMap <- assets.findByIds(snapshot.document.usedAssetIds)
      rendered <- Abort.run[String](
        renderer.render(RenderProductionPdfRequest(snapshot, profile, assetMap, initial.includeWhiteUnderprint))
      )
      finalOutput <- rendered match
        case Result.Success(pdfFiles) =>
          storeRenderedFiles(initial, pdfFiles)
        case Result.Failure(err) =>
          markFailed(initial, err)
        case Result.Panic(ex) =>
          markFailed(initial, Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName))
    yield finalOutput

  private def storeRenderedFiles(
      initial: ProductionOutput,
      pdfFiles: List[RenderedPdfFile]
  ): AppIO[ProductionOutput] =
    val storeAll: List[ProductionFile] < (Async & Abort[BlobError]) =
      Effects.traverse(pdfFiles) { rf =>
        for
          key <- ProductionArea.fileKey(initial.orderId, initial.id, rf.role).orAbort
          arr = rf.bytes.toArray
          sha = Sha256.digest(arr)
          info <- blobs.put(key, MediaType.Pdf, Stream.init(Seq(Span.from(arr))))
        yield ProductionFile(rf.role, rf.fileName, info.key, FileFormat.Pdf, info.size, sha)
      }
    Abort.run[BlobError](storeAll).map {
      case Result.Success(stored) =>
        for
          doneAt <- Effects.now
          ready = initial.copy(
            status = ProductionOutputStatus.Ready,
            files = stored,
            completedAt = Some(doneAt)
          )
          _ <- outputs.save(ready)
          _ <- events match
            case Some(bus) =>
              bus.publish(
                ProductionPdfGenerated(ready.id, ready.orderId, ready.snapshotId, ready.profileId, doneAt)
              )
            case None => (Kyo.unit: Unit < Sync)
        yield ready
      case Result.Failure(err) =>
        markFailed(initial, s"Failed to store generated PDF: ${err.message}")
      case Result.Panic(ex) =>
        markFailed(initial, Option(ex.getMessage).getOrElse(ex.getClass.getSimpleName))
    }

  private def markFailed(initial: ProductionOutput, reason: String): AppIO[ProductionOutput] =
    for
      doneAt <- Effects.now
      failed = initial.copy(
        status = ProductionOutputStatus.Failed(reason),
        completedAt = Some(doneAt)
      )
      _ <- outputs.save(failed)
    yield failed

  override def listByOrder(orderId: OrderId): AppIO[List[ProductionOutput]] =
    outputs.findByOrder(orderId).map(_.sortBy(_.createdAt).reverse)

  override def getOutput(outputId: ProductionOutputId): ProductionOutput < (App & Abort[DesignError]) =
    outputs.findById(outputId).someOrFail(DesignError.OutputNotFound(outputId))

  override def openFile(
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): (ProductionFile, BlobContent) < (App & Abort[DesignError]) =
    for
      out  <- getOutput(outputId)
      file <- out.files.find(_.role == role).orFail[DesignError](DesignError.OutputFileNotFound(outputId, role))
      blob <- blobs
        .open(file.blobKey)
        .mapAbort((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .someOrFail[DesignError](DesignError.OutputFileNotFound(outputId, role))
    yield (file, blob)

object DesignProductionServiceLive:
  def make(
      snapshots: DesignSnapshotRepository,
      assets: DesignAssetRepository,
      outputs: ProductionOutputRepository,
      blobs: BlobStorage,
      renderer: PdfRenderer = StubPdfRenderer,
      events: Option[EventBus] = None
  ): DesignProductionService =
    new DesignProductionServiceLive(snapshots, assets, outputs, blobs, renderer, events)

/** Background worker loop draining queued manufacturing PDF jobs outside the checkout request path.
  *
  * Mirrors `NotificationDispatcher.loop`: recovers stale `Generating` rows left behind by an unclean crash on startup,
  * then polls and renders queued jobs every `interval`. Individual job failures are persisted as `Failed(reason)` and
  * never terminate the background loop.
  */
object ProductionPdfDispatcher:
  def loop(
      service: DesignProductionService,
      interval: Duration = 2.seconds,
      staleAfter: Duration = 10.minutes
  )(using Frame): Nothing < Async =
    val recoverOnce: Unit < Async =
      Abort
        .run[Throwable](
          CallContext.asSystem("production-pdf-dispatcher") {
            Effects.now.flatMap { now =>
              val cutoff = now.minusMillis(staleAfter.toMillis)
              service.recoverStaleGenerating(cutoff)
            }
          }
        )
        .map {
          case Result.Success(n) if n > 0 =>
            Log.warn(s"Production PDF worker: requeued $n stale Generating job(s) after startup")
          case Result.Success(_) => ()
          case other             =>
            Log.error(s"Production PDF worker: stale job recovery failed: $other")
        }

    recoverOnce.andThen {
      Loop.forever {
        Abort
          .run[Throwable](CallContext.asSystem("production-pdf-dispatcher")(service.processQueued()))
          .map {
            case Result.Success(r) if r.failed > 0 =>
              Log.warn(s"Production PDF worker: processed=${r.processed} ready=${r.ready} failed=${r.failed}")
            case Result.Success(r) if r.ready > 0 =>
              Log.info(s"Production PDF worker: generated ${r.ready} manufacturing PDF output(s)")
            case Result.Success(_) => ()
            case other             =>
              Log.error(s"Production PDF worker cycle failed: $other")
          }
          .andThen(Async.sleep(interval))
      }
    }
