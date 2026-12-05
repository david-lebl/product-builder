package mpbuilder.artwork
package core

import mpbuilder.shared.*
import kyo.*
import java.time.Instant

/** Pure automated prepress preflight evaluator. */
private[artwork] object PreflightEvaluator:

  def evaluate(
      specs: ExtractedFileSpecs,
      req: PreflightRequirement,
      now: Instant,
  ): PreflightReport =
    val resolutionCheck =
      if specs.resolutionDpi >= req.minResolutionDpi then
        PreflightCheckResult(PreflightCheckKind.Resolution, CheckOutcome.Passed)
      else if specs.resolutionDpi >= (req.minResolutionDpi * 2) / 3 then
        PreflightCheckResult(
          PreflightCheckKind.Resolution,
          CheckOutcome.Warning(s"Resolution ${specs.resolutionDpi} DPI is below recommended ${req.minResolutionDpi} DPI"),
        )
      else
        PreflightCheckResult(
          PreflightCheckKind.Resolution,
          CheckOutcome.Failed(s"Resolution ${specs.resolutionDpi} DPI is below minimum ${req.minResolutionDpi} DPI"),
        )

    val bleedCheck =
      if specs.bleed.value >= req.requiredBleed.value then
        PreflightCheckResult(PreflightCheckKind.Bleed, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.Bleed,
          CheckOutcome.Failed(s"Bleed ${specs.bleed.value}mm is less than required ${req.requiredBleed.value}mm"),
        )

    val tol = req.dimensionToleranceMm.value
    val matchesNormal =
      (specs.trimSize.width.value - req.expectedTrimSize.width.value).abs <= tol &&
        (specs.trimSize.height.value - req.expectedTrimSize.height.value).abs <= tol
    val matchesRotated =
      (specs.trimSize.width.value - req.expectedTrimSize.height.value).abs <= tol &&
        (specs.trimSize.height.value - req.expectedTrimSize.width.value).abs <= tol

    val dimCheck =
      if matchesNormal || matchesRotated then
        PreflightCheckResult(PreflightCheckKind.TrimDimensions, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.TrimDimensions,
          CheckOutcome.Failed(
            s"Trim size ${specs.trimSize.width.value}×${specs.trimSize.height.value}mm does not match expected " +
              s"${req.expectedTrimSize.width.value}×${req.expectedTrimSize.height.value}mm (±${tol}mm)"
          ),
        )

    val colorCheck =
      if req.allowedColorSpaces.contains(specs.colorSpace) then
        PreflightCheckResult(PreflightCheckKind.ColorSpace, CheckOutcome.Passed)
      else if specs.colorSpace == ColorSpace.RGB then
        PreflightCheckResult(
          PreflightCheckKind.ColorSpace,
          CheckOutcome.Warning("RGB artwork will be auto-converted to CMYK; minor color shift possible"),
        )
      else
        PreflightCheckResult(
          PreflightCheckKind.ColorSpace,
          CheckOutcome.Failed(s"Color space ${specs.colorSpace} not allowed (expected one of ${req.allowedColorSpaces.mkString(", ")})"),
        )

    val pageCheckOpt = req.expectedPageCount.map { expected =>
      if specs.pageCount == expected then
        PreflightCheckResult(PreflightCheckKind.PageCount, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.PageCount,
          CheckOutcome.Failed(s"Expected $expected page(s), found ${specs.pageCount}"),
        )
    }

    val fontCheck =
      if !req.requireEmbeddedFonts || specs.fontsEmbedded then
        PreflightCheckResult(PreflightCheckKind.FontEmbedding, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.FontEmbedding,
          CheckOutcome.Failed("Fonts are not embedded or converted to outlines"),
        )

    val transparencyCheck =
      if !specs.hasUnflattenedTransparency then
        PreflightCheckResult(PreflightCheckKind.Transparency, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.Transparency,
          CheckOutcome.Warning("Unflattened transparency detected — verify overprint preview"),
        )

    PreflightReport(
      checks = List(resolutionCheck, bleedCheck, dimCheck, colorCheck, fontCheck, transparencyCheck) ++ pageCheckOpt.toList,
      evaluatedAt = now,
    )

