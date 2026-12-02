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
  ):
    def ownerValue: ArtworkOwner = (ownerKind, ownerLineIndex) match
      case ("OrderLineRef", Some(line)) => ArtworkOwner.OrderLineRef(SqlColumns.decoded("OrderId", OrderId(ownerRef)), line)
      case (kind, None)                 => ArtworkOwner.Draft(SqlColumns.decoded("Shopper", Shopper.fromStorage(kind, ownerRef)))
      case (kind, Some(line))           => throw new IllegalStateException(s"Invalid owner row ($kind, $ownerRef, $line)")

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
      mimeType: NonEmptyString,
      sizeBytes: Long,
      storageKey: NonEmptyString,
      checksumSha256: Option[NonEmptyString],
      downloadUrl: Option[NonEmptyString],
      previewUrl: Option[NonEmptyString],
      resolutionDpi: Int,
      trimWidthMm: PositiveMm,
      trimHeightMm: PositiveMm,
      bleedMm: NonNegativeMm,
      colorSpace: ColorSpace,
      pageCount: Int,
      fontsEmbedded: Boolean,
      hasUnflattenedTransparency: Boolean,
      preflightEvaluatedAt: Option[Instant],
      uploadedAt: Instant,
  )

  final case class CheckRow(
      artworkId: ArtworkId,
      revisionNumber: Int,
      kind: PreflightCheckKind,
      outcome: String,
      detail: Option[String],
  ):
    def toResult: PreflightCheckResult =
      val o = (outcome, detail) match
        case ("Warning", Some(d)) => CheckOutcome.Warning(d)
        case ("Failed", Some(d))  => CheckOutcome.Failed(d)
        case _                    => CheckOutcome.Passed
      PreflightCheckResult(kind, o)

  def ownerColumns(o: ArtworkOwner): (String, String, Option[Int]) = o match
    case ArtworkOwner.Draft(shopper)           => (shopper.storageKind, shopper.storageRef, None)
    case ArtworkOwner.OrderLineRef(oid, index) => ("OrderLineRef", oid.value, Some(index))

  def statusColumns(s: ArtworkStatus): (String, Option[NonEmptyString], Option[EmployeeId], Option[Instant]) = s match
    case ArtworkStatus.ChangesRequested(notes)    => ("ChangesRequested", Some(notes), None, None)
    case ArtworkStatus.Rejected(reason)           => ("Rejected", Some(reason), None, None)
    case ArtworkStatus.OperatorApproved(by, at)   => ("OperatorApproved", None, Some(by), Some(at))
    case other                                    => (other.toString, None, None, None)

  def outcomeColumns(o: CheckOutcome): (String, Option[String]) = o match
    case CheckOutcome.Passed    => ("Passed", None)
    case CheckOutcome.Warning(d) => ("Warning", Some(d))
    case CheckOutcome.Failed(d)  => ("Failed", Some(d))

import ArtworkRows.{given, *}

