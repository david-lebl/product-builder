package mpbuilder.artwork
package db

import core.*
import kyo.*
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

/** Row shapes & column codecs of the `artwork` schema (column names are the snake_case field names). */
private[artwork] object ArtworkRows:
  given SqlNaming = SqlNaming.SnakeCase

  given SqlSchema.Column[ColorSpace]         = SqlColumns.enumName("ColorSpace", ColorSpace.values)
  given SqlSchema.Column[PreflightCheckKind] = SqlColumns.enumName("PreflightCheckKind", PreflightCheckKind.values)
  given SqlSchema.Column[UploadPurpose]      = SqlColumns.enumName("UploadPurpose", UploadPurpose.values)
  given SqlSchema.Column[UploadId]           = SqlColumns.text("UploadId")(UploadId(_))(_.value)
  given SqlSchema.Column[PartNumber]         = SqlColumns.int("PartNumber")(PartNumber(_))(_.value)
  given SqlSchema.Column[BlobKey]            =
    SqlColumns.text("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  given SqlSchema.Column[FileFormat] =
    SqlColumns.text("FileFormat")(raw =>
      Validation.fromOptionWith(s"unknown file format '$raw'")(FileFormat.fromId(raw))
    )(_.id)
  given SqlSchema.Column[Sha256Digest] = SqlColumns.text("Sha256Digest")(Sha256Digest(_))(_.value)

  /** `BIGINT` byte count. */
  given SqlSchema.Column[ByteSize] =
    SqlSchema.of[ByteSize]((size, w) => SqlSchema.long.write(size.toBytes, w), r => ByteSize.fromBytes(r.long()))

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

import ArtworkRows.{given, *}

private[artwork] final class PostgresArtworkRepository(db: Database) extends ArtworkRepository:

  private def select(using Frame) =
    sql"""SELECT id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
                 approved_by, approved_at, source_kind, design_id, design_snapshot_id
          FROM artwork.submissions"""

  private def load(where: Sql.Fragment[Any])(using Frame): List[ArtworkSubmission] < Async =
    db.run {
      for
        subs <- (select ++ where).as[SubmissionRow].run
        ids = Chunk.from(subs.map(_.id.value))
        revs <- sql"""SELECT artwork_id, revision_number, file_name, original_key, original_format, original_size,
                             original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi, trim_width_mm, trim_height_mm, bleed_mm,
                             color_space, page_count, fonts_embedded, has_unflattened_transparency,
                             preflight_evaluated_at, uploaded_at
                      FROM artwork.revisions WHERE artwork_id = ANY($ids)
                      ORDER BY artwork_id, revision_number""".as[RevisionRow].run
        chks <- sql"""SELECT artwork_id, revision_number, kind, outcome, detail
                      FROM artwork.preflight_checks WHERE artwork_id = ANY($ids)
                      ORDER BY artwork_id, revision_number, position""".as[CheckRow].run
      yield
        val checksBy = chks.toList.groupMap(c => (c.artworkId, c.revisionNumber))(_.toResult)
        val revsBy   = revs.toList.groupMap(_.artworkId) { r =>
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
        subs.toList.map { s =>
          val revisions = NonEmptyChunk
            .fromIterableOption(revsBy.getOrElse(s.id, Nil))
            .getOrElse(throw new IllegalStateException(s"Artwork '${s.id.value}' has no revisions"))
          ArtworkSubmission(
            s.id,
            s.ownerValue,
            s.componentKey,
            s.versionIndex,
            s.statusValue,
            revisions,
            s.sourceValue
          )
        }
    }

  override def findById(id: ArtworkId): Option[ArtworkSubmission] < Async =
    load(sql" WHERE id = $id").map(_.headOption)

  override def findByOwner(owner: ArtworkOwner): List[ArtworkSubmission] < Async =
    val (kind, ref, line) = ownerColumns(owner)
    load(
      sql""" WHERE owner_kind = $kind AND owner_ref = $ref
               AND owner_line_index IS NOT DISTINCT FROM CAST($line AS INT)
             ORDER BY id"""
    )

  override def save(s: ArtworkSubmission): Unit < Async =
    val (kind, ref, line)           = ownerColumns(s.owner)
    val (status, note, by, at)      = statusColumns(s.status)
    val (srcKind, designId, snapId) = sourceColumns(s.source)
    db.tx {
      for
        _ <- sql"""INSERT INTO artwork.submissions
                     (id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
                      approved_by, approved_at, source_kind, design_id, design_snapshot_id)
                   VALUES (${s.id}, $kind, $ref, $line, ${s.componentKey}, ${s.versionIndex}, $status, $note, $by, $at,
                           $srcKind, $designId, $snapId)
                   ON CONFLICT (id) DO UPDATE SET
                     owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
                     owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
                     version_index = EXCLUDED.version_index, status = EXCLUDED.status,
                     status_note = EXCLUDED.status_note, approved_by = EXCLUDED.approved_by,
                     approved_at = EXCLUDED.approved_at, source_kind = EXCLUDED.source_kind,
                     design_id = EXCLUDED.design_id, design_snapshot_id = EXCLUDED.design_snapshot_id,
                     updated_at = now()""".execute
        // Revisions are immutable apart from a (re-)evaluated preflight report.
        _ <- Kyo.foreachDiscard(s.revisions.toList) { r =>
          val o  = r.file.original
          val p  = r.file.preview
          val sp = r.extractedSpecs
          sql"""INSERT INTO artwork.revisions
                       (artwork_id, revision_number, file_name, original_key, original_format, original_size,
                        original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi,
                        trim_width_mm, trim_height_mm, bleed_mm, color_space, page_count, fonts_embedded,
                        has_unflattened_transparency, preflight_evaluated_at, uploaded_at)
                     VALUES (${s.id}, ${r.revisionNumber}, ${r.file.fileName}, ${o.key}, ${o.format}, ${o.size},
                             ${o.sha256}, ${p.map(_.key)}, ${p.map(_.format)}, ${p.map(_.size)}, ${p.map(_.sha256)},
                             ${sp.resolutionDpi},
                             ${sp.trimSize.width}, ${sp.trimSize.height}, ${sp.bleed}, ${sp.colorSpace}, ${sp.pageCount},
                             ${sp.fontsEmbedded}, ${sp.hasUnflattenedTransparency}, ${r.preflight.map(_.evaluatedAt)},
                             ${r.uploadedAt})
                     ON CONFLICT (artwork_id, revision_number) DO UPDATE SET
                       preflight_evaluated_at = EXCLUDED.preflight_evaluated_at""".execute
        }
        _ <- sql"DELETE FROM artwork.preflight_checks WHERE artwork_id = ${s.id}".execute
        _ <- Kyo.foreachDiscard(s.revisions.toList) { r =>
          Kyo.foreachDiscard(r.preflight.toList.flatMap(_.checks).zipWithIndex) { (c, i) =>
            val (outcome, detail) = outcomeColumns(c.outcome)
            sql"""INSERT INTO artwork.preflight_checks (artwork_id, revision_number, position, kind, outcome, detail)
                       VALUES (${s.id}, ${r.revisionNumber}, $i, ${c.kind}, $outcome, $detail)""".execute
          }
        }
      yield ()
    }

  override def delete(id: ArtworkId): Unit < Async =
    db.tx(sql"DELETE FROM artwork.submissions WHERE id = $id".execute).unit

  def isEmpty: Boolean < Async =
    db.run(sql"SELECT count(*) FROM artwork.submissions".as[Long].run.map(_.head == 0L))

/** Staged uploads, relational. Rows are inserted once; state changes are single compare-and-set `UPDATE`s that
  * never touch the immutable columns, and `remove` is a single `DELETE … RETURNING` — so of two concurrent requests
  * only one wins, and a removed upload is never written back.
  */
private[artwork] final class PostgresStagedUploadRepository(db: Database) extends StagedUploadRepository:

  private def select(using Frame) =
    sql"""SELECT id, owner_kind, owner_ref, purpose, file_name, declared_size, part_size, state, next_part,
                 verified_format, verified_size, verified_sha256, created_at, expires_at
          FROM artwork.staged_uploads"""

  override def insert(u: StagedUpload): Unit < Async =
    val (ownerKind, ownerRef) = uploadOwnerColumns(u.owner)
    val (transfer, partSize)  = transferColumns(u.transfer)
    val st                    = stateColumns(u.state)
    db.tx {
      sql"""INSERT INTO artwork.staged_uploads
              (id, owner_kind, owner_ref, purpose, file_name, declared_size, transfer, part_size, state, next_part,
               verified_format, verified_size, verified_sha256, created_at, expires_at)
            VALUES (${u.id}, $ownerKind, $ownerRef, ${u.purpose}, ${u.fileName}, ${u.declaredSize}, $transfer, $partSize,
                    ${st.state}, ${st.nextPart}, ${st.format}, ${st.size}, ${st.sha256}, ${u.createdAt}, ${u.expiresAt})""".execute
    }.unit

  override def transition(id: UploadId, from: StagedUploadState, to: StagedUploadState): Boolean < Async =
    val (f, t) = (stateColumns(from), stateColumns(to))
    db.tx(
      sql"""UPDATE artwork.staged_uploads
            SET state = ${t.state}, next_part = ${t.nextPart},
                verified_format = ${t.format}, verified_size = ${t.size}, verified_sha256 = ${t.sha256}
            WHERE id = $id AND state = ${f.state}
              AND next_part IS NOT DISTINCT FROM ${f.nextPart}
              AND verified_format IS NOT DISTINCT FROM ${f.format}
              AND verified_size IS NOT DISTINCT FROM ${f.size}
              AND verified_sha256 IS NOT DISTINCT FROM ${f.sha256}
            RETURNING id""".as[UploadId].run
    ).map(_.nonEmpty)

  override def find(id: UploadId): Option[StagedUpload] < Async =
    db.run((select ++ sql" WHERE id = $id").as[StagedUploadRow].run).map(_.headOption.map(_.toDomain))

  override def remove(id: UploadId): Boolean < Async =
    db.tx(sql"DELETE FROM artwork.staged_uploads WHERE id = $id RETURNING id".as[UploadId].run).map(_.nonEmpty)

  override def expired(now: Instant): List[StagedUpload] < Async =
    db.run((select ++ sql" WHERE expires_at <= $now ORDER BY expires_at").as[StagedUploadRow].run)
      .map(_.toList.map(_.toDomain))

  override def countOpen(owner: UploadOwner, now: Instant): Int < Async =
    val (kind, ref) = uploadOwnerColumns(owner)
    db.run(
      sql"""SELECT count(*) FROM artwork.staged_uploads
            WHERE owner_kind = $kind AND owner_ref = $ref AND expires_at > $now""".as[Long].run
    ).map(_.headOption.fold(0)(_.toInt))

  override def transferOwner(from: UploadOwner, to: UploadOwner): Int < Async =
    val (fromKind, fromRef) = uploadOwnerColumns(from)
    val (toKind, toRef)     = uploadOwnerColumns(to)
    db.tx(
      sql"""UPDATE artwork.staged_uploads SET owner_kind = $toKind, owner_ref = $toRef
            WHERE owner_kind = $fromKind AND owner_ref = $fromRef
            RETURNING id""".as[UploadId].run
    ).map(_.size)

object ArtworkDb:
  val migrations: MigrationSet = MigrationSet("artwork", "V1__artwork.sql")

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

  private[artwork] def seedIfEmpty(db: Database, submissions: List[ArtworkSubmission]): Boolean < Async =
    val repo = new PostgresArtworkRepository(db)
    repo.isEmpty.map(empty => if empty then Kyo.foreachDiscard(submissions)(repo.save).andThen(true) else false)
