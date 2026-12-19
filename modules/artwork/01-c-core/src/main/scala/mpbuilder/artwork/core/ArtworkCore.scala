package mpbuilder.artwork
package core

import mpbuilder.shared.*

import java.time.Instant
import scala.util.control.NonFatal

/** Pure automated prepress preflight evaluator. */
private[artwork] object PreflightEvaluator:

  def evaluate(
      specs: ExtractedFileSpecs,
      req: PreflightRequirement,
      now: Instant
  ): PreflightReport =
    val resolutionCheck =
      if specs.resolutionDpi >= req.minResolutionDpi then
        PreflightCheckResult(PreflightCheckKind.Resolution, CheckOutcome.Passed)
      else if specs.resolutionDpi >= (req.minResolutionDpi * 2) / 3 then
        PreflightCheckResult(
          PreflightCheckKind.Resolution,
          CheckOutcome.Warning(
            s"Resolution ${specs.resolutionDpi} DPI is below recommended ${req.minResolutionDpi} DPI"
          )
        )
      else
        PreflightCheckResult(
          PreflightCheckKind.Resolution,
          CheckOutcome.Failed(s"Resolution ${specs.resolutionDpi} DPI is below minimum ${req.minResolutionDpi} DPI")
        )

    val bleedCheck =
      if specs.bleed.value >= req.requiredBleed.value then
        PreflightCheckResult(PreflightCheckKind.Bleed, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.Bleed,
          CheckOutcome.Failed(s"Bleed ${specs.bleed.value}mm is less than required ${req.requiredBleed.value}mm")
        )

    val tol           = req.dimensionToleranceMm.value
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
          )
        )

    val colorCheck =
      if req.allowedColorSpaces.contains(specs.colorSpace) then
        PreflightCheckResult(PreflightCheckKind.ColorSpace, CheckOutcome.Passed)
      else if specs.colorSpace == ColorSpace.RGB then
        PreflightCheckResult(
          PreflightCheckKind.ColorSpace,
          CheckOutcome.Warning("RGB artwork will be auto-converted to CMYK; minor color shift possible")
        )
      else
        PreflightCheckResult(
          PreflightCheckKind.ColorSpace,
          CheckOutcome.Failed(
            s"Color space ${specs.colorSpace} not allowed (expected one of ${req.allowedColorSpaces.mkString(", ")})"
          )
        )

    val pageCheckOpt = req.expectedPageCount.map { expected =>
      if specs.pageCount == expected then PreflightCheckResult(PreflightCheckKind.PageCount, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.PageCount,
          CheckOutcome.Failed(s"Expected $expected page(s), found ${specs.pageCount}")
        )
    }

    val fontCheck =
      if !req.requireEmbeddedFonts || specs.fontsEmbedded then
        PreflightCheckResult(PreflightCheckKind.FontEmbedding, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.FontEmbedding,
          CheckOutcome.Failed("Fonts are not embedded or converted to outlines")
        )

    val transparencyCheck =
      if !specs.hasUnflattenedTransparency then
        PreflightCheckResult(PreflightCheckKind.Transparency, CheckOutcome.Passed)
      else
        PreflightCheckResult(
          PreflightCheckKind.Transparency,
          CheckOutcome.Warning("Unflattened transparency detected — verify overprint preview")
        )

    PreflightReport(
      checks =
        List(resolutionCheck, bleedCheck, dimCheck, colorCheck, fontCheck, transparencyCheck) ++ pageCheckOpt.toList,
      evaluatedAt = now
    )