private[artwork] final class PostgresArtworkRepository(db: Database) extends ArtworkRepository:

  private def select(using Frame) =
    sql"""SELECT id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
                 approved_by, approved_at
          FROM artwork.submissions"""

  private def load(where: Sql.Fragment[Any])(using Frame): List[ArtworkSubmission] < Async =
    db.run {
      for
        subs <- (select ++ where).as[SubmissionRow].run
        ids   = Chunk.from(subs.map(_.id.value))
        revs <- sql"""SELECT artwork_id, revision_number, file_name, mime_type, size_bytes, storage_key, checksum_sha256,
                             download_url, preview_url, resolution_dpi, trim_width_mm, trim_height_mm, bleed_mm,
                             color_space, page_count, fonts_embedded, has_unflattened_transparency,
                             preflight_evaluated_at, uploaded_at
                      FROM artwork.revisions WHERE artwork_id = ANY($ids)
                      ORDER BY artwork_id, revision_number""".as[RevisionRow].run
        chks <- sql"""SELECT artwork_id, revision_number, kind, outcome, detail
                      FROM artwork.preflight_checks WHERE artwork_id = ANY($ids)
                      ORDER BY artwork_id, revision_number, position""".as[CheckRow].run
      yield
        val checksBy = chks.toList.groupMap(c => (c.artworkId, c.revisionNumber))(_.toResult)
        val revsBy = revs.toList.groupMap(_.artworkId) { r =>
          ArtworkRevision(
            revisionNumber = r.revisionNumber,
            file = AssetFileMetadata(
              r.fileName, r.mimeType, r.sizeBytes, r.storageKey, r.checksumSha256, r.downloadUrl, r.previewUrl,
            ),
            extractedSpecs = ExtractedFileSpecs(
              r.resolutionDpi,
              Dimension2D(r.trimWidthMm, r.trimHeightMm),
              r.bleedMm,
              r.colorSpace,
              r.pageCount,
              r.fontsEmbedded,
              r.hasUnflattenedTransparency,
            ),
            preflight = r.preflightEvaluatedAt.map { at =>
              PreflightReport(checksBy.getOrElse((r.artworkId, r.revisionNumber), Nil), at)
            },
            uploadedAt = r.uploadedAt,
          )
        }
        subs.toList.map { s =>
          val revisions = NonEmptyChunk
            .fromIterableOption(revsBy.getOrElse(s.id, Nil))
            .getOrElse(throw new IllegalStateException(s"Artwork '${s.id.value}' has no revisions"))
          ArtworkSubmission(s.id, s.ownerValue, s.componentKey, s.versionIndex, s.statusValue, revisions)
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
    val (kind, ref, line)          = ownerColumns(s.owner)
    val (status, note, by, at)     = statusColumns(s.status)
    db.tx {
      for
        _ <- sql"""INSERT INTO artwork.submissions
                     (id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
                      approved_by, approved_at)
                   VALUES (${s.id}, $kind, $ref, $line, ${s.componentKey}, ${s.versionIndex}, $status, $note, $by, $at)
                   ON CONFLICT (id) DO UPDATE SET
                     owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
                     owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
                     version_index = EXCLUDED.version_index, status = EXCLUDED.status,
                     status_note = EXCLUDED.status_note, approved_by = EXCLUDED.approved_by,
                     approved_at = EXCLUDED.approved_at, updated_at = now()""".execute
        // Revisions are immutable apart from a (re-)evaluated preflight report.
        _ <- Kyo.foreachDiscard(s.revisions.toList) { r =>
               val f  = r.file
               val sp = r.extractedSpecs
               sql"""INSERT INTO artwork.revisions
                       (artwork_id, revision_number, file_name, mime_type, size_bytes, storage_key, checksum_sha256,
                        download_url, preview_url, resolution_dpi, trim_width_mm, trim_height_mm, bleed_mm, color_space,
                        page_count, fonts_embedded, has_unflattened_transparency, preflight_evaluated_at, uploaded_at)
                     VALUES (${s.id}, ${r.revisionNumber}, ${f.fileName}, ${f.mimeType}, ${f.sizeBytes}, ${f.storageKey},
                             ${f.checksumSha256}, ${f.downloadUrl}, ${f.previewUrl}, ${sp.resolutionDpi},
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

  override def reassignDraftOwner(from: Shopper, to: Shopper): Int < Async =
    db.tx(
      sql"""UPDATE artwork.submissions
            SET owner_kind = ${to.storageKind}, owner_ref = ${to.storageRef}, updated_at = now()
            WHERE owner_kind = ${from.storageKind} AND owner_ref = ${from.storageRef} AND owner_line_index IS NULL""".execute
        .map(_.toInt)
    )

  def isEmpty: Boolean < Async =
    db.run(sql"SELECT count(*) FROM artwork.submissions".as[Long].run.map(_.head == 0L))

object ArtworkDb:
  val migrations: MigrationSet = MigrationSet("artwork", "V1__artwork.sql")

  private[artwork] def repository(db: Database): ArtworkRepository = new PostgresArtworkRepository(db)

  /** `ArtworkService` backed by PostgreSQL. */
  def service(
      db: Database,
      blobs: BlobStorage,
      eventBus: EventBus,
      policy: ArtworkStoragePolicy = ArtworkStoragePolicy.default,
  ): ArtworkService =
    ArtworkServiceLive.make(repository(db), blobs, eventBus, policy)

  private[artwork] def seedIfEmpty(db: Database, submissions: List[ArtworkSubmission]): Boolean < Async =
    val repo = new PostgresArtworkRepository(db)
    repo.isEmpty.map(empty => if empty then Kyo.foreachDiscard(submissions)(repo.save).andThen(true) else false)
