package mpbuilder.design
package core

import mpbuilder.shared.*
import scala.concurrent.duration.*
import scala.util.control.NonFatal

// ── Outbound Persistence Ports ──────────────────────────────────────────────

/** Outbound persistence port for editable design projects (in-memory in `sample`, PostgreSQL in `design/02-o-db`). */
private[design] trait DesignRepository:
  def findById(id: DesignId): Option[DesignProject]
  def findByOwner(owner: Shopper): List[DesignProject]

  /** Inserts or replaces the project (revision checks happen in the service; adapters may add a guard). */
  def save(project: DesignProject): Unit
  def delete(id: DesignId): Unit

/** Outbound persistence port for content-addressed Design Studio photo originals and per-shopper access grants. */
private[design] trait DesignAssetRepository:
  def save(asset: DesignAssetRecord, owner: Shopper): Unit
  def findOwnedById(owner: Shopper, id: AssetId): Option[DesignAssetRecord]
  def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): List[DesignAssetRecord]
  def findByIds(ids: Set[AssetId]): Map[AssetId, DesignAssetRecord]
  def transferOwner(from: Shopper, to: Shopper): Int

/** Outbound persistence port for immutable checkout snapshots. */
private[design] trait DesignSnapshotRepository:
  def insert(snapshot: DesignSnapshot): Unit
  def findById(id: DesignSnapshotId): Option[DesignSnapshot]
  def findByOrder(orderId: OrderId): List[DesignSnapshot]

/** Outbound persistence port for backoffice-only manufacturing PDF outputs. */
private[design] trait ProductionOutputRepository:
  def save(output: ProductionOutput): Unit
  def findById(id: ProductionOutputId): Option[ProductionOutput]
  def findByOrder(orderId: OrderId): List[ProductionOutput]

  /** Atomically claims up to `limit` oldest `Queued` jobs, transitioning them to `Generating`. */
  def claimQueued(limit: Int): List[ProductionOutput]

  /** Resets `Generating` jobs started before `olderThan` back to `Queued` (crash recovery). */
  def requeueStaleGenerating(olderThan: java.time.Instant): Int

// ── Service Implementations ─────────────────────────────────────────────────

