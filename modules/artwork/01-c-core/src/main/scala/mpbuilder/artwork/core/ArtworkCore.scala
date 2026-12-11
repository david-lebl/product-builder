package mpbuilder.artwork
package core

import mpbuilder.shared.*
import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import scala.concurrent.duration.*
import java.time.Instant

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
  def findById(id: ArtworkId): IO[Option[ArtworkSubmission]]
  def findByOwner(owner: ArtworkOwner): IO[List[ArtworkSubmission]]
  def save(submission: ArtworkSubmission): IO[Unit]
  def delete(id: ArtworkId): IO[Unit] = IO.unit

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

  override def beginUpload(cmd: BeginUploadCmd): EitherT[IO, ArtworkError, UploadTicket] =
    val max = policy.maxFileBytes(cmd.purpose, cmd.uploader)
    for
      _       <- Effects.failWhen(cmd.size == ByteSize.Zero)(ArtworkError.FileRejected(ContentRejection.Empty))
      _       <- Effects.failWhen(cmd.size > max)(ArtworkError.FileTooLarge(cmd.size, max))
      now     <- Effects.now.liftE
      open    <- uploads.countOpen(cmd.owner, now).liftE
      _       <- Effects.failWhen(open >= policy.maxOpenUploads)(ArtworkError.TooManyOpenUploads(policy.maxOpenUploads))
      id      <- UploadId.random.liftE
      staging <- blobKey(StagedUpload.stagingKey(id))
      expiresAt = now.plusMillis(policy.uploadTtl.toMillis)
      transfer  = directUploads.fold(UploadTransfer.ThroughApi(policy.uploadPartSize))(_ => UploadTransfer.Direct)
      target <- (directUploads match
        case Some(direct) => storage(direct.presignUpload(staging, cmd.size, expiresAt)).map(UploadTarget.Direct(_))
        case None         => Effects.pure(UploadTarget.ThroughApi(policy.uploadPartSize))
      ): EitherT[IO, ArtworkError, UploadTarget]
      _ <- uploads.insert(StagedUpload.begin(id, cmd, transfer, now, expiresAt)).liftE
    yield UploadTicket(id, target, cmd.size, expiresAt)

  override def receiveUpload(
      id: UploadId,
      owner: UploadOwner,
      part: PartNumber,
      body: ByteStream
  ): EitherT[IO, ArtworkError, UploadProgress] =
    for
      now      <- Effects.now.liftE
      staged   <- uploads.find(id).someOrFail[ArtworkError](ArtworkError.UploadNotFound(id))
      intake   <- staged.acceptPart(owner, part, now).liftE
      progress <- (intake match
        case PartIntake.Store(parts, size, next) => receivePart(staged, parts, part, size, next, body)
        case PartIntake.Replay(content)          =>
          // The answer to the last part was lost and the client sent it again: same answer, nothing stored.
          storage(BlobStorage.attempt(body.compile.drain))
            .as(UploadProgress.Complete(ReceivedUpload(id, staged.fileName, content)))
      ): EitherT[IO, ArtworkError, UploadProgress]
    yield progress

  /** Stores `part` (the upload being at `Receiving(next)`) and records it; the last part then completes the upload. */
  private def receivePart(
      staged: StagedUpload,
      parts: UploadParts,
      part: PartNumber,
      size: ByteSize,
      next: PartNumber,
      body: ByteStream
  ): EitherT[IO, ArtworkError, UploadProgress] =
    val stored = StagedUploadState.Receiving(part.next)
    for
      key      <- blobKey(StagedUpload.partKey(staged.id, part))
      verified <- storage(storePart(staged, part, size, key, body))
      _        <- advance(staged, part, StagedUploadState.Receiving(next), stored, written = key, ownedByUpload = false)
      progress <-
        (if parts.isLast(part) then complete(staged, parts, stored, verified).map(UploadProgress.Complete(_))
         else Effects.pure(UploadProgress.PartStored(staged.id, part.next))): EitherT[IO, ArtworkError, UploadProgress]
    yield progress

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
  ): EitherT[IO, BlobError, Option[VerifiedContent]] =
    if part == PartNumber.First then
      ContentIngest
        .verify(body, policy.contentRules(staged.purpose, size))(blobs.put(key, MediaType.OctetStream, _))
        .map(r => Some(r._2))
    else blobs.put(key, MediaType.OctetStream, ContentIngest.exactly(body, size)).as(None)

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
  ): EitherT[IO, ArtworkError, Unit] =
    uploads.transition(staged.id, from, to).liftE.flatMap { moved =>
      if moved then Effects.unit
      else
        uploads.find(staged.id).liftE.flatMap {
          case Some(current) if current.state == to => Effects.unit
          case Some(current)                        =>
            val useless = !ownedByUpload && (current.state match
              case StagedUploadState.Receiving(_)                                => false
              case StagedUploadState.Received(_) | StagedUploadState.Claiming(_) => true)
            deleteFiles(List(written)).whenA(useless).liftE *> Effects.fail(current.conflict(part))
          case None => deleteFiles(List(written)).liftE *> Effects.fail(ArtworkError.UploadNotFound(staged.id))
        }
    }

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
  ): EitherT[IO, ArtworkError, ReceivedUpload] =
    for
      partKeys <- parts.all.traverse(part => blobKey(StagedUpload.partKey(staged.id, part))).map(_.toList)
      staging  <- blobKey(StagedUpload.stagingKey(staged.id))
      rules = policy.contentRules(staged.purpose, staged.declaredSize)
      result <- storage(
        (partKeys, verified) match
          case (single :: Nil, Some(content)) => blobs.move(single, staging, MediaType.OctetStream).as(content)
          case _                              =>
            ContentIngest
              .verify(concatenated(partKeys), rules)(blobs.put(staging, MediaType.OctetStream, _))
              .map(_._2)
      ).value.liftE
      received <- (result match
        case Right(content) =>
          advance(
            staged,
            parts.all.last,
            from,
            StagedUploadState.Received(content),
            written = staging,
            ownedByUpload = true
          ) *> deleteFiles(partKeys).liftE *> Effects.pure(ReceivedUpload(staged.id, staged.fileName, content))
        case Left(refused: ArtworkError.FileRejected) =>
          uploads.transition(staged.id, from, StagedUploadState.Receiving(PartNumber.First)).void.liftE *>
            deleteFiles(partKeys).liftE *> Effects.fail(refused)
        case Left(other) => Effects.fail(other)
      ): EitherT[IO, ArtworkError, ReceivedUpload]
    yield received

  /** The objects under `keys` read back to back, each opened only when the previous one is done. */
  private def concatenated(keys: List[BlobKey]): ByteStream =
    fs2.Stream.emits(keys).flatMap { key =>
      fs2.Stream.eval(blobs.open(key).value).flatMap {
        case Right(Some(content)) => content.body
        case Right(None)          => BlobStorage.raise(BlobError.NotFound(key))
        case Left(error)          => BlobStorage.raise(error)
      }
    }

  override def purgeExpiredUploads: IO[Int] =
    for
      now     <- Effects.now
      expired <- uploads.expired(now)
      purged  <- expired.traverse { staged =>
        uploads
          .remove(staged.id)
          .flatMap(removed => deleteFiles(StagedUpload.allKeys(staged)).whenA(removed).as(removed))
      }
    yield purged.count(identity)

  // ── Claiming uploads ────────────────────────────────────────────────────────

  override def upload(cmd: UploadArtworkCmd): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now <- Effects.now.liftE
      sub <- claiming(cmd.artworkId, 1, cmd.file, cmd.uploadedBy, now) { file =>
        ArtworkSubmission
          .create(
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
      }(repo.save)
      _ <- eventBus.publish(ArtworkUploaded(sub.id, sub.owner, sub.componentKey, sub.latest.revisionNumber, now)).liftE
    yield sub.toView

  override def uploadRevision(cmd: UploadRevisionCmd): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    val cap = policy.revisionCap(cmd.uploader)
    for
      now <- Effects.now.liftE
      sub <- repo.findById(cmd.artworkId).someOrFail[ArtworkError](ArtworkError.NotFound(cmd.artworkId))
      // Refused before any upload is inspected or claimed.
      _   <- sub.checkRevisable(cap).liftE
      upd <- claiming(sub.id, sub.nextRevisionNumber, cmd.file, cmd.uploadedBy, now) { file =>
        sub.addRevision(file, cmd.extractedSpecs, cmd.requirement, now, cap)
      }(repo.save)
      _ <- eventBus.publish(ArtworkUploaded(upd.id, upd.owner, upd.componentKey, upd.latest.revisionNumber, now)).liftE
    yield upd.toView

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
  )(persist: A => IO[Unit]): EitherT[IO, ArtworkError, A] =
    for
      original      <- locate(file.original, UploadPurpose.Original, claimant, now)
      preview       <- file.preview.traverse(locate(_, UploadPurpose.Preview, claimant, now))
      originalClaim <- verified(original, artworkId, revision)
      previewClaim  <- preview.traverse(verified(_, artworkId, revision))
      result <- build(AssetFileMetadata(original.fileName, originalClaim.stored, previewClaim.map(_.stored))).liftE
      claims = originalClaim :: previewClaim.toList
      _ <- reserve(claims)
      _ <- cleaningUp(
        claims.traverse_(c => storage(blobs.move(c.source, c.target, c.content.format.mediaType))) *>
          persist(result).liftE
      )(release(claims))
      _ <- claims
        .traverse_(c => uploads.remove(c.upload.id) *> deleteFiles(StagedUpload.allKeys(c.upload)))
        .liftE
    yield result

  private def locate(
      id: UploadId,
      purpose: UploadPurpose,
      claimant: UploadOwner,
      now: Instant
  ): EitherT[IO, ArtworkError, StagedUpload] =
    for
      staged <- uploads.find(id).someOrFail[ArtworkError](ArtworkError.UploadNotFound(id))
      _      <- staged.checkClaim(claimant, purpose, now).liftE
    yield staged

  /** The upload's verified content and where its bytes are: recorded once a through-API upload was received;
    * established now for a direct upload. An upload another claim is reserving is reported as missing.
    */
  private def verified(
      staged: StagedUpload,
      artworkId: ArtworkId,
      revision: Int
  ): EitherT[IO, ArtworkError, Claim] =
    for
      target <- blobKey(fileKey(artworkId, revision, staged.id))
      held   <- (staged.state match
        case StagedUploadState.Received(content) => blobKey(StagedUpload.receivedKey(staged)).map(_ -> content)
        case StagedUploadState.Claiming(_)       => Effects.fail(ArtworkError.UploadNotFound(staged.id))
        case StagedUploadState.Receiving(_)      =>
          staged.transfer match
            case UploadTransfer.Direct        => verifyDirect(staged)
            case UploadTransfer.ThroughApi(_) => Effects.fail(ArtworkError.UploadNotReceived(staged.id))
      ): EitherT[IO, ArtworkError, (BlobKey, VerifiedContent)]
    yield Claim(staged, held._1, target, held._2)

  /** Verifies the bytes a client uploaded straight to `staging/<id>`. They are first moved to the quarantine key,
    * which no presigned request names, and verified there — so what is verified is exactly what gets promoted,
    * whatever the client sends to its URL afterwards. A refused file is deleted (the client may upload it again
    * until the upload expires); an accepted one is recorded as `Received`.
    */
  private def verifyDirect(staged: StagedUpload): EitherT[IO, ArtworkError, (BlobKey, VerifiedContent)] =
    for
      staging    <- blobKey(StagedUpload.stagingKey(staged.id))
      quarantine <- blobKey(StagedUpload.quarantineKey(staged.id))
      // Nothing to move: never uploaded, or moved by an earlier attempt that did not finish (then verified below).
      _ <- storage(
        blobs.move(staging, quarantine, MediaType.OctetStream).void.recover { case BlobError.NotFound(_) => () }
      )
      stored  <- storage(blobs.open(quarantine)).someOrFail[ArtworkError](ArtworkError.UploadNotReceived(staged.id))
      content <- storage(ContentIngest.inspect(stored.body, policy.contentRules(staged.purpose, staged.declaredSize)))
        .onAbort(deleteFiles(List(quarantine)))
      recorded <- uploads.transition(staged.id, staged.state, StagedUploadState.Received(content)).liftE
      _        <- Effects.failUnless(recorded)(ArtworkError.UploadNotFound(staged.id))
    yield quarantine -> content

  /** Reserves every claimed upload; if another claim got one first, releases the others and fails like a missing
    * upload.
    */
  private def reserve(claims: List[Claim]): EitherT[IO, ArtworkError, Unit] =
    claims.traverse(c => uploads.transition(c.upload.id, c.received, c.claiming).map(c -> _)).liftE.flatMap {
      reserved =>
        reserved.collectFirst { case (c, false) => c.upload.id } match
          case None       => Effects.unit
          case Some(lost) =>
            reserved
              .collect { case (c, true) => c }
              .traverse_(c => uploads.transition(c.upload.id, c.claiming, c.received))
              .liftE *> Effects.fail(ArtworkError.UploadNotFound(lost))
    }

  /** Undoes a failed claim (best effort): moves bytes already at their target back and releases the uploads. An
    * upload whose bytes cannot be moved back stays `Claiming` until it is purged.
    */
  private def release(claims: List[Claim]): IO[Unit] =
    claims.traverse_ { c =>
      blobs
        .stat(c.target)
        .flatMap(at => blobs.move(c.target, c.source, MediaType.OctetStream).void.whenA(at.isDefined))
        .value
        .attempt
        .flatMap {
          case Right(Right(_)) => uploads.transition(c.upload.id, c.claiming, c.received).void
          case other           => Log.warn(s"Releasing upload '${c.upload.id.value}' failed: $other")
        }
    }

  // ── Review workflow ─────────────────────────────────────────────────────────

  override def runPreflight(
      artworkId: ArtworkId,
      requirement: PreflightRequirement
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now <- Effects.now.liftE
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd = sub.withPreflight(requirement, now)
      _ <- repo.save(upd).liftE
    yield upd.toView

  override def approve(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      overrideWarningsOrFailures: Boolean
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now <- Effects.now.liftE
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- sub.approve(operatorId, overrideWarningsOrFailures, now).liftE
      _   <- repo.save(upd).liftE
      _   <- eventBus.publish(ArtworkApproved(upd.id, upd.owner, operatorId, now)).liftE
    yield upd.toView

  override def requestChanges(
      artworkId: ArtworkId,
      notes: NonEmptyString
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now <- Effects.now.liftE
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- sub.requestChanges(notes).liftE
      _   <- repo.save(upd).liftE
      _   <- eventBus.publish(ArtworkChangesRequested(upd.id, upd.owner, upd.componentKey, notes, now)).liftE
    yield upd.toView

  override def reject(
      artworkId: ArtworkId,
      operatorId: EmployeeId,
      reason: NonEmptyString
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now <- Effects.now.liftE
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd <- sub.reject(reason).liftE
      _   <- repo.save(upd).liftE
      _   <- eventBus.publish(ArtworkRejected(upd.id, upd.owner, upd.componentKey, operatorId, reason, now)).liftE
    yield upd.toView

  // ── Drafts ──────────────────────────────────────────────────────────────────

  override def reassignOwner(
      artworkId: ArtworkId,
      newOwner: ArtworkOwner
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      // Only drafts are claimable: an artwork already attached to an order line can never be moved elsewhere.
      _ <- Effects.failUnless(sub.owner.isDraft)(ArtworkError.NotADraft(artworkId, sub.owner))
      upd = sub.withOwner(newOwner)
      _ <- repo.save(upd).liftE
    yield upd.toView

  override def copyDraft(sourceId: ArtworkId, newId: ArtworkId): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      now    <- Effects.now.liftE
      source <- repo.findById(sourceId).someOrFail(ArtworkError.NotFound(sourceId))
      _      <- Effects.failUnless(source.owner.isDraft)(ArtworkError.NotADraft(sourceId, source.owner))
      rev = source.latest
      file <- copyFiles(rev.file, newId)
      copied = ArtworkSubmission(
        id = newId,
        owner = source.owner,
        componentKey = source.componentKey,
        versionIndex = source.versionIndex,
        status = source.status,
        revisions = NonEmptyChunk.single(rev.copy(revisionNumber = 1, file = file, uploadedAt = now)),
        source = source.source
      )
      _ <- cleaningUp(repo.save(copied).liftE)(deleteFiles(file.storedFiles.map(_.key)))
      _ <- eventBus.publish(ArtworkUploaded(copied.id, copied.owner, copied.componentKey, 1, now)).liftE
    yield copied.toView

  /** Server-side copies of `file`'s objects into `newId`'s folder (same file names). */
  private def copyFiles(file: AssetFileMetadata, newId: ArtworkId): EitherT[IO, ArtworkError, AssetFileMetadata] =
    def copyOne(stored: StoredFile): EitherT[IO, ArtworkError, StoredFile] =
      for
        to <- blobKey(BlobKey(s"artwork/${newId.value}").flatMap(_ / stored.key.fileName))
        _  <- storage(blobs.copy(stored.key, to))
      yield stored.copy(key = to)
    for
      original <- copyOne(file.original)
      preview  <- cleaningUp(file.preview.traverse(copyOne))(deleteFiles(List(original.key)))
    yield file.copy(original = original, preview = preview)

  override def deleteDraft(artworkId: ArtworkId): EitherT[IO, ArtworkError, Unit] =
    for
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      _   <- Effects.failUnless(sub.owner.isDraft)(ArtworkError.CannotDeleteNonDraft(artworkId, sub.owner))
      _   <- repo.delete(artworkId).liftE
      _   <- deleteFiles(sub.revisions.toList.flatMap(_.file.storedFiles.map(_.key))).liftE
    yield ()

  override def transferDrafts(from: Shopper, to: Shopper): IO[Int] =
    for
      drafts <- repo.findByOwner(ArtworkOwner.Draft(from))
      _      <- drafts.traverse_(d => repo.save(d.withOwner(ArtworkOwner.Draft(to))))
      _      <- uploads.transferOwner(UploadOwner.Shopper(from), UploadOwner.Shopper(to))
    yield drafts.size

  override def claimDesignAssetUpload(
      uploadId: UploadId,
      owner: UploadOwner,
      destinationKey: Sha256Digest => Either[BlobError.InvalidKey, BlobKey]
  ): EitherT[IO, ArtworkError, (NonEmptyString, StoredFile)] =
    for
      now    <- Effects.now.liftE
      staged <- locate(uploadId, UploadPurpose.DesignAsset, owner, now)
      held   <- (staged.state match
        case StagedUploadState.Received(content) => blobKey(StagedUpload.receivedKey(staged)).map(_ -> content)
        case StagedUploadState.Claiming(_)       => Effects.fail(ArtworkError.UploadNotFound(staged.id))
        case StagedUploadState.Receiving(_)      =>
          staged.transfer match
            case UploadTransfer.Direct        => verifyDirect(staged)
            case UploadTransfer.ThroughApi(_) => Effects.fail(ArtworkError.UploadNotReceived(staged.id))
      ): EitherT[IO, ArtworkError, (BlobKey, VerifiedContent)]
      (sourceKey, content) = held
      targetKey <- blobKey(destinationKey(content.sha256))
      claim = Claim(staged, sourceKey, targetKey, content)
      _       <- reserve(List(claim))
      existed <- cleaningUp(storage(blobs.stat(targetKey)))(
        uploads.transition(staged.id, claim.claiming, claim.received).void
      )
      _ <-
        if existed.isDefined then Effects.unit
        else
          cleaningUp(storage(blobs.move(sourceKey, targetKey, content.format.mediaType)))(
            release(List(claim))
          )
      _ <- (uploads.remove(staged.id) *> deleteFiles(StagedUpload.allKeys(staged))).liftE
    yield (staged.fileName, claim.stored)

  override def attachDesignSnapshot(
      artworkId: ArtworkId,
      snapshotId: DesignSnapshotId
  ): EitherT[IO, ArtworkError, ArtworkSubmissionView] =
    for
      sub <- repo.findById(artworkId).someOrFail(ArtworkError.NotFound(artworkId))
      upd = sub.withDesignSnapshot(snapshotId)
      _ <- repo.save(upd).liftE
    yield upd.toView

  override def getById(artworkId: ArtworkId): EitherT[IO, ArtworkError.NotFound, ArtworkSubmissionView] =
    repo.findById(artworkId).someOrFail(new ArtworkError.NotFound(artworkId)).map(_.toView)

  override def listByOwner(owner: ArtworkOwner): IO[List[ArtworkSubmissionView]] =
    repo.findByOwner(owner).map(_.map(_.toView))

  // ── Storage helpers ─────────────────────────────────────────────────────────

  /** Best effort: a missing file is not an error, and a failing delete only leaves an orphan behind. */
  private def deleteFiles(keys: List[BlobKey]): IO[Unit] =
    keys.traverse_(key => blobs.delete(key).ignore)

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

  private def blobKey(key: Either[BlobError.InvalidKey, BlobKey]): EitherT[IO, ArtworkError, BlobKey] =
    key.left.map(e => ArtworkError.StorageUnavailable(e.message)).liftE

  /** Rejected bytes are the client's fault; anything else the store's. */
  private def storage[A](effect: EitherT[IO, BlobError, A]): EitherT[IO, ArtworkError, A] =
    effect.leftMap {
      case BlobError.Rejected(reason) => ArtworkError.FileRejected(reason)
      case other                      => ArtworkError.StorageUnavailable(other.message)
    }

  /** Runs `effect`; when it fails (or panics) runs `cleanup` first and then fails the same way. */
  private def cleaningUp[A](effect: EitherT[IO, ArtworkError, A])(cleanup: => IO[Unit]): EitherT[IO, ArtworkError, A] =
    EitherT(effect.value.attempt.flatMap {
      case Right(Right(a)) => IO.pure(Right(a))
      case Right(Left(e))  => cleanup.as(Left(e))
      case Left(defect)    => cleanup *> IO.raiseError(defect)
    })