/** Internal ArtworkSubmission aggregate with immutable revision history. */
private[artwork] final case class ArtworkSubmission(
    id: ArtworkId,
    owner: ArtworkOwner,
    componentKey: ComponentKey,
    versionIndex: Int,
    status: ArtworkStatus,
    revisions: NonEmptyChunk[ArtworkRevision],
    source: ArtworkSource = ArtworkSource.CustomerUpload
):
  def latest: ArtworkRevision = revisions.last

  def nextRevisionNumber: Int = revisions.size + 1

  /** Whether another revision may be added: not once approved, and not beyond `cap` revisions. */
  def checkRevisable(cap: Option[Int]): Either[ArtworkError, Unit] =
    status match
      case _: ArtworkStatus.OperatorApproved => Left(ArtworkError.AlreadyFinalized(id, status))
      case _                                 =>
        cap.filter(revisions.size >= _).map(max => ArtworkError.TooManyRevisions(id, max)).toLeft(())

  def addRevision(
      file: AssetFileMetadata,
      specs: ExtractedFileSpecs,
      reqOpt: Option[PreflightRequirement],
      now: Instant,
      cap: Option[Int]
  ): Either[ArtworkError, ArtworkSubmission] =
    checkRevisable(cap).map { _ =>
      val report = reqOpt.map(r => PreflightEvaluator.evaluate(specs, r, now))
      val rev    = ArtworkRevision(nextRevisionNumber, file, specs, report, now)
      copy(status = ArtworkSubmission.statusAfter(report), revisions = revisions.appended(rev))
    }

  def withPreflight(req: PreflightRequirement, now: Instant): ArtworkSubmission =
    val report      = PreflightEvaluator.evaluate(latest.extractedSpecs, req, now)
    val updatedRev  = latest.copy(preflight = Some(report))
    val updatedRevs = NonEmptyChunk.fromIterableOption(revisions.init :+ updatedRev).getOrElse(revisions)
    val newStatus   =
      if report.hasFailures then ArtworkStatus.PreflightFailed
      else ArtworkStatus.PreflightPassed
    copy(status = newStatus, revisions = updatedRevs)

  def approve(
      operatorId: EmployeeId,
      overrideFailures: Boolean,
      now: Instant
  ): Either[ArtworkError, ArtworkSubmission] =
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

  def withDesignSnapshot(snapshotId: DesignSnapshotId): ArtworkSubmission =
    source match
      case ArtworkSource.DesignStudio(designId, _) =>
        copy(source = ArtworkSource.DesignStudio(designId, Some(snapshotId)))
      case ArtworkSource.CustomerUpload => this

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
      source = source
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
      source: ArtworkSource = ArtworkSource.CustomerUpload
  ): Either[ArtworkError, ArtworkSubmission] =
    Either.cond(versionIndex >= 1, (), ArtworkError.InvalidVersionIndex(versionIndex)).map { _ =>
      val report = requirement.map(r => PreflightEvaluator.evaluate(specs, r, now))
      val rev    = ArtworkRevision(1, file, specs, report, now)
      ArtworkSubmission(id, owner, componentKey, versionIndex, statusAfter(report), NonEmptyChunk.single(rev), source)
    }

  /** Status after a file is uploaded: preflight result when a requirement was evaluated, else plain `Uploaded`. */
  def statusAfter(report: Option[PreflightReport]): ArtworkStatus = report match
    case None                     => ArtworkStatus.Uploaded
    case Some(r) if r.hasFailures => ArtworkStatus.PreflightFailed
    case Some(_)                  => ArtworkStatus.PreflightPassed

private[artwork] trait ArtworkRepository:
  def findById(id: ArtworkId): Option[ArtworkSubmission]
  def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission]
  def save(submission: ArtworkSubmission): Unit
  def delete(id: ArtworkId): Unit = ()

/** The artwork service over any [[BlobStorage]]. With `directUploads` the store's own presigned requests carry the
  * bytes ([[UploadTarget.Direct]]) and they are verified by reading them back when claimed; without it they travel
  * through [[receiveUpload]] and are verified on the way in. Everything else is the same in both modes.
  */
