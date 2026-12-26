package mpbuilder.artwork
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.implicits.*

import java.time.Instant

/** Row shapes & column codecs of the `artwork` schema (column names are the snake_case field names). */
private[artwork] object ArtworkRows:

  val colorSpace: Codec[ColorSpace]                 = SqlColumns.enumName("ColorSpace", ColorSpace.values)
  val preflightCheckKind: Codec[PreflightCheckKind] =
    SqlColumns.enumName("PreflightCheckKind", PreflightCheckKind.values)
  val uploadPurpose: Codec[UploadPurpose] = SqlColumns.enumName("UploadPurpose", UploadPurpose.values)
  val uploadId: Codec[UploadId]           = SqlColumns.text("UploadId")(UploadId(_))(_.value)
  val partNumber: Codec[PartNumber]       = SqlColumns.int("PartNumber")(PartNumber(_))(_.value)
  val blobKey: Codec[BlobKey]             =
    SqlColumns.text("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  val fileFormat: Codec[FileFormat] =
    SqlColumns.text("FileFormat")(raw =>
      Validation.fromOptionWith(s"unknown file format '$raw'")(FileFormat.fromId(raw))
    )(_.id)
  val sha256Digest: Codec[Sha256Digest] = SqlColumns.text("Sha256Digest")(Sha256Digest(_))(_.value)

  /** `BIGINT` byte count. */
  val byteSize: Codec[ByteSize] =
    int8.imap(ByteSize.fromBytes)(_.toBytes)

  final case class SubmissionRow(
      id: ArtworkId,
      ownerKind: String,
      ownerRef: String,
      ownerLineIndex: Option[Int],
      componentKey: ComponentKey,
      versionIndex: Int,
      status: String,
      statusNote: Option[NonEmptyString],
      approvedBy: Option[EmployeeId],
      approvedAt: Option[Instant],
      sourceKind: String,
      designId: Option[DesignId],
      designSnapshotId: Option[DesignSnapshotId]
  ):
    def sourceValue: ArtworkSource = sourceKind match
      case "DesignStudio" => ArtworkSource.DesignStudio(designId.get, designSnapshotId)
      case _              => ArtworkSource.CustomerUpload
    def ownerValue: ArtworkOwner = (ownerKind, ownerLineIndex) match
      case ("OrderLineRef", Some(line)) =>
        ArtworkOwner.OrderLineRef(SqlColumns.decoded("OrderId", OrderId(ownerRef)), line)
      case ("Customer", _) =>
        ArtworkOwner.Draft(Shopper.Customer(SqlColumns.decoded("CustomerId", CustomerId(ownerRef))))
      case _ => ArtworkOwner.Draft(Shopper.Guest(SqlColumns.decoded("GuestId", GuestId(ownerRef))))

    def statusValue: ArtworkStatus = status match
      case "PreflightPassed"  => ArtworkStatus.PreflightPassed
      case "PreflightFailed"  => ArtworkStatus.PreflightFailed
      case "ChangesRequested" => ArtworkStatus.ChangesRequested(statusNote.get)
      case "OperatorApproved" => ArtworkStatus.OperatorApproved(approvedBy.get, approvedAt.get)
      case "Rejected"         => ArtworkStatus.Rejected(statusNote.get)
      case _                  => ArtworkStatus.Uploaded

  val submissionRowCodec: Codec[SubmissionRow] =
    (artworkId *: text *: text *: int4.opt *: componentKey *: int4 *: text *: nonEmptyString.opt *:
      employeeId.opt *: instant.opt *: text *: designId.opt *: designSnapshotId.opt).to[SubmissionRow]

  final case class RevisionRow(
      artworkId: ArtworkId,
      revisionNumber: Int,
      fileName: NonEmptyString,
      originalKey: BlobKey,
      originalFormat: FileFormat,
      originalSize: ByteSize,
      originalSha256: Sha256Digest,
      previewKey: Option[BlobKey],
      previewFormat: Option[FileFormat],
      previewSize: Option[ByteSize],
      previewSha256: Option[Sha256Digest],
      resolutionDpi: Int,
      trimWidthMm: PositiveMm,
      trimHeightMm: PositiveMm,
      bleedMm: NonNegativeMm,
      colorSpace: ColorSpace,
      pageCount: Int,
      fontsEmbedded: Boolean,
      hasUnflattenedTransparency: Boolean,
      preflightEvaluatedAt: Option[Instant],
      uploadedAt: Instant
  ):
    def fileValue: AssetFileMetadata =
      val preview =
        for
          key    <- previewKey
          format <- previewFormat
          size   <- previewSize
          sha    <- previewSha256
        yield StoredFile(key, format, size, sha)
      AssetFileMetadata(fileName, StoredFile(originalKey, originalFormat, originalSize, originalSha256), preview)

  val revisionRowCodec: Codec[RevisionRow] =
    (artworkId *: int4 *: nonEmptyString *: blobKey *: fileFormat *: byteSize *: sha256Digest *:
      blobKey.opt *: fileFormat.opt *: byteSize.opt *: sha256Digest.opt *:
      int4 *: positiveMm *: positiveMm *: nonNegativeMm *: colorSpace *: int4 *: bool *: bool *:
      instant.opt *: instant).to[RevisionRow]

  final case class CheckRow(
      artworkId: ArtworkId,
      revisionNumber: Int,
      kind: PreflightCheckKind,
      outcome: String,
      detail: Option[String]
  ):
    def toResult: PreflightCheckResult =
      val o = (outcome, detail) match
        case ("Warning", Some(d)) => CheckOutcome.Warning(d)
        case ("Failed", Some(d))  => CheckOutcome.Failed(d)
        case _                    => CheckOutcome.Passed
      PreflightCheckResult(kind, o)

  val checkRowCodec: Codec[CheckRow] =
    (artworkId *: int4 *: preflightCheckKind *: text *: text.opt).to[CheckRow]

  final case class StagedUploadRow(
      id: UploadId,
      ownerKind: String,
      ownerRef: String,
      purpose: UploadPurpose,
      fileName: NonEmptyString,
      declaredSize: ByteSize,
      /** `None` for a direct upload (the `transfer` column says so too; a `CHECK` keeps them in step). */
      partSize: Option[ByteSize],
      state: String,
      nextPart: Option[PartNumber],
      verifiedFormat: Option[FileFormat],
      verifiedSize: Option[ByteSize],
      verifiedSha256: Option[Sha256Digest],
      createdAt: Instant,
      expiresAt: Instant
  ):
    def toDomain: StagedUpload =
      val owner = ownerKind match
        case "Staff"    => UploadOwner.Staff(SqlColumns.decoded("EmployeeId", EmployeeId(ownerRef)))
        case "Customer" => UploadOwner.Shopper(Shopper.Customer(SqlColumns.decoded("CustomerId", CustomerId(ownerRef))))
        case _          => UploadOwner.Shopper(Shopper.Guest(SqlColumns.decoded("GuestId", GuestId(ownerRef))))
      val content =
        for
          format <- verifiedFormat
          size   <- verifiedSize
          sha    <- verifiedSha256
        yield VerifiedContent(format, size, sha)
      val current = (state, content) match
        case ("Received", Some(c)) => StagedUploadState.Received(c)
        case ("Claiming", Some(c)) => StagedUploadState.Claiming(c)
        case _                     => StagedUploadState.Receiving(nextPart.getOrElse(PartNumber.First))
      val transferValue = partSize.fold(UploadTransfer.Direct)(UploadTransfer.ThroughApi(_))
      StagedUpload(id, owner, purpose, fileName, declaredSize, transferValue, current, createdAt, expiresAt)

  val stagedUploadRowCodec: Codec[StagedUploadRow] =
    (uploadId *: text *: text *: uploadPurpose *: nonEmptyString *: byteSize *: byteSize.opt *:
      text *: partNumber.opt *: fileFormat.opt *: byteSize.opt *: sha256Digest.opt *:
      instant *: instant).to[StagedUploadRow]

  def uploadOwnerColumns(o: UploadOwner): (String, String) = o match
    case UploadOwner.Shopper(shopper) => (shopper.kind, shopper.ref)
    case UploadOwner.Staff(employee)  => ("Staff", employee.value)

  /** `state`, `next_part` and the `verified_*` columns. */
  final case class StateColumns(
      state: String,
      nextPart: Option[PartNumber],
      format: Option[FileFormat],
      size: Option[ByteSize],
      sha256: Option[Sha256Digest]
  )

  def stateColumns(s: StagedUploadState): StateColumns = s match
    case StagedUploadState.Receiving(next) => StateColumns("Receiving", Some(next), None, None, None)
    case StagedUploadState.Received(c) => StateColumns("Received", None, Some(c.format), Some(c.size), Some(c.sha256))
    case StagedUploadState.Claiming(c) => StateColumns("Claiming", None, Some(c.format), Some(c.size), Some(c.sha256))

  /** `transfer` and `part_size`. */
  def transferColumns(t: UploadTransfer): (String, Option[ByteSize]) = t match
    case UploadTransfer.ThroughApi(partSize) => ("ThroughApi", Some(partSize))
    case UploadTransfer.Direct               => ("Direct", None)

  def ownerColumns(o: ArtworkOwner): (String, String, Option[Int]) = o match
    case ArtworkOwner.Draft(shopper)           => (shopper.kind, shopper.ref, None)
    case ArtworkOwner.OrderLineRef(oid, index) => ("OrderLineRef", oid.value, Some(index))

  def statusColumns(s: ArtworkStatus): (String, Option[NonEmptyString], Option[EmployeeId], Option[Instant]) = s match
    case ArtworkStatus.ChangesRequested(notes)  => ("ChangesRequested", Some(notes), None, None)
    case ArtworkStatus.Rejected(reason)         => ("Rejected", Some(reason), None, None)
    case ArtworkStatus.OperatorApproved(by, at) => ("OperatorApproved", None, Some(by), Some(at))
    case other                                  => (other.toString, None, None, None)

  def sourceColumns(s: ArtworkSource): (String, Option[DesignId], Option[DesignSnapshotId]) = s match
    case ArtworkSource.CustomerUpload                 => ("CustomerUpload", None, None)
    case ArtworkSource.DesignStudio(designId, snapId) => ("DesignStudio", Some(designId), snapId)

  def outcomeColumns(o: CheckOutcome): (String, Option[String]) = o match
    case CheckOutcome.Passed     => ("Passed", None)
    case CheckOutcome.Warning(d) => ("Warning", Some(d))
    case CheckOutcome.Failed(d)  => ("Failed", Some(d))

import ArtworkRows.*

private[artwork] final class PostgresArtworkRepository(db: Database) extends ArtworkRepository:

  private val selectBase: AppliedFragment =
    sql"""SELECT id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
                 approved_by, approved_at, source_kind, design_id, design_snapshot_id
          FROM artwork.submissions"""(Void)

  private val selectRevisions: Query[List[String], RevisionRow] =
    sql"""SELECT artwork_id, revision_number, file_name, original_key, original_format, original_size,
                 original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi,
                 trim_width_mm, trim_height_mm, bleed_mm, color_space, page_count, fonts_embedded,
                 has_unflattened_transparency, preflight_evaluated_at, uploaded_at
          FROM artwork.revisions WHERE artwork_id = ANY(${SqlColumns.textList})
          ORDER BY artwork_id, revision_number""".query(revisionRowCodec)

  private val selectChecks: Query[List[String], CheckRow] =
    sql"""SELECT artwork_id, revision_number, kind, outcome, detail
          FROM artwork.preflight_checks WHERE artwork_id = ANY(${SqlColumns.textList})
          ORDER BY artwork_id, revision_number, position""".query(checkRowCodec)

  private val upsertSubmission: Command[SubmissionRow] =
    sql"""INSERT INTO artwork.submissions
            (id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
             approved_by, approved_at, source_kind, design_id, design_snapshot_id)
          VALUES ($submissionRowCodec)
          ON CONFLICT (id) DO UPDATE SET
            owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
            owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
            version_index = EXCLUDED.version_index, status = EXCLUDED.status,
            status_note = EXCLUDED.status_note, approved_by = EXCLUDED.approved_by,
            approved_at = EXCLUDED.approved_at, source_kind = EXCLUDED.source_kind,
            design_id = EXCLUDED.design_id, design_snapshot_id = EXCLUDED.design_snapshot_id,
            updated_at = now()""".command

  private val upsertRevision: Command[RevisionRow] =
    sql"""INSERT INTO artwork.revisions
            (artwork_id, revision_number, file_name, original_key, original_format, original_size,
             original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi,
             trim_width_mm, trim_height_mm, bleed_mm, color_space, page_count, fonts_embedded,
             has_unflattened_transparency, preflight_evaluated_at, uploaded_at)
          VALUES ($revisionRowCodec)
          ON CONFLICT (artwork_id, revision_number) DO UPDATE SET
            preflight_evaluated_at = EXCLUDED.preflight_evaluated_at""".command

  private val deleteChecks: Command[ArtworkId] =
    sql"DELETE FROM artwork.preflight_checks WHERE artwork_id = $artworkId".command

  private val insertCheck: Command[(ArtworkId, Int, Int, PreflightCheckKind, String, Option[String])] =
    sql"""INSERT INTO artwork.preflight_checks (artwork_id, revision_number, position, kind, outcome, detail)
          VALUES ($artworkId, $int4, $int4, $preflightCheckKind, $text, ${text.opt})""".command

  private val deleteSubmission: Command[ArtworkId] =
    sql"DELETE FROM artwork.submissions WHERE id = $artworkId".command

  private val countSubmissions: Query[Void, Long] =
    sql"SELECT count(*) FROM artwork.submissions".query(int8)

  private def load(where: AppliedFragment): IO[List[ArtworkSubmission]] =
    val af = selectBase |+| where
    db.run { s =>
      for
        subs <- s.execute(af.fragment.query(submissionRowCodec))(af.argument)
        ids = subs.map(_.id.value)
        revs <- if ids.isEmpty then IO.pure(Nil) else s.execute(selectRevisions)(ids)
        chks <- if ids.isEmpty then IO.pure(Nil) else s.execute(selectChecks)(ids)
      yield
        val checksBy = chks.groupMap(c => (c.artworkId, c.revisionNumber))(_.toResult)
        val revsBy   = revs.groupMap(_.artworkId) { r =>
          ArtworkRevision(
            revisionNumber = r.revisionNumber,
            file = r.fileValue,
            extractedSpecs = ExtractedFileSpecs(
              r.resolutionDpi,
              Dimension2D(r.trimWidthMm, r.trimHeightMm),
              r.bleedMm,
              r.colorSpace,
              r.pageCount,
              r.fontsEmbedded,
              r.hasUnflattenedTransparency
            ),
            preflight = r.preflightEvaluatedAt.map { at =>
              PreflightReport(checksBy.getOrElse((r.artworkId, r.revisionNumber), Nil), at)
            },
            uploadedAt = r.uploadedAt
          )
        }
        subs.map { sub =>
          val revisions = NonEmptyChunk
            .fromIterableOption(revsBy.getOrElse(sub.id, Nil))
            .getOrElse(throw new IllegalStateException(s"Artwork '${sub.id.value}' has no revisions"))
          ArtworkSubmission(
            sub.id,
            sub.ownerValue,
            sub.componentKey,
            sub.versionIndex,
            sub.statusValue,
            revisions,
            sub.sourceValue
          )
        }
    }

  override def findById(id: ArtworkId): IO[Option[ArtworkSubmission]] =
    load(sql" WHERE id = $artworkId"(id)).map(_.headOption)

  override def findByOwner(owner: ArtworkOwner): IO[List[ArtworkSubmission]] =
    val (kind, ref, line) = ownerColumns(owner)
    load(
      sql""" WHERE owner_kind = $text AND owner_ref = $text
               AND owner_line_index IS NOT DISTINCT FROM ${int4.opt}
             ORDER BY id"""((kind, ref, line))
    )

  override def save(sub: ArtworkSubmission): IO[Unit] =
    val (kind, ref, line)           = ownerColumns(sub.owner)
    val (status, note, by, at)      = statusColumns(sub.status)
    val (srcKind, designId, snapId) = sourceColumns(sub.source)
    val subRow                      = SubmissionRow(
      sub.id,
      kind,
      ref,
      line,
      sub.componentKey,
      sub.versionIndex,
      status,
      note,
      by,
      at,
      srcKind,
      designId,
      snapId
    )
    db.tx { s =>
      for
        _ <- s.execute(upsertSubmission)(subRow)
        // Revisions are immutable apart from a (re-)evaluated preflight report.
        _ <- sub.revisions.toList.traverse_ { r =>
          val o  = r.file.original
          val p  = r.file.preview
          val sp = r.extractedSpecs
          s.execute(upsertRevision)(
            RevisionRow(
              sub.id,
              r.revisionNumber,
              r.file.fileName,
              o.key,
              o.format,
              o.size,
              o.sha256,
              p.map(_.key),
              p.map(_.format),
              p.map(_.size),
              p.map(_.sha256),
              sp.resolutionDpi,
              sp.trimSize.width,
              sp.trimSize.height,
              sp.bleed,
              sp.colorSpace,
              sp.pageCount,
              sp.fontsEmbedded,
              sp.hasUnflattenedTransparency,
              r.preflight.map(_.evaluatedAt),
              r.uploadedAt
            )
          )
        }
        _ <- s.execute(deleteChecks)(sub.id)
        _ <- sub.revisions.toList.traverse_ { r =>
          r.preflight.toList.flatMap(_.checks).zipWithIndex.traverse_ { (c, i) =>
            val (outcome, detail) = outcomeColumns(c.outcome)
            s.execute(insertCheck)((sub.id, r.revisionNumber, i, c.kind, outcome, detail))
          }
        }
      yield ()
    }

  override def delete(id: ArtworkId): IO[Unit] =
    db.tx(_.execute(deleteSubmission)(id)).void

  def isEmpty: IO[Boolean] =
    db.run(_.unique(countSubmissions)).map(_ == 0L)

/** Staged uploads, relational. Rows are inserted once; state changes are single compare-and-set `UPDATE`s that
  * never touch the immutable columns, and `remove` is a single `DELETE … RETURNING` — so of two concurrent requests
  * only one wins, and a removed upload is never written back.
  */
private[artwork] final class PostgresStagedUploadRepository(db: Database) extends StagedUploadRepository:

  private val insertCmd =
    sql"""INSERT INTO artwork.staged_uploads
            (id, owner_kind, owner_ref, purpose, file_name, declared_size, transfer, part_size, state, next_part,
             verified_format, verified_size, verified_sha256, created_at, expires_at)
          VALUES ($uploadId, $text, $text, $uploadPurpose, $nonEmptyString, $byteSize, $text, ${byteSize.opt},
                  $text, ${partNumber.opt}, ${fileFormat.opt}, ${byteSize.opt}, ${sha256Digest.opt},
                  $instant, $instant)""".command

  private val transitionQuery =
    sql"""UPDATE artwork.staged_uploads
          SET state = $text, next_part = ${partNumber.opt},
              verified_format = ${fileFormat.opt}, verified_size = ${byteSize.opt}, verified_sha256 = ${sha256Digest.opt}
          WHERE id = $uploadId AND state = $text
            AND next_part IS NOT DISTINCT FROM ${partNumber.opt}
            AND verified_format IS NOT DISTINCT FROM ${fileFormat.opt}
            AND verified_size IS NOT DISTINCT FROM ${byteSize.opt}
            AND verified_sha256 IS NOT DISTINCT FROM ${sha256Digest.opt}
          RETURNING id""".query(uploadId)

  private val findByIdQuery: Query[UploadId, StagedUploadRow] =
    sql"""SELECT id, owner_kind, owner_ref, purpose, file_name, declared_size, part_size, state, next_part,
                 verified_format, verified_size, verified_sha256, created_at, expires_at
          FROM artwork.staged_uploads
          WHERE id = $uploadId""".query(stagedUploadRowCodec)

  private val removeQuery: Query[UploadId, UploadId] =
    sql"DELETE FROM artwork.staged_uploads WHERE id = $uploadId RETURNING id".query(uploadId)

  private val expiredQuery: Query[Instant, StagedUploadRow] =
    sql"""SELECT id, owner_kind, owner_ref, purpose, file_name, declared_size, part_size, state, next_part,
                 verified_format, verified_size, verified_sha256, created_at, expires_at
          FROM artwork.staged_uploads
          WHERE expires_at <= $instant ORDER BY expires_at""".query(stagedUploadRowCodec)

  private val countOpenQuery: Query[(String, String, Instant), Long] =
    sql"""SELECT count(*) FROM artwork.staged_uploads
          WHERE owner_kind = $text AND owner_ref = $text AND expires_at > $instant""".query(int8)

  private val transferOwnerQuery: Query[(String, String, String, String), UploadId] =
    sql"""UPDATE artwork.staged_uploads SET owner_kind = $text, owner_ref = $text
          WHERE owner_kind = $text AND owner_ref = $text
          RETURNING id""".query(uploadId)

  override def insert(u: StagedUpload): IO[Unit] =
    val (ownerKind, ownerRef) = uploadOwnerColumns(u.owner)
    val (transfer, partSize)  = transferColumns(u.transfer)
    val st                    = stateColumns(u.state)
    db.tx { s =>
      s.execute(insertCmd)(
        (
          u.id,
          ownerKind,
          ownerRef,
          u.purpose,
          u.fileName,
          u.declaredSize,
          transfer,
          partSize,
          st.state,
          st.nextPart,
          st.format,
          st.size,
          st.sha256,
          u.createdAt,
          u.expiresAt
        )
      )
    }.void

  override def transition(id: UploadId, from: StagedUploadState, to: StagedUploadState): IO[Boolean] =
    val (f, t) = (stateColumns(from), stateColumns(to))
    db.tx { s =>
      s.execute(transitionQuery)(
        (t.state, t.nextPart, t.format, t.size, t.sha256, id, f.state, f.nextPart, f.format, f.size, f.sha256)
      )
    }.map(_.nonEmpty)

  override def find(id: UploadId): IO[Option[StagedUpload]] =
    db.run(_.option(findByIdQuery)(id)).map(_.map(_.toDomain))

  override def remove(id: UploadId): IO[Boolean] =
    db.tx(_.execute(removeQuery)(id)).map(_.nonEmpty)

  override def expired(now: Instant): IO[List[StagedUpload]] =
    db.run(_.execute(expiredQuery)(now)).map(_.map(_.toDomain))

  override def countOpen(owner: UploadOwner, now: Instant): IO[Int] =
    val (kind, ref) = uploadOwnerColumns(owner)
    db.run(_.unique(countOpenQuery)((kind, ref, now))).map(_.toInt)

  override def transferOwner(from: UploadOwner, to: UploadOwner): IO[Int] =
    val (fromKind, fromRef) = uploadOwnerColumns(from)
    val (toKind, toRef)     = uploadOwnerColumns(to)
    db.tx(_.execute(transferOwnerQuery)((toKind, toRef, fromKind, fromRef))).map(_.size)

object ArtworkDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("artwork", EmbeddedMigrations.scripts, "V1__artwork.sql")

  private[artwork] def repository(db: Database): ArtworkRepository = new PostgresArtworkRepository(db)

  private[artwork] def stagedUploads(db: Database): StagedUploadRepository = new PostgresStagedUploadRepository(db)

  /** `ArtworkService` backed by PostgreSQL; `directUploads` when the blob store lets clients upload straight to it. */
  def service(
      db: Database,
      eventBus: EventBus,
      blobs: BlobStorage,
      policy: ArtworkStoragePolicy,
      directUploads: Option[DirectUploads]
  ): ArtworkService =
    ArtworkServiceLive.make(repository(db), stagedUploads(db), eventBus, blobs, policy, directUploads)

  private[artwork] def seedIfEmpty(db: Database, submissions: List[ArtworkSubmission]): IO[Boolean] =
    val repo = new PostgresArtworkRepository(db)
    repo.isEmpty.flatMap(empty =>
      if empty then submissions.traverse_(repo.save).flatMap(_ => IO.pure(true)) else IO.pure(false)
    )