final class DesignServiceLive private[design] (
    repo: DesignRepository,
    assets: DesignAssetRepository,
    snapshots: DesignSnapshotRepository,
    blobs: BlobStorage,
    events: Option[EventBus] = None
) extends DesignService:

  private def validName(name: String): Either[DesignError, String] =
    val t = name.trim
    if t.isEmpty || t.length > 120 then Left(DesignError.InvalidName(name))
    else Right(t)

  private def validDocument(doc: DesignDocument): Either[DesignError, DesignDocument] =
    DesignValidation
      .validate(DesignOps.pruneAssets(doc))
      .toEither
      .left
      .map(errs => DesignError.InvalidDocument(errs.toList))

  private def load(id: DesignId): Either[DesignError, DesignProject] =
    repo.findById(id).toRight(DesignError.NotFound(id))

  private def owned(id: DesignId, requester: Shopper): Either[DesignError, DesignProject] =
    either {
      val p = load(id).ok
      Effects.failUnless(p.owner == requester)(DesignError.AccessDenied(id))
      p
    }

  override def create(cmd: CreateDesignCmd): Either[DesignError, DesignProject] =
    either {
      Effects.failWhen(repo.findById(cmd.id).isDefined)(DesignError.AlreadyExists(cmd.id))
      val name    = validName(cmd.name).ok
      val doc     = validDocument(cmd.document).ok
      val now     = Effects.now
      val project = DesignProject(cmd.id, name, cmd.owner, doc, 1L, DesignStatus.Draft, now, now)
      repo.save(project)
      project
    }

  override def save(cmd: SaveDesignCmd): Either[DesignError, DesignProject] =
    either {
      val current = owned(cmd.id, cmd.requester).ok
      Effects.failUnless(current.isEditable)(DesignError.NotEditable(cmd.id))
      Effects.failUnless(current.revision == cmd.expectedRevision)(
        DesignError.RevisionConflict(cmd.id, cmd.expectedRevision, current.revision)
      )
      val name = validName(cmd.name).ok
      val doc  = validDocument(cmd.document).ok
      val now  = Effects.now
      val next = current.copy(name = name, document = doc, revision = current.revision + 1, updatedAt = now)
      repo.save(next)
      next
    }

  override def get(id: DesignId, requester: Shopper): Either[DesignError, DesignProject] =
    owned(id, requester)

  override def listByOwner(owner: Shopper): List[DesignSummary] =
    repo.findByOwner(owner).filterNot(_.status == DesignStatus.Archived).sortBy(_.updatedAt).reverse.map(_.summary)

  override def rename(
      id: DesignId,
      requester: Shopper,
      name: String
  ): Either[DesignError, DesignProject] =
    either {
      val current = owned(id, requester).ok
      val n       = validName(name).ok
      val now     = Effects.now
      val next    = current.copy(name = n, revision = current.revision + 1, updatedAt = now)
      repo.save(next)
      next
    }

  override def duplicate(
      id: DesignId,
      newId: DesignId,
      requester: Shopper,
      name: String
  ): Either[DesignError, DesignProject] =
    either {
      val source = owned(id, requester).ok
      create(CreateDesignCmd(newId, requester, name, source.document)).ok
    }

  override def delete(id: DesignId, requester: Shopper): Either[DesignError, Unit] =
    either {
      val current = owned(id, requester).ok
      current.status match
        case _: DesignStatus.Submitted =>
          // Keep submitted designs for production; hide them from the owner instead.
          repo.save(current.copy(status = DesignStatus.Archived, updatedAt = Effects.now))
        case _ =>
          repo.delete(id)
    }

  override def markSubmitted(
      id: DesignId,
      requester: Shopper,
      artworkId: ArtworkId
  ): Either[DesignError, DesignProject] =
    either {
      val current = owned(id, requester).ok
      val now     = Effects.now
      val next    = current.copy(status = DesignStatus.Submitted(artworkId, now), updatedAt = now)
      repo.save(next)
      events.foreach(_.publish(DesignSubmitted(id, artworkId, next.revision, now)))
      next
    }

  override def transferDesigns(from: Shopper, to: Shopper): Int =
    val designs = repo.findByOwner(from)
    val now     = Effects.now
    designs.foreach(p => repo.save(p.copy(owner = to, revision = p.revision + 1, updatedAt = now)))
    val _ = assets.transferOwner(from, to)
    designs.size

  override def getForProduction(id: DesignId): Either[DesignError.NotFound, DesignProject] =
    repo.findById(id).toRight(new DesignError.NotFound(id))

  override def checkAssets(owner: Shopper, sha256s: List[Sha256Digest]): Map[Sha256Digest, DesignAssetRecord] =
    if sha256s.isEmpty then Map.empty
    else assets.findOwnedBySha256s(owner, sha256s.distinct).map(a => a.sha256 -> a).toMap

  override def registerAsset(cmd: RegisterDesignAssetCmd): Either[DesignError, DesignAssetRecord] =
    val now    = Effects.now
    val record = DesignAssetRecord(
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
    assets.save(record, cmd.owner)
    Right(record)

  override def getAsset(assetId: AssetId, requester: Shopper): Either[DesignError, DesignAssetRecord] =
    assets.findOwnedById(requester, assetId).toRight(DesignError.AssetNotFound(assetId))

  override def openAsset(
      assetId: AssetId,
      requester: Shopper
  ): Either[DesignError, (DesignAssetRecord, BlobContent)] =
    either {
      val record  = getAsset(assetId, requester).ok
      val content = blobs
        .open(record.storageKey)
        .mapError((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .ok
        .orFail(DesignError.AssetNotFound(assetId))
      (record, content)
    }

  override def createSnapshot(cmd: CreateSnapshotCmd): Either[DesignError, DesignSnapshot] =
    either {
      val project = owned(cmd.designId, cmd.requester).ok
      val pruned  = DesignOps.pruneAssets(project.document)
      val pending = pruned.pendingUploads
      Effects.failWhen(pending.nonEmpty)(DesignError.PendingAssetUploads(cmd.designId, pending.map(_.id).toList))
      val now      = Effects.now
      val snapshot = DesignSnapshot(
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
      snapshots.insert(snapshot)
      events.foreach(
        _.publish(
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
      )
      snapshot
    }

  override def getSnapshot(snapshotId: DesignSnapshotId): Either[DesignError, DesignSnapshot] =
    snapshots.findById(snapshotId).toRight(DesignError.SnapshotNotFound(snapshotId))

  override def listSnapshotsByOrder(orderId: OrderId): List[DesignSnapshot] =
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

  override def recommendProfile(snapshotId: DesignSnapshotId): Either[DesignError, ProductionProfile] =
    snapshots
      .findById(snapshotId)
      .toRight(DesignError.SnapshotNotFound(snapshotId))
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

  override def enqueue(cmd: GenerateProductionPdfCmd): Either[DesignError, ProductionOutput] =
    either {
      val snapshot = snapshots.findById(cmd.snapshotId).orFail(DesignError.SnapshotNotFound(cmd.snapshotId))
      val profile  = ProductionProfiles.find(cmd.profileId).orFail(DesignError.ProfileNotFound(cmd.profileId))
      val queued   = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Queued, Effects.now)
      outputs.save(queued)
      queued
    }

  override def generate(cmd: GenerateProductionPdfCmd): Either[DesignError, ProductionOutput] =
    either {
      val snapshot = snapshots.findById(cmd.snapshotId).orFail(DesignError.SnapshotNotFound(cmd.snapshotId))
      val profile  = ProductionProfiles.find(cmd.profileId).orFail(DesignError.ProfileNotFound(cmd.profileId))
      val initial  = buildOutput(cmd, snapshot, profile, ProductionOutputStatus.Generating, Effects.now)
      outputs.save(initial)
      renderClaimed(initial, snapshot, profile)
    }

  override def processQueued(limit: Int = 8): ProductionDispatchReport =
    val bounded = math.max(1, limit)
    val claimed = outputs.claimQueued(bounded)
    val results = claimed.map { job =>
      val snapOpt = snapshots.findById(job.snapshotId)
      val profOpt = ProductionProfiles.find(job.profileId)
      val done    = (snapOpt, profOpt) match
        case (Some(snap), Some(profile)) =>
          renderClaimed(job, snap, profile)
        case (None, _) =>
          markFailed(job, s"Design snapshot '${job.snapshotId.value}' not found")
        case (_, None) =>
          markFailed(job, s"Production profile '${job.profileId.value}' not found")
      done.status
    }
    val ready  = results.count(_ == ProductionOutputStatus.Ready)
    val failed = results.count(_.isInstanceOf[ProductionOutputStatus.Failed])
    ProductionDispatchReport(processed = results.size, ready = ready, failed = failed)

  override def recoverStaleGenerating(olderThan: java.time.Instant): Int =
    outputs.requeueStaleGenerating(olderThan)

  private def renderClaimed(
      initial: ProductionOutput,
      snapshot: DesignSnapshot,
      profile: ProductionProfile
  ): ProductionOutput =
    val assetMap = assets.findByIds(snapshot.document.usedAssetIds)
    val rendered =
      try renderer.render(RenderProductionPdfRequest(snapshot, profile, assetMap, initial.includeWhiteUnderprint))
      catch case NonFatal(ex) => Left(describeThrowable(ex))
    rendered match
      case Right(pdfFiles) => storeRenderedFiles(initial, pdfFiles)
      case Left(reason)    => markFailed(initial, reason)

  private def storeRenderedFiles(
      initial: ProductionOutput,
      pdfFiles: List[RenderedPdfFile]
  ): ProductionOutput =
    val storeAll: Either[String, List[ProductionFile]] =
      try
        Effects
          .traverse(pdfFiles) { rf =>
            either[BlobError, ProductionFile] {
              val key  = ProductionArea.fileKey(initial.orderId, initial.id, rf.role).ok
              val arr  = rf.bytes.toArray
              val sha  = Sha256.digest(arr)
              val info = blobs.put(key, MediaType.Pdf, BlobStorage.streamOf(arr)).ok
              ProductionFile(rf.role, rf.fileName, info.key, FileFormat.Pdf, info.size, sha)
            }
          }
          .left
          .map(_.message)
      catch case NonFatal(ex) => Left(describeThrowable(ex))
    storeAll match
      case Left(reason) =>
        markFailed(initial, s"Failed to store generated PDF: $reason")
      case Right(stored) =>
        val doneAt = Effects.now
        val ready  = initial.copy(
          status = ProductionOutputStatus.Ready,
          files = stored,
          completedAt = Some(doneAt)
        )
        outputs.save(ready)
        events.foreach(
          _.publish(ProductionPdfGenerated(ready.id, ready.orderId, ready.snapshotId, ready.profileId, doneAt))
        )
        ready

  private def markFailed(initial: ProductionOutput, reason: String): ProductionOutput =
    val doneAt = Effects.now
    val failed = initial.copy(
      status = ProductionOutputStatus.Failed(reason),
      completedAt = Some(doneAt)
    )
    outputs.save(failed)
    failed

  private def describeThrowable(ex: Throwable): String =
    Option(ex.getMessage).filter(_.nonEmpty).getOrElse(ex.toString)

  override def listByOrder(orderId: OrderId): List[ProductionOutput] =
    outputs.findByOrder(orderId).sortBy(_.createdAt).reverse

  override def getOutput(outputId: ProductionOutputId): Either[DesignError, ProductionOutput] =
    outputs.findById(outputId).toRight(DesignError.OutputNotFound(outputId))

  override def openFile(
      outputId: ProductionOutputId,
      role: ProductionFileRole
  ): Either[DesignError, (ProductionFile, BlobContent)] =
    either {
      val out  = getOutput(outputId).ok
      val file = out.files.find(_.role == role).orFail(DesignError.OutputFileNotFound(outputId, role))
      val blob = blobs
        .open(file.blobKey)
        .mapError((e: BlobError) => DesignError.StorageUnavailable(e.message))
        .ok
        .orFail(DesignError.OutputFileNotFound(outputId, role))
      (file, blob)
    }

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

/** Single-round background worker helpers for draining queued manufacturing PDF jobs outside the checkout request path.
  *
  * Mirrors `NotificationDispatcher.tick`: callers (`AppServer` with `ox.sleep`, browser demo with `setInterval`) own
  * the loop and sleep. Call [[recoverStale]] once on startup, then [[tick]] periodically.
  */
object ProductionPdfDispatcher:
  def recoverStale(service: DesignProductionService, staleAfter: FiniteDuration = 10.minutes): Unit =
    try
      val n = service.recoverStaleGenerating(Effects.now.minusMillis(staleAfter.toMillis))
      if n > 0 then PlatformLog.warn(s"Production PDF worker: requeued $n stale Generating job(s) after startup")
    catch
      case NonFatal(cause) =>
        PlatformLog.error("Production PDF worker: stale job recovery failed", cause)

  def tick(service: DesignProductionService): Unit =
    try
      val r = service.processQueued()
      if r.failed > 0 then
        PlatformLog.warn(s"Production PDF worker: processed=${r.processed} ready=${r.ready} failed=${r.failed}")
      else if r.ready > 0 then PlatformLog.info(s"Production PDF worker: generated ${r.ready} manufacturing PDF output(s)")
    catch
      case NonFatal(cause) =>
        PlatformLog.error("Production PDF worker cycle failed", cause)
