package mpbuilder.design
package core

import mpbuilder.shared.*
import zio.*

// ── Outbound Persistence Ports ──────────────────────────────────────────────

/** Outbound persistence port for editable design projects (in-memory in `sample`, PostgreSQL in `design/02-o-db`). */
private[design] trait DesignRepository:
  def findById(id: DesignId): UIO[Option[DesignProject]]
  def findByOwner(owner: Shopper): UIO[List[DesignProject]]

  /** Inserts or replaces the project (revision checks happen in the service; adapters may add a guard). */
  def save(project: DesignProject): UIO[Unit]
  def delete(id: DesignId): UIO[Unit]

/** Outbound persistence port for content-addressed Design Studio photo originals and per-shopper access grants. */
private[design] trait DesignAssetRepository:
  def save(asset: DesignAssetRecord, owner: Shopper): UIO[Unit]
  def findOwnedById(owner: Shopper, id: AssetId): UIO[Option[DesignAssetRecord]]
  def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): UIO[List[DesignAssetRecord]]
  def findByIds(ids: Set[AssetId]): UIO[Map[AssetId, DesignAssetRecord]]
  def transferOwner(from: Shopper, to: Shopper): UIO[Int]

/** Outbound persistence port for immutable checkout snapshots. */
private[design] trait DesignSnapshotRepository:
  def insert(snapshot: DesignSnapshot): UIO[Unit]
  def findById(id: DesignSnapshotId): UIO[Option[DesignSnapshot]]
  def findByOrder(orderId: OrderId): UIO[List[DesignSnapshot]]

/** Outbound persistence port for backoffice-only manufacturing PDF outputs. */
private[design] trait ProductionOutputRepository:
  def save(output: ProductionOutput): UIO[Unit]
  def findById(id: ProductionOutputId): UIO[Option[ProductionOutput]]
  def findByOrder(orderId: OrderId): UIO[List[ProductionOutput]]

  /** Atomically claims up to `limit` oldest `Queued` jobs, transitioning them to `Generating`. */
  def claimQueued(limit: Int): UIO[List[ProductionOutput]]

  /** Resets `Generating` jobs started before `olderThan` back to `Queued` (crash recovery). */
  def requeueStaleGenerating(olderThan: java.time.Instant): UIO[Int]

// ── Service Implementations ─────────────────────────────────────────────────