private[artwork] final class ArtworkServiceLive(
    repo: ArtworkRepository,
    uploads: StagedUploadRepository,
    eventBus: EventBus,
    blobs: BlobStorage,
    policy: ArtworkStoragePolicy,
    directUploads: Option[DirectUploads]
) extends ArtworkService:
  import ArtworkServiceLive.*

  // ── Staged uploads ──────────────────────────────────────────────────────────

  override def beginUpload(cmd: BeginUploadCmd): Either[ArtworkError, UploadTicket] =
    either {
      val max = policy.maxFileBytes(cmd.purpose, cmd.uploader)
      Effects.failWhen(cmd.size == ByteSize.Zero)(ArtworkError.FileRejected(ContentRejection.Empty))
      Effects.failWhen(cmd.size > max)(ArtworkError.FileTooLarge(cmd.size, max))
      val now  = Effects.now
      val open = uploads.countOpen(cmd.owner, now)
      Effects.failWhen(open >= policy.maxOpenUploads)(ArtworkError.TooManyOpenUploads(policy.maxOpenUploads))
      val id        = UploadId.random
      val staging   = blobKey(StagedUpload.stagingKey(id)).ok
      val expiresAt = now.plusMillis(policy.uploadTtl.toMillis)
      val transfer  = directUploads.fold(UploadTransfer.ThroughApi(policy.uploadPartSize))(_ => UploadTransfer.Direct)
      val target    = directUploads match
        case Some(direct) => UploadTarget.Direct(storage(direct.presignUpload(staging, cmd.size, expiresAt)).ok)
        case None         => UploadTarget.ThroughApi(policy.uploadPartSize)
      uploads.insert(StagedUpload.begin(id, cmd, transfer, now, expiresAt))
      UploadTicket(id, target, cmd.size, expiresAt)
    }

  override def receiveUpload(
      id: UploadId,
      owner: UploadOwner,
      part: PartNumber,
      body: ByteStream
  ): Either[ArtworkError, UploadProgress] =
    either {
      val now    = Effects.now
      val staged = uploads.find(id).orFail(ArtworkError.UploadNotFound(id))
      staged.acceptPart(owner, part, now).ok match
        case PartIntake.Store(parts, size, next) => receivePart(staged, parts, part, size, next, body).ok
        case PartIntake.Replay(content)          =>
          // The answer to the last part was lost and the client sent it again: same answer, nothing stored.
          storage(body.drain).ok
          UploadProgress.Complete(ReceivedUpload(id, staged.fileName, content))
    }

  /** Stores `part` (the upload being at `Receiving(next)`) and records it; the last part then completes the upload. */
  private def receivePart(
      staged: StagedUpload,
      parts: UploadParts,
      part: PartNumber,
      size: ByteSize,
      next: PartNumber,
      body: ByteStream
  ): Either[ArtworkError, UploadProgress] =
    either {
      val stored   = StagedUploadState.Receiving(part.next)
      val key      = blobKey(StagedUpload.partKey(staged.id, part)).ok
      val verified = storage(storePart(staged, part, size, key, body)).ok
      advance(staged, part, StagedUploadState.Receiving(next), stored, written = key, ownedByUpload = false).ok
      if parts.isLast(part) then UploadProgress.Complete(complete(staged, parts, stored, verified).ok)
      else UploadProgress.PartStored(staged.id, part.next)
    }

  /** Stores one part atomically under `key`, held to its exact `size`. The first part is also verified against the
    * format allowlist (its head is all the sniffing needs), so a wrong file type is refused before the rest is sent;
    * its [[VerifiedContent]] is returned (for a one-part upload, that of the whole file).
    */
  private def storePart(
      staged: StagedUpload,
      part: PartNumber,
      size: ByteSize,
      key: BlobKey,
      body: ByteStream
  ): Either[BlobError, Option[VerifiedContent]] =
    if part == PartNumber.First then
      ContentIngest
        .verify(body, policy.contentRules(staged.purpose, size))(blobs.put(key, MediaType.OctetStream, _))
        .map(r => Some(r._2))
    else blobs.put(key, MediaType.OctetStream, ContentIngest.exactly(body, size)).map(_ => None)

  /** Moves `staged` from `from` to `to` (compare-and-set) after `part`'s bytes were written to `written`. Losing the
    * race is fine when a concurrent request already got the upload to `to` (a retried part); otherwise it is a
    * conflict. The bytes just written are deleted again when they can no longer be used: always once the upload is
    * gone (purged or claimed meanwhile), and — unless `written` is the upload's own file (`ownedByUpload`), which the
    * winner may hold — once it is past receiving parts.
    */
  private def advance(
      staged: StagedUpload,
      part: PartNumber,
      from: StagedUploadState,
      to: StagedUploadState,
      written: BlobKey,
      ownedByUpload: Boolean
  ): Either[ArtworkError, Unit] =
    if uploads.transition(staged.id, from, to) then Right(())
    else
      uploads.find(staged.id) match
        case Some(current) if current.state == to => Right(())
        case Some(current)                        =>
          val useless = !ownedByUpload && (current.state match
            case StagedUploadState.Receiving(_)                                => false
            case StagedUploadState.Received(_) | StagedUploadState.Claiming(_) => true)
          Effects.when(useless)(deleteFiles(List(written)))
          Left(current.conflict(part))
        case None =>
          deleteFiles(List(written))
          Left(ArtworkError.UploadNotFound(staged.id))

  /** Every part is stored (the upload is at `from`): puts the whole verified file under `staging/<id>` and records it.
    * A one-part upload was fully verified as its part was stored (`verified`), so its part is simply moved there;
    * otherwise the parts are concatenated and verified on their way into the store. A refused file discards its parts
    * and restarts the upload; a storage failure keeps them, so sending the last part again retries.
    */
  private def complete(
      staged: StagedUpload,
      parts: UploadParts,
      from: StagedUploadState,
      verified: Option[VerifiedContent]
  ): Either[ArtworkError, ReceivedUpload] =
    either {
      val partKeys = Effects.traverse(parts.all)(part => blobKey(StagedUpload.partKey(staged.id, part))).ok
      val staging  = blobKey(StagedUpload.stagingKey(staged.id)).ok
      val rules    = policy.contentRules(staged.purpose, staged.declaredSize)
      val result   = storage(
        (partKeys, verified) match
          case (single :: Nil, Some(content)) => blobs.move(single, staging, MediaType.OctetStream).map(_ => content)
          case _                              =>
            ContentIngest
              .verify(concatenated(partKeys), rules)(blobs.put(staging, MediaType.OctetStream, _))
              .map(_._2)
      )
      result match
        case Right(content) =>
          advance(
            staged,
            parts.all.last,
            from,
            StagedUploadState.Received(content),
            written = staging,
            ownedByUpload = true
          ).ok
          deleteFiles(partKeys)
          ReceivedUpload(staged.id, staged.fileName, content)
        case Left(refused: ArtworkError.FileRejected) =>
          val _ = uploads.transition(staged.id, from, StagedUploadState.Receiving(PartNumber.First))
          deleteFiles(partKeys)
          Effects.fail(refused)
        case Left(other) => Effects.fail(other)
    }

  /** The objects under `keys` read back to back, each opened only when the previous one is done. */
  private def concatenated(keys: List[BlobKey]): ByteStream =
    ByteStream.concat(
      keys.map { key =>
        new ByteStream(() =>
          blobs.open(key).flatMap {
            case Some(content) => content.body.open()
            case None          => Left(BlobError.NotFound(key))
          }
        )
      }
    )

  override def purgeExpiredUploads: Int =
    val now     = Effects.now
    val expired = uploads.expired(now)
    expired.count { staged =>
      val removed = uploads.remove(staged.id)
      Effects.when(removed)(deleteFiles(StagedUpload.allKeys(staged)))
      removed
    }

  // ── Claiming uploads ────────────────────────────────────────────────────────

  override def upload(cmd: UploadArtworkCmd): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now = Effects.now
      val sub = claiming(cmd.artworkId, 1, cmd.file, cmd.uploadedBy, now) { file =>
        ArtworkSubmission.create(
          cmd.artworkId,
          cmd.owner,
          cmd.componentKey,
          file,
          cmd.extractedSpecs,
          cmd.requirement,
          now,
          cmd.versionIndex,
          cmd.source
        )
      }(repo.save).ok
      eventBus.publish(ArtworkUploaded(sub.id, sub.owner, sub.componentKey, sub.latest.revisionNumber, now))
      sub.toView
    }

  override def uploadRevision(cmd: UploadRevisionCmd): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val cap = policy.revisionCap(cmd.uploader)
      val now = Effects.now
      val sub = repo.findById(cmd.artworkId).orFail(ArtworkError.NotFound(cmd.artworkId))
      // Refused before any upload is inspected or claimed.
      sub.checkRevisable(cap).ok
      val upd = claiming(sub.id, sub.nextRevisionNumber, cmd.file, cmd.uploadedBy, now) { file =>
        sub.addRevision(file, cmd.extractedSpecs, cmd.requirement, now, cap)
      }(repo.save).ok
      eventBus.publish(ArtworkUploaded(upd.id, upd.owner, upd.componentKey, upd.latest.revisionNumber, now))
      upd.toView
    }

  /** Claims `file`'s uploads for revision `revision` of artwork `artworkId`:
    *   1. checks every referenced upload (owner, expiry, purpose) and establishes its verified content (a direct
    *      upload is verified now, see [[verifyDirect]]);
    *   1. builds the aggregate with `build` (pure — any refusal leaves the uploads claimable);
    *   1. reserves the uploads (`Received` → `Claiming`, compare-and-set, so of two concurrent claims only one wins);
    *   1. moves the bytes to the artwork's keys and `persist`s the aggregate — when either fails, the bytes are moved
    *      back and the uploads released, so the claim may be retried;
    *   1. deletes the upload records and whatever else is left under their staging keys (late parts, bytes a
    *      client sent to its direct-upload URL again).
    */
  private def claiming[A](artworkId: ArtworkId, revision: Int, file: FileUpload, claimant: UploadOwner, now: Instant)(
      build: AssetFileMetadata => Either[ArtworkError, A]
  )(persist: A => Unit): Either[ArtworkError, A] =
    either {
      val original      = locate(file.original, UploadPurpose.Original, claimant, now).ok
      val preview       = Effects.traverseOption(file.preview)(locate(_, UploadPurpose.Preview, claimant, now)).ok
      val originalClaim = verified(original, artworkId, revision).ok
      val previewClaim  = Effects.traverseOption(preview)(verified(_, artworkId, revision)).ok
      val result = build(AssetFileMetadata(original.fileName, originalClaim.stored, previewClaim.map(_.stored))).ok
      val claims = originalClaim :: previewClaim.toList
      reserve(claims).ok
      cleaningUp(either[ArtworkError, Unit] {
        claims.foreach { c =>
          val _ = storage(blobs.move(c.source, c.target, c.content.format.mediaType)).ok
        }
        persist(result)
      })(release(claims)).ok
      claims.foreach { c =>
        val _ = uploads.remove(c.upload.id)
        deleteFiles(StagedUpload.allKeys(c.upload))
      }
      result
    }

  private def locate(
      id: UploadId,
      purpose: UploadPurpose,
      claimant: UploadOwner,
      now: Instant
  ): Either[ArtworkError, StagedUpload] =
    either {
      val staged = uploads.find(id).orFail(ArtworkError.UploadNotFound(id))
      staged.checkClaim(claimant, purpose, now).ok
      staged
    }

  /** The upload's verified content and where its bytes are: recorded once a through-API upload was received;
    * established now for a direct upload. An upload another claim is reserving is reported as missing.
    */
  private def verified(
      staged: StagedUpload,
      artworkId: ArtworkId,
      revision: Int
  ): Either[ArtworkError, Claim] =
    either {
      val target          = blobKey(fileKey(artworkId, revision, staged.id)).ok
      val (source, stats) = staged.state match
        case StagedUploadState.Received(content) => blobKey(StagedUpload.receivedKey(staged)).ok -> content
        case StagedUploadState.Claiming(_)       => Effects.fail(ArtworkError.UploadNotFound(staged.id))
        case StagedUploadState.Receiving(_)      =>
          staged.transfer match
            case UploadTransfer.Direct        => verifyDirect(staged).ok
            case UploadTransfer.ThroughApi(_) => Effects.fail(ArtworkError.UploadNotReceived(staged.id))
      Claim(staged, source, target, stats)
    }

  /** Verifies the bytes a client uploaded straight to `staging/<id>`. They are first moved to the quarantine key,
    * which no presigned request names, and verified there — so what is verified is exactly what gets promoted,
    * whatever the client sends to its URL afterwards. A refused file is deleted (the client may upload it again
    * until the upload expires); an accepted one is recorded as `Received`.
    */
  private def verifyDirect(staged: StagedUpload): Either[ArtworkError, (BlobKey, VerifiedContent)] =
    either {
      val staging    = blobKey(StagedUpload.stagingKey(staged.id)).ok
      val quarantine = blobKey(StagedUpload.quarantineKey(staged.id)).ok
      // Nothing to move: never uploaded, or moved by an earlier attempt that did not finish (then verified below).
      storage(
        blobs.move(staging, quarantine, MediaType.OctetStream) match
          case Right(_) | Left(BlobError.NotFound(_)) => Right(())
          case Left(other)                            => Left(other)
      ).ok
      val stored  = storage(blobs.open(quarantine)).ok.orFail(ArtworkError.UploadNotReceived(staged.id))
      val content = storage(ContentIngest.inspect(stored.body, policy.contentRules(staged.purpose, staged.declaredSize)))
        .onAbort(deleteFiles(List(quarantine)))
        .ok
      val recorded = uploads.transition(staged.id, staged.state, StagedUploadState.Received(content))
      Effects.failUnless(recorded)(ArtworkError.UploadNotFound(staged.id))
      quarantine -> content
    }

  /** Reserves every claimed upload; if another claim got one first, releases the others and fails like a missing
    * upload.
    */
  private def reserve(claims: List[Claim]): Either[ArtworkError, Unit] =
    val reserved = claims.map(c => c -> uploads.transition(c.upload.id, c.received, c.claiming))
    reserved.collectFirst { case (c, false) => c.upload.id } match
      case None       => Right(())
      case Some(lost) =>
        reserved.collect { case (c, true) => c }.foreach { c =>
          val _ = uploads.transition(c.upload.id, c.claiming, c.received)
        }
        Left(ArtworkError.UploadNotFound(lost))

  /** Undoes a failed claim (best effort): moves bytes already at their target back and releases the uploads. An
    * upload whose bytes cannot be moved back stays `Claiming` until it is purged.
    */
  private def release(claims: List[Claim]): Unit =
    claims.foreach { c =>
      val res =
        try
          blobs.stat(c.target).flatMap { at =>
            if at.isDefined then blobs.move(c.target, c.source, MediaType.OctetStream).map(_ => ())
            else Right(())
          }
        catch case NonFatal(ex) => Left(BlobError.StorageFailure(ex.toString))
      res match
        case Left(err) => PlatformLog.warn(s"Releasing upload '${c.upload.id.value}' failed: $err")
        case Right(()) => val _ = uploads.transition(c.upload.id, c.claiming, c.received)
    }

  // ── Review workflow ─────────────────────────────────────────────────────────

  override def runPreflight(
      artworkId: ArtworkId,
      requirement: PreflightRequirement
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now = Effects.now
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      val upd = sub.withPreflight(requirement, now)
      repo.save(upd)
      upd.toView
    }

  override def approve(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      overrideWarningsOrFailures: Boolean
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now = Effects.now
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      val upd = sub.approve(operatorId, overrideWarningsOrFailures, now).ok
      repo.save(upd)
      eventBus.publish(ArtworkApproved(upd.id, upd.owner, operatorId, now))
      upd.toView
    }

  override def requestChanges(
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now = Effects.now
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      val upd = sub.requestChanges(notes).ok
      repo.save(upd)
      eventBus.publish(ArtworkChangesRequested(upd.id, upd.owner, upd.componentKey, notes, now))
      upd.toView
    }

  override def reject(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      reason: NonEmptyString
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now = Effects.now
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      val upd = sub.reject(reason).ok
      repo.save(upd)
      eventBus.publish(ArtworkRejected(upd.id, upd.owner, upd.componentKey, operatorId, reason, now))
      upd.toView
    }

  // ── Drafts ──────────────────────────────────────────────────────────────────

  override def reassignOwner(
      artworkId: ArtworkId,
      newOwner: ArtworkOwner
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      // Only drafts are claimable: an artwork already attached to an order line can never be moved elsewhere.
      Effects.failUnless(sub.owner.isDraft)(ArtworkError.NotADraft(artworkId, sub.owner))
      val upd = sub.withOwner(newOwner)
      repo.save(upd)
      upd.toView
    }

  override def copyDraft(sourceId: ArtworkId, newId: ArtworkId): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val now    = Effects.now
      val source = repo.findById(sourceId).orFail(ArtworkError.NotFound(sourceId))
      Effects.failUnless(source.owner.isDraft)(ArtworkError.NotADraft(sourceId, source.owner))
      val rev    = source.latest
      val file   = copyFiles(rev.file, newId).ok
      val copied = ArtworkSubmission(
        id = newId,
        owner = source.owner,
        componentKey = source.componentKey,
        versionIndex = source.versionIndex,
        status = source.status,
        revisions = NonEmptyChunk.single(rev.copy(revisionNumber = 1, file = file, uploadedAt = now)),
        source = source.source
      )
      cleaningUp(Right(repo.save(copied)))(deleteFiles(file.storedFiles.map(_.key))).ok
      eventBus.publish(ArtworkUploaded(copied.id, copied.owner, copied.componentKey, 1, now))
      copied.toView
    }

  /** Server-side copies of `file`'s objects into `newId`'s folder (same file names). */
  private def copyFiles(file: AssetFileMetadata, newId: ArtworkId): Either[ArtworkError, AssetFileMetadata] =
    def copyOne(stored: StoredFile): Either[ArtworkError, StoredFile] =
      either {
        val to = blobKey(BlobKey(s"artwork/${newId.value}").flatMap(_ / stored.key.fileName)).ok
        val _  = storage(blobs.copy(stored.key, to)).ok
        stored.copy(key = to)
      }
    either {
      val original = copyOne(file.original).ok
      val preview  = cleaningUp(Effects.traverseOption(file.preview)(copyOne))(deleteFiles(List(original.key))).ok
      file.copy(original = original, preview = preview)
    }

  override def deleteDraft(artworkId: ArtworkId): Either[ArtworkError, Unit] =
    either {
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      Effects.failUnless(sub.owner.isDraft)(ArtworkError.CannotDeleteNonDraft(artworkId, sub.owner))
      repo.delete(artworkId)
      deleteFiles(sub.revisions.toList.flatMap(_.file.storedFiles.map(_.key)))
    }

  override def transferDrafts(from: Shopper, to: Shopper): Int =
    val drafts = repo.findByOwner(ArtworkOwner.Draft(from))
    drafts.foreach(d => repo.save(d.withOwner(ArtworkOwner.Draft(to))))
    val _ = uploads.transferOwner(UploadOwner.Shopper(from), UploadOwner.Shopper(to))
    drafts.size

  override def claimDesignAssetUpload(
      uploadId: UploadId,
      owner: UploadOwner,
      destinationKey: Sha256Digest => Either[BlobError.InvalidKey, BlobKey]
  ): Either[ArtworkError, (NonEmptyString, StoredFile)] =
    either {
      val now                 = Effects.now
      val staged              = locate(uploadId, UploadPurpose.DesignAsset, owner, now).ok
      val (sourceKey, content) = staged.state match
        case StagedUploadState.Received(content) => blobKey(StagedUpload.receivedKey(staged)).ok -> content
        case StagedUploadState.Claiming(_)       => Effects.fail(ArtworkError.UploadNotFound(staged.id))
        case StagedUploadState.Receiving(_)      =>
          staged.transfer match
            case UploadTransfer.Direct        => verifyDirect(staged).ok
            case UploadTransfer.ThroughApi(_) => Effects.fail(ArtworkError.UploadNotReceived(staged.id))
      val targetKey = blobKey(destinationKey(content.sha256)).ok
      val claim     = Claim(staged, sourceKey, targetKey, content)
      reserve(List(claim)).ok
      val existed = cleaningUp(storage(blobs.stat(targetKey))) {
        val _ = uploads.transition(staged.id, claim.claiming, claim.received)
      }.ok
      if existed.isEmpty then
        cleaningUp(storage(blobs.move(sourceKey, targetKey, content.format.mediaType)).map(_ => ()))(
          release(List(claim))
        ).ok
      val _ = uploads.remove(staged.id)
      deleteFiles(StagedUpload.allKeys(staged))
      (staged.fileName, claim.stored)
    }

  override def attachDesignSnapshot(
      artworkId: ArtworkId,
      snapshotId: DesignSnapshotId
  ): Either[ArtworkError, ArtworkSubmissionView] =
    either {
      val sub = repo.findById(artworkId).orFail(ArtworkError.NotFound(artworkId))
      val upd = sub.withDesignSnapshot(snapshotId)
      repo.save(upd)
      upd.toView
    }

  override def getById(artworkId: ArtworkId): Either[ArtworkError.NotFound, ArtworkSubmissionView] =
    repo.findById(artworkId).map(_.toView).toRight(ArtworkError.NotFound(artworkId))

  override def listByOwner(owner: ArtworkOwner): List[ArtworkSubmissionView] =
    repo.findByOwner(owner).map(_.toView)

  // ── Storage helpers ─────────────────────────────────────────────────────────

  /** Best effort: a missing file is not an error, and a failing delete only leaves an orphan behind. */
  private def deleteFiles(keys: List[BlobKey]): Unit =
    keys.foreach { key =>
      val _ = blobs.delete(key)
    }