/** Internal ArtworkSubmission aggregate with immutable revision history. */
private[artwork] final case class ArtworkSubmission(
    id: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    versionIndex: Int,
    status: ArtworkStatus,
    revisions: NonEmptyChunk[ArtworkRevision],
):
  def latest: ArtworkRevision = revisions.last

  def nextRevisionNumber: Int = revisions.size + 1

  /** Whether another revision may be added: not once approved, and not beyond `cap` revisions. */
  def checkRevisable(cap: Option[Int]): Either[ArtworkError, Unit] =
    status match
      case _: ArtworkStatus.OperatorApproved => Left(ArtworkError.AlreadyFinalized(id, status))
      case _ =>
        cap.filter(revisions.size >= _).map(max => ArtworkError.TooManyRevisions(id, max)).toLeft(())

  def addRevision(
      file: AssetFileMetadata,
      specs: ExtractedFileSpecs,
      reqOpt: Option[PreflightRequirement],
      now: Instant,
      cap: Option[Int],
  ): Either[ArtworkError, ArtworkSubmission] =
    for
      _ <- checkRevisable(cap)
      _ <- ArtworkSubmission.checkFileSize(file)
    yield
      val report = reqOpt.map(r => PreflightEvaluator.evaluate(specs, r, now))
      val rev    = ArtworkRevision(nextRevisionNumber, file, specs, report, now)
      copy(status = ArtworkSubmission.statusAfter(report), revisions = revisions.appended(rev))

  def withPreflight(req: PreflightRequirement, now: Instant): ArtworkSubmission =
    val report    = PreflightEvaluator.evaluate(latest.extractedSpecs, req, now)
    val updatedRev = latest.copy(preflight = Some(report))
    val updatedRevs = NonEmptyChunk.fromIterableOption(revisions.init :+ updatedRev).getOrElse(revisions)
    val newStatus =
      if report.hasFailures then ArtworkStatus.PreflightFailed
      else ArtworkStatus.PreflightPassed
    copy(status = newStatus, revisions = updatedRevs)

  def approve(operatorId: EmployeeId, overrideFailures: Boolean, now: Instant): Either[ArtworkError, ArtworkSubmission] =
    status match
      case ArtworkStatus.PreflightFailed if !overrideFailures =>
        Left(ArtworkError.CannotApproveFailedPreflight(id))
      case _: ArtworkStatus.Rejected =>
        Left(ArtworkError.AlreadyFinalized(id, status))
      case _ =>
        Right(copy(status = ArtworkStatus.OperatorApproved(operatorId, now)))

  def requestChanges(notes: NonEmptyString): Either[ArtworkError, ArtworkSubmission] =
    status match
      case _: ArtworkStatus.OperatorApproved =>
        Left(ArtworkError.AlreadyFinalized(id, status))
      case _ =>
        Right(copy(status = ArtworkStatus.ChangesRequested(notes)))

  def reject(reason: NonEmptyString): Either[ArtworkError, ArtworkSubmission] =
    status match
      case _: ArtworkStatus.OperatorApproved =>
        Left(ArtworkError.AlreadyFinalized(id, status))
      case _ =>
        Right(copy(status = ArtworkStatus.Rejected(reason)))

  def withOwner(newOwner: ArtworkOwner): ArtworkSubmission =
    copy(owner = newOwner)

  def toView: ArtworkSubmissionView =
    ArtworkSubmissionView(
      id = id,
      owner = owner,
      componentKey = componentKey,
      versionIndex = versionIndex,
      status = status,
      latestRevision = latest,
      revisionCount = revisions.size,
      revisions = revisions.toList,
      createdAt = revisions.head.uploadedAt,
    )

private[artwork] object ArtworkSubmission:
  def create(
      id: ArtworkId,
      owner: ArtworkOwner,
      componentKey: ComponentKey,
      file: AssetFileMetadata,
      specs: ExtractedFileSpecs,
      requirement: Option[PreflightRequirement],
      now: Instant,
      versionIndex: Int = 1,
  ): Either[ArtworkError, ArtworkSubmission] =
    for
      _ <- checkFileSize(file)
      _ <- Either.cond(versionIndex >= 1, (), ArtworkError.InvalidVersionIndex(versionIndex))
    yield
      val report = requirement.map(r => PreflightEvaluator.evaluate(specs, r, now))
      val rev    = ArtworkRevision(1, file, specs, report, now)
      ArtworkSubmission(id, owner, componentKey, versionIndex, statusAfter(report), NonEmptyChunk.single(rev))

  def checkFileSize(file: AssetFileMetadata): Either[ArtworkError, Unit] =
    Either.cond(file.sizeBytes > 0, (), ArtworkError.InvalidFileSize(file.sizeBytes))

  /** Status after a file is uploaded: preflight result when a requirement was evaluated, else plain `Uploaded`. */
  def statusAfter(report: Option[PreflightReport]): ArtworkStatus = report match
    case None                     => ArtworkStatus.Uploaded
    case Some(r) if r.hasFailures => ArtworkStatus.PreflightFailed
    case Some(_)                  => ArtworkStatus.PreflightPassed

private[artwork] trait ArtworkRepository:
  def findById(id: ArtworkId): Option[ArtworkSubmission] < Async
  def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async
  def save(submission: ArtworkSubmission): Unit < Async
  def delete(id: ArtworkId): Unit < Async = Kyo.unit