final class DesignServiceLive private[design] (
    repo: DesignRepository,
    assets: DesignAssetRepository,
    snapshots: DesignSnapshotRepository,
    blobs: BlobStorage,
    events: Option[EventBus] = None
) extends DesignService:

  private def validName(name: String): IO[DesignError, String] =
    val t = name.trim
    if t.isEmpty || t.length > 120 then ZIO.fail(DesignError.InvalidName(name))
    else (ZIO.succeed(t): IO[DesignError, String])

  private def validDocument(doc: DesignDocument): IO[DesignError, DesignDocument] =
    DesignValidation
      .validate(DesignOps.pruneAssets(doc))
      .fold(
        errs => ZIO.fail(DesignError.InvalidDocument(errs.toList)),
        d => (ZIO.succeed(d): IO[DesignError, DesignDocument])
      )

  private def load(id: DesignId): IO[DesignError, DesignProject] =
    repo.findById(id).flatMap {
      case Some(p) => (ZIO.succeed(p): IO[DesignError, DesignProject])
      case None    => ZIO.fail(DesignError.NotFound(id))
    }

  private def owned(id: DesignId, requester: Shopper): IO[DesignError, DesignProject] =
    load(id).flatMap(p =>
      if p.owner == requester then (ZIO.succeed(p): IO[DesignError, DesignProject])
      else ZIO.fail(DesignError.AccessDenied(id))
    )

  override def create(cmd: CreateDesignCmd): IO[DesignError, DesignProject] =
    for
      existing <- repo.findById(cmd.id)
      _        <- if existing.isDefined then ZIO.fail(DesignError.AlreadyExists(cmd.id)) else ZIO.unit
      name     <- validName(cmd.name)
      doc      <- validDocument(cmd.document)
      now      <- Effects.now
      project = DesignProject(cmd.id, name, cmd.owner, doc, 1L, DesignStatus.Draft, now, now)
      _ <- repo.save(project)
    yield project

  override def save(cmd: SaveDesignCmd): IO[DesignError, DesignProject] =
    for
      current <- owned(cmd.id, cmd.requester)
      _       <- if !current.isEditable then ZIO.fail(DesignError.NotEditable(cmd.id)) else ZIO.unit
      _       <-
        if current.revision != cmd.expectedRevision then
          ZIO.fail(DesignError.RevisionConflict(cmd.id, cmd.expectedRevision, current.revision))
        else ZIO.unit
      name <- validName(cmd.name)
      doc  <- validDocument(cmd.document)
      now  <- Effects.now
      next = current.copy(name = name, document = doc, revision = current.revision + 1, updatedAt = now)
      _ <- repo.save(next)
    yield next

  override def get(id: DesignId, requester: Shopper): IO[DesignError, DesignProject] =
    owned(id, requester)

  override def listByOwner(owner: Shopper): UIO[List[DesignSummary]] =
    repo
      .findByOwner(owner)
      .map(_.filterNot(_.status == DesignStatus.Archived).sortBy(_.updatedAt).reverse.map(_.summary))

  override def rename(
      id: DesignId,
      requester: Shopper,
      name: String
  ): IO[DesignError, DesignProject] =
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
  ): IO[DesignError, DesignProject] =
    for
      source <- owned(id, requester)
      copy   <- create(CreateDesignCmd(newId, requester, name, source.document))
    yield copy

  override def delete(id: DesignId, requester: Shopper): IO[DesignError, Unit] =
    for
      current <- owned(id, requester)
      _       <- (current.status match
        case _: DesignStatus.Submitted =>
          // Keep submitted designs for production; hide them from the owner instead.
          Effects.now.flatMap(now => repo.save(current.copy(status = DesignStatus.Archived, updatedAt = now)))
        case _ => repo.delete(id)
      ): UIO[Unit]
    yield ()

  override def markSubmitted(
      id: DesignId,
      requester: Shopper,
      artworkId: ArtworkId
  ): IO[DesignError, DesignProject] =
    for
      current <- owned(id, requester)
      now     <- Effects.now
      next = current.copy(status = DesignStatus.Submitted(artworkId, now), updatedAt = now)
      _ <- repo.save(next)
      _ <- events match
        case Some(bus) => bus.publish(DesignSubmitted(id, artworkId, next.revision, now))
        case None      => (ZIO.unit: UIO[Unit])
    yield next

  override def transferDesigns(from: Shopper, to: Shopper): UIO[Int] =
    for
      designs <- repo.findByOwner(from)
      now     <- Effects.now
      _ <- ZIO.foreachDiscard(designs)(p => repo.save(p.copy(owner = to, revision = p.revision + 1, updatedAt = now)))
      _ <- assets.transferOwner(from, to)
    yield designs.size

  override def getForProduction(id: DesignId): IO[DesignError.NotFound, DesignProject] =
    repo.findById(id).flatMap {
      case Some(p) => (ZIO.succeed(p): IO[DesignError.NotFound, DesignProject])
      case None    => ZIO.fail(DesignError.NotFound(id))
    }

  override def checkAssets(owner: Shopper, sha256s: List[Sha256Digest]): UIO[Map[Sha256Digest, DesignAssetRecord]] =
    if sha256s.isEmpty then ZIO.succeed(Map.empty)
    else assets.findOwnedBySha256s(owner, sha256s.distinct).map(_.map(a => a.sha256 -> a).toMap)

  override def registerAsset(cmd: RegisterDesignAssetCmd): IO[DesignError, DesignAssetRecord] =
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

  override def getAsset(assetId: AssetId, requester: Shopper): IO[DesignError, DesignAssetRecord] =
    assets.findOwnedById(requester, assetId).someOrFail(DesignError.AssetNotFound(assetId))

  override def openAsset(
      assetId: AssetId,
      requester: Shopper
  ): IO[DesignError, (DesignAssetRecord, BlobContent)] =
    for
      record  <- getAsset(assetId, requester)
      content <- blobs
        .open(record.storageKey)
        .mapError((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .someOrFail(DesignError.AssetNotFound(assetId): DesignError)
    yield (record, content)

  override def createSnapshot(cmd: CreateSnapshotCmd): IO[DesignError, DesignSnapshot] =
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
        case None => (ZIO.unit: UIO[Unit])
    yield snapshot

  override def getSnapshot(snapshotId: DesignSnapshotId): IO[DesignError, DesignSnapshot] =
    snapshots.findById(snapshotId).someOrFail(DesignError.SnapshotNotFound(snapshotId))

  override def listSnapshotsByOrder(orderId: OrderId): UIO[List[DesignSnapshot]] =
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

  override def recommendProfile(snapshotId: DesignSnapshotId): IO[DesignError, ProductionProfile] =
    snapshots
      .findById(snapshotId)
      .someOrFail(DesignError.SnapshotNotFound(snapshotId): DesignError)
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

  override def enqueue(cmd: GenerateProductionPdfCmd): IO[DesignError, ProductionOutput] =
    for
      snapshot <- snapshots
        .findById(cmd.snapshotId)
        .someOrFail(DesignError.SnapshotNotFound(cmd.snapshotId): DesignError)
      profile <- ProductionProfiles.find(cmd.profileId).orFail[DesignError](DesignError.ProfileNotFound(cmd.profileId))
      now     <- Effects.now
      queued = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Queued, now)
      _ <- outputs.save(queued)
    yield queued

  override def generate(cmd: GenerateProductionPdfCmd): IO[DesignError, ProductionOutput] =
    for
      snapshot <- snapshots
        .findById(cmd.snapshotId)
        .someOrFail(DesignError.SnapshotNotFound(cmd.snapshotId): DesignError)
      profile <- ProductionProfiles.find(cmd.profileId).orFail[DesignError](DesignError.ProfileNotFound(cmd.profileId))
      now     <- Effects.now
      initial = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Generating, now)
      _           <- outputs.save(initial)
      finalOutput <- renderClaimed(initial, snapshot, profile)
    yield finalOutput

  override def processQueued(limit: Int = 8): UIO[ProductionDispatchReport] =
    val bounded = math.max(1, limit)
    for
      claimed <- outputs.claimQueued(bounded)
      results <- ZIO.foreach(claimed) { job =>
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

  override def recoverStaleGenerating(olderThan: java.time.Instant): UIO[Int] =
    outputs.requeueStaleGenerating(olderThan)

  private def renderClaimed(
      initial: ProductionOutput,
      snapshot: DesignSnapshot,
      profile: ProductionProfile
  ): UIO[ProductionOutput] =
    for
      assetMap <- assets.findByIds(snapshot.document.usedAssetIds)
      rendered <- renderer
        .render(RenderProductionPdfRequest(snapshot, profile, assetMap, initial.includeWhiteUnderprint))
        .exit
      finalOutput <- rendered match
        case Exit.Success(pdfFiles) => storeRenderedFiles(initial, pdfFiles)
        case Exit.Failure(cause)    => markFailed(initial, Effects.describe(cause)(identity))
    yield finalOutput

  private def storeRenderedFiles(
      initial: ProductionOutput,
      pdfFiles: List[RenderedPdfFile]
  ): UIO[ProductionOutput] =
    val storeAll: IO[BlobError, List[ProductionFile]] =
      Effects.traverse(pdfFiles) { rf =>
        for
          key <- ProductionArea.fileKey(initial.orderId, initial.id, rf.role).orAbort
          arr = rf.bytes.toArray
          sha = Sha256.digest(arr)
          info <- blobs.put(key, MediaType.Pdf, BlobStorage.streamOf(arr))
        yield ProductionFile(rf.role, rf.fileName, info.key, FileFormat.Pdf, info.size, sha)
      }
    storeAll.foldCauseZIO(
      cause => markFailed(initial, s"Failed to store generated PDF: ${Effects.describe(cause)(_.message)}"),
      stored =>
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
            case None => (ZIO.unit: UIO[Unit])
        yield ready
    )

  private def markFailed(initial: ProductionOutput, reason: String): UIO[ProductionOutput] =
    for
      doneAt <- Effects.now
      failed = initial.copy(
        status = ProductionOutputStatus.Failed(reason),
        completedAt = Some(doneAt)
      )
      _ <- outputs.save(failed)
    yield failed

  override def listByOrder(orderId: OrderId): UIO[List[ProductionOutput]] =
    outputs.findByOrder(orderId).map(_.sortBy(_.createdAt).reverse)

  override def getOutput(outputId: ProductionOutputId): IO[DesignError, ProductionOutput] =
    outputs.findById(outputId).someOrFail(DesignError.OutputNotFound(outputId))

  override def openFile(
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): IO[DesignError, (ProductionFile, BlobContent)] =
    for
      out  <- getOutput(outputId)
      file <- out.files.find(_.role == role).orFail[DesignError](DesignError.OutputFileNotFound(outputId, role))
      blob <- blobs
        .open(file.blobKey)
        .mapError((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .someOrFail(DesignError.OutputFileNotFound(outputId, role): DesignError)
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
  ): UIO[Nothing] =
    val recoverOnce: UIO[Unit] =
      Effects.now
        .flatMap(now => service.recoverStaleGenerating(now.minusMillis(staleAfter.toMillis)))
        .foldCauseZIO(
          cause => ZIO.logErrorCause("Production PDF worker: stale job recovery failed", cause),
          n =>
            ZIO.logWarning(s"Production PDF worker: requeued $n stale Generating job(s) after startup").when(n > 0).unit
        )

    val cycle: UIO[Unit] =
      service
        .processQueued()
        .foldCauseZIO(
          cause => ZIO.logErrorCause("Production PDF worker cycle failed", cause),
          r =>
            if r.failed > 0 then
              ZIO.logWarning(s"Production PDF worker: processed=${r.processed} ready=${r.ready} failed=${r.failed}")
            else if r.ready > 0 then
              ZIO.logInfo(s"Production PDF worker: generated ${r.ready} manufacturing PDF output(s)")
            else ZIO.unit
        )

    recoverOnce *> (cycle *> ZIO.sleep(interval)).forever