private[artwork] object ArtworkServiceLive:
  def make(
      repo: ArtworkRepository,
      uploads: StagedUploadRepository,
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      directUploads: Option[DirectUploads]
  ): ArtworkService =
    ArtworkServiceLive(repo, uploads, eventBus, blobs, policy, directUploads)

  /** A staged upload being claimed: its verified bytes move from `source` to `target`. */
  private final case class Claim(upload: StagedUpload, source: BlobKey, target: BlobKey, content: VerifiedContent):
    def stored: StoredFile          = StoredFile(target, content.format, content.size, content.sha256)
    def received: StagedUploadState = StagedUploadState.Received(content)
    def claiming: StagedUploadState = StagedUploadState.Claiming(content)

  /** `artwork/<artworkId>/r<revision>-<uploadId>`: one folder per artwork, unguessable and never derived from the
    * client's file name; the key never changes when a draft becomes an order's artwork.
    */
  def fileKey(artworkId: ArtworkId, revision: Int, upload: UploadId): Either[BlobError.InvalidKey, BlobKey] =
    BlobKey(s"artwork/${artworkId.value}/r$revision-${upload.value}")

  private def blobKey(key: Either[BlobError.InvalidKey, BlobKey]): Either[ArtworkError, BlobKey] =
    key.left.map(e => ArtworkError.StorageUnavailable(e.message))

  /** Rejected bytes are the client's fault; anything else the store's. */
  private def storage[A](result: Either[BlobError, A]): Either[ArtworkError, A] =
    result.left.map {
      case BlobError.Rejected(reason) => ArtworkError.FileRejected(reason)
      case other                      => ArtworkError.StorageUnavailable(other.message)
    }

  /** Runs `body`; when it returns `Left` or throws a non-fatal exception, runs `cleanup` first and then fails the same
    * way. (Note: `body` must capture any inner `either` boundary rather than calling `.ok` directly against an outer
    * one, since `boundary.Break` is a `ControlThrowable`.)
    */
  private def cleaningUp[A](body: => Either[ArtworkError, A])(cleanup: => Unit): Either[ArtworkError, A] =
    try
      val res = body
      if res.isLeft then cleanup
      res
    catch
      case NonFatal(t) =>
        cleanup
        throw t