private[artwork] final class ArtworkServiceLive(
    repo: ArtworkRepository,
    eventBus: EventBus,
    blobs: BlobStorage,
    policy: ArtworkStoragePolicy,
) extends ArtworkService:

  override def upload(cmd: UploadArtworkCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now <- Effects.now
      sub <- storing(cmd.artworkId, 1, cmd.file, cmd.uploader) { file =>
               ArtworkSubmission
                 .create(cmd.artworkId, cmd.owner, cmd.componentKey, file, cmd.extractedSpecs, cmd.requirement, now, cmd.versionIndex)
                 .orAbort
                 .map(sub => repo.save(sub).as(sub))
             }
      _   <- eventBus.publish(ArtworkUploaded(sub.id, sub.owner, sub.componentKey, sub.latest.revisionNumber, now))
    yield sub.toView

  override def uploadRevision(cmd: UploadRevisionCmd): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    val cap = policy.revisionCap(cmd.uploader)
    for
      now <- Effects.now
      sub <- repo.findById(cmd.artworkId).someOrFail(ArtworkError.NotFound(cmd.artworkId))
      _   <- sub.checkRevisable(cap).orAbort
      upd <- storing(sub.id, sub.nextRevisionNumber, cmd.file, cmd.uploader) { file =>
               sub.addRevision(file, cmd.extractedSpecs, cmd.requirement, now, cap).orAbort.map(upd => repo.save(upd).as(upd))
             }
      _   <- eventBus.publish(ArtworkUploaded(upd.id, upd.owner, upd.componentKey, upd.latest.revisionNumber, now))
    yield upd.toView

  /** Stores `upload` under the artwork's key for `revision` (checked against `uploader`'s limits) and runs `record`
    * with the stored file's metadata; when `record` fails the stored files are removed again.
    */
  private def storing[A](id: ArtworkId, revision: Int, upload: FileUpload, uploader: Uploader)(
      record: AssetFileMetadata => A < (Async & Abort[ArtworkError])
  ): A < (Async & Abort[ArtworkError]) =
    val key = ArtworkServiceLive.storageKey(id, revision, upload.fileName)
    BlobIngest
      .ingest(
        blobs,
        key,
        upload.downloadUrl.map(_.value),
        upload.previewUrl.orElse(upload.downloadUrl).map(_.value),
        policy.ingestRules(uploader),
      )
      .mapAbort(ArtworkError.FileRejected(_))
      .map { ingested =>
        val file = AssetFileMetadata(
          fileName = upload.fileName,
          // The detected format wins over the client's claim whenever bytes were stored.
          mimeType = ingested.format.map(f => NonEmptyString.unsafe(f.mimeType)).getOrElse(upload.declaredMimeType),
          sizeBytes = ingested.sizeBytes.getOrElse(upload.declaredSizeBytes).max(1L),
          storageKey = NonEmptyString.unsafe(key),
          checksumSha256 = ingested.checksumSha256.map(NonEmptyString.unsafe),
          downloadUrl = ingested.downloadUrl.map(NonEmptyString.unsafe),
          previewUrl = ingested.previewUrl.map(NonEmptyString.unsafe),
        )
        record(file).onAbort(deleteFiles(key))
      }

  /** Best effort: a missing file is not an error. */
  private def deleteFiles(storageKey: String): Unit < Async =
    blobs.delete(storageKey).ignore.andThen(blobs.delete(s"$storageKey.preview").ignore)

  override def runPreflight(artworkId: ArtworkId, requirement: PreflightRequirement): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now <- Effects.now
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd  = sub.withPreflight(requirement, now)
      _   <- repo.save(upd)
    yield upd.toView

  override def approve(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      overrideWarningsOrFailures: Boolean,
  ): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now <- Effects.now
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- (sub.approve(operatorId, overrideWarningsOrFailures, now)).orAbort
      _   <- repo.save(upd)
      _   <- eventBus.publish(ArtworkApproved(upd.id, upd.owner, operatorId, now))
    yield upd.toView

  override def requestChanges(artworkId: ArtworkId, notes: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now <- Effects.now
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- sub.requestChanges(notes).orAbort
      _   <- repo.save(upd)
      _   <- eventBus.publish(ArtworkChangesRequested(upd.id, upd.owner, upd.componentKey, notes, now))
    yield upd.toView

  override def reject(artworkId: ArtworkId, operatorId: EmployeeId, reason: NonEmptyString): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now <- Effects.now
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- sub.reject(reason).orAbort
      _   <- repo.save(upd)
      _   <- eventBus.publish(ArtworkRejected(upd.id, upd.owner, upd.componentKey, operatorId, reason, now))
    yield upd.toView

  override def reassignOwner(artworkId: ArtworkId, newOwner: ArtworkOwner): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      // Only drafts are claimable: an artwork already attached to an order line can never be moved elsewhere.
      _   <- Effects.failUnless(sub.owner.isDraft)(ArtworkError.NotADraft(artworkId, sub.owner))
      upd  = sub.withOwner(newOwner)
      _   <- repo.save(upd)
    yield upd.toView

  override def copyDraft(sourceId: ArtworkId, newId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError]) =
    for
      now    <- Effects.now
      source <- repo.findById(sourceId).someOrFail(ArtworkError.NotFound(sourceId))
      _      <- Effects.failUnless(source.owner.isDraft)(ArtworkError.NotADraft(sourceId, source.owner))
      rev     = source.latest
      key     = ArtworkServiceLive.storageKey(newId, 1, rev.file.fileName)
      file   <- copyFiles(rev.file, key)
      copied  = ArtworkSubmission(
                  id = newId,
                  owner = source.owner,
                  componentKey = source.componentKey,
                  versionIndex = source.versionIndex,
                  status = source.status,
                  revisions = NonEmptyChunk.single(rev.copy(revisionNumber = 1, file = file, uploadedAt = now)),
                )
      _      <- repo.save(copied)
      _      <- eventBus.publish(ArtworkUploaded(copied.id, copied.owner, copied.componentKey, 1, now))
    yield copied.toView

  /** Copies the stored original (and its separate preview, if any) of `file` to `key`. Metadata-only files (nothing
    * stored, e.g. browser-local `blob:` URLs) are copied as metadata.
    */
  private def copyFiles(file: AssetFileMetadata, key: String): AssetFileMetadata < (Async & Abort[ArtworkError]) =
    def copyBlob(from: String, to: String): Option[StoredBlob] < (Async & Abort[BlobError]) =
      blobs.get(from).map {
        case None          => None
        case Some(content) => blobs.put(to, content.bytes, content.meta.mimeType).map(Some(_))
      }
    val from          = file.storageKey.value
    val sharedPreview = file.previewUrl.isEmpty || file.previewUrl == file.downloadUrl
    val copied =
      for
        main    <- copyBlob(from, key)
        preview <- if sharedPreview then Kyo.lift(None) else copyBlob(s"$from.preview", s"$key.preview").onAbort(deleteFiles(key))
      yield
        val downloadUrl = main.flatMap(_.publicUrl).map(NonEmptyString.unsafe).orElse(file.downloadUrl)
        file.copy(
          storageKey = NonEmptyString.unsafe(key),
          downloadUrl = downloadUrl,
          previewUrl =
            if sharedPreview then file.previewUrl.flatMap(_ => downloadUrl)
            else preview.flatMap(_.publicUrl).map(NonEmptyString.unsafe).orElse(file.previewUrl),
        )
    copied.mapAbort(ArtworkError.FileRejected(_))

  override def deleteDraft(artworkId: ArtworkId): Unit < (Async & Abort[ArtworkError]) =
    for
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      _   <- Effects.failUnless(sub.owner.isDraft)(ArtworkError.CannotDeleteNonDraft(artworkId, sub.owner))
      _   <- repo.delete(artworkId)
      _   <- Kyo.foreachDiscard(sub.revisions.toList)(r => deleteFiles(r.file.storageKey.value))
    yield ()

  override def transferDrafts(from: Shopper, to: Shopper): Int < Async =
    for
      drafts <- repo.findByOwner(ArtworkOwner.Draft(from))
      _      <- Kyo.foreachDiscard(drafts)(d => repo.save(d.withOwner(ArtworkOwner.Draft(to))))
    yield drafts.size

  override def getById(artworkId: ArtworkId): ArtworkSubmissionView < (Async & Abort[ArtworkError.NotFound]) =
    repo.findById(artworkId).someOrFail(new ArtworkError.NotFound(artworkId)).map(_.toView)

  override def listByOwner(owner: ArtworkOwner): List[ArtworkSubmissionView] < Async =
    repo.findByOwner(owner).map(_.map(_.toView))

private[artwork] object ArtworkServiceLive:
  def make(repo: ArtworkRepository, eventBus: EventBus, blobs: BlobStorage, policy: ArtworkStoragePolicy): ArtworkService =
    ArtworkServiceLive(repo, eventBus, blobs, policy)

  /** One folder per artwork, one file per revision: the key never changes when a draft becomes an order's artwork. */
  def storageKey(id: ArtworkId, revision: Int, fileName: NonEmptyString): String =
    val cleaned = fileName.value.trim.replaceAll("[^a-zA-Z0-9._-]+", "-")
    s"artwork/${id.value}/r$revision-${if cleaned.nonEmpty then cleaned else "artwork"}"

