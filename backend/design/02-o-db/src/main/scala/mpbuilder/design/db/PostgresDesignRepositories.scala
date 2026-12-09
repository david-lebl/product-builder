package mpbuilder.design
package db

import core.*
import kyo.*
import mpbuilder.json.DesignCodecs.given
import mpbuilder.platform.db.{Database, MigrationSet, SqlColumns}
import mpbuilder.platform.db.SharedColumns.given
import mpbuilder.shared.*

import java.time.Instant

private[design] object DesignRows:
  given SqlNaming = SqlNaming.SnakeCase

  given SqlSchema.Column[AssetId]             = SqlColumns.text("AssetId")(AssetId(_))(_.value)
  given SqlSchema.Column[ProductionProfileId] = SqlColumns.text("ProductionProfileId")(ProductionProfileId(_))(_.value)
  given SqlSchema.Column[ProductionOutputId]  = SqlColumns.text("ProductionOutputId")(ProductionOutputId(_))(_.value)
  given SqlSchema.Column[RipProvider]         = SqlColumns.enumName("RipProvider", RipProvider.values)
  given SqlSchema.Column[OutputPackaging]     = SqlColumns.enumName("OutputPackaging", OutputPackaging.values)
  given SqlSchema.Column[ProductionFileRole]  = SqlColumns.enumName("ProductionFileRole", ProductionFileRole.values)
  given SqlSchema.Column[BlobKey]             =
    SqlColumns.text("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  given SqlSchema.Column[FileFormat] =
    SqlColumns.text("FileFormat")(raw =>
      Validation.fromOptionWith(s"unknown file format '$raw'")(FileFormat.fromId(raw))
    )(_.id)
  given SqlSchema.Column[Sha256Digest] = SqlColumns.text("Sha256Digest")(Sha256Digest(_))(_.value)
  given SqlSchema.Column[ByteSize]     =
    SqlSchema.of[ByteSize]((size, w) => SqlSchema.long.write(size.toBytes, w), r => ByteSize.fromBytes(r.long()))
  given SqlSchema.Column[DesignDocument] = Sql.jsonColumn

  def decodeShopper(kind: String, ref: String): Shopper = kind match
    case "Customer" => Shopper.Customer(SqlColumns.decoded("CustomerId", CustomerId(ref)))
    case _          => Shopper.Guest(SqlColumns.decoded("GuestId", GuestId(ref)))

  final case class ProjectRow(
      id: DesignId,
      name: String,
      ownerKind: String,
      ownerRef: String,
      status: String,
      submittedArtworkId: Option[ArtworkId],
      submittedAt: Option[Instant],
      revision: Long,
      document: DesignDocument,
      createdAt: Instant,
      updatedAt: Instant
  ):
    def toDomain: DesignProject =
      val st = status match
        case "Submitted" => DesignStatus.Submitted(submittedArtworkId.get, submittedAt.get)
        case "Archived"  => DesignStatus.Archived
        case _           => DesignStatus.Draft
      DesignProject(id, name, decodeShopper(ownerKind, ownerRef), document, revision, st, createdAt, updatedAt)

  def statusColumns(s: DesignStatus): (String, Option[ArtworkId], Option[Instant]) = s match
    case DesignStatus.Draft                => ("Draft", None, None)
    case DesignStatus.Submitted(artId, at) => ("Submitted", Some(artId), Some(at))
    case DesignStatus.Archived             => ("Archived", None, None)

  final case class AssetRow(
      id: AssetId,
      sha256: Sha256Digest,
      storageKey: BlobKey,
      fileName: NonEmptyString,
      format: FileFormat,
      pixelWidth: Int,
      pixelHeight: Int,
      sizeBytes: ByteSize,
      createdAt: Instant
  ):
    def toDomain: DesignAssetRecord =
      DesignAssetRecord(id, sha256, storageKey, fileName, format, pixelWidth, pixelHeight, sizeBytes, createdAt)

  final case class SnapshotRow(
      id: DesignSnapshotId,
      designId: DesignId,
      sourceRevision: Long,
      name: String,
      document: DesignDocument,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      artworkId: ArtworkId,
      createdAt: Instant
  ):
    def toDomain: DesignSnapshot =
      DesignSnapshot(
        id,
        designId,
        sourceRevision,
        name,
        document,
        orderId,
        lineIndex,
        componentKey,
        artworkId,
        createdAt
      )

  final case class OutputRow(
      id: ProductionOutputId,
      snapshotId: DesignSnapshotId,
      orderId: OrderId,
      lineIndex: Int,
      componentKey: ComponentKey,
      artworkId: ArtworkId,
      profileId: ProductionProfileId,
      profileName: String,
      ripProvider: RipProvider,
      packaging: OutputPackaging,
      includeWhiteUnderprint: Boolean,
      status: String,
      failureReason: Option[String],
      requestedBy: Option[EmployeeId],
      createdAt: Instant,
      completedAt: Option[Instant]
  ):
    def statusValue: ProductionOutputStatus = status match
      case "Generating" => ProductionOutputStatus.Generating
      case "Ready"      => ProductionOutputStatus.Ready
      case "Failed"     => ProductionOutputStatus.Failed(failureReason.getOrElse("Unknown error"))
      case _            => ProductionOutputStatus.Queued

    def toDomain(files: List[ProductionFile]): ProductionOutput =
      ProductionOutput(
        id = id,
        snapshotId = snapshotId,
        orderId = orderId,
        lineIndex = lineIndex,
        componentKey = componentKey,
        artworkId = artworkId,
        profileId = profileId,
        profileName = profileName,
        ripProvider = ripProvider,
        packaging = packaging,
        status = statusValue,
        files = files,
        requestedBy = requestedBy,
        createdAt = createdAt,
        completedAt = completedAt,
        includeWhiteUnderprint = includeWhiteUnderprint
      )

  def outputStatusColumns(s: ProductionOutputStatus): (String, Option[String]) = s match
    case ProductionOutputStatus.Queued         => ("Queued", None)
    case ProductionOutputStatus.Generating     => ("Generating", None)
    case ProductionOutputStatus.Ready          => ("Ready", None)
    case ProductionOutputStatus.Failed(reason) => ("Failed", Some(reason))

  final case class OutputFileRow(
      outputId: ProductionOutputId,
      role: ProductionFileRole,
      fileName: NonEmptyString,
      blobKey: BlobKey,
      format: FileFormat,
      sizeBytes: ByteSize,
      sha256: Sha256Digest
  ):
    def toDomain: ProductionFile = ProductionFile(role, fileName, blobKey, format, sizeBytes, sha256)

import DesignRows.{given, *}

private[design] final class PostgresDesignRepository(db: Database) extends DesignRepository:

  private def select(using Frame) =
    sql"""SELECT id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
                 document, created_at, updated_at
          FROM design.projects"""

  override def findById(id: DesignId): Option[DesignProject] < Async =
    db.run((select ++ sql" WHERE id = $id").as[ProjectRow].run).map(_.headOption.map(_.toDomain))

  override def findByOwner(owner: Shopper): List[DesignProject] < Async =
    db.run(
      (select ++ sql" WHERE owner_kind = ${owner.kind} AND owner_ref = ${owner.ref} ORDER BY updated_at DESC")
        .as[ProjectRow]
        .run
    ).map(_.toList.map(_.toDomain))

  override def save(p: DesignProject): Unit < Async =
    val (status, artId, subAt) = statusColumns(p.status)
    db.tx {
      sql"""INSERT INTO design.projects
              (id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
               document, created_at, updated_at)
            VALUES (${p.id}, ${p.name}, ${p.owner.kind}, ${p.owner.ref}, $status, $artId, $subAt, ${p.revision},
                    ${p.document}, ${p.createdAt}, ${p.updatedAt})
            ON CONFLICT (id) DO UPDATE SET
              name = EXCLUDED.name,
              owner_kind = EXCLUDED.owner_kind,
              owner_ref = EXCLUDED.owner_ref,
              status = EXCLUDED.status,
              submitted_artwork_id = EXCLUDED.submitted_artwork_id,
              submitted_at = EXCLUDED.submitted_at,
              revision = EXCLUDED.revision,
              document = EXCLUDED.document,
              updated_at = EXCLUDED.updated_at""".execute
    }.unit

  override def delete(id: DesignId): Unit < Async =
    db.tx(sql"DELETE FROM design.projects WHERE id = $id".execute).unit

private[design] final class PostgresDesignAssetRepository(db: Database) extends DesignAssetRepository:

  override def save(asset: DesignAssetRecord, owner: Shopper): Unit < Async =
    db.tx {
      for
        _ <- sql"""INSERT INTO design.assets
                     (id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at)
                   VALUES (${asset.id}, ${asset.sha256}, ${asset.storageKey}, ${asset.fileName}, ${asset.format},
                           ${asset.pixelWidth}, ${asset.pixelHeight}, ${asset.size}, ${asset.createdAt})
                   ON CONFLICT (id) DO NOTHING""".execute
        _ <- sql"""INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
                   VALUES (${owner.kind}, ${owner.ref}, ${asset.id})
                   ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING""".execute
      yield ()
    }

  override def findOwnedById(owner: Shopper, id: AssetId): Option[DesignAssetRecord] < Async =
    db.run {
      sql"""SELECT a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height,
                   a.size_bytes, a.created_at
            FROM design.assets a
            JOIN design.owner_assets oa ON oa.asset_id = a.id
            WHERE oa.owner_kind = ${owner.kind} AND oa.owner_ref = ${owner.ref} AND a.id = $id"""
        .as[AssetRow]
        .run
    }.map(_.headOption.map(_.toDomain))

  override def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): List[DesignAssetRecord] < Async =
    if sha256s.isEmpty then Nil
    else
      val digests = Chunk.from(sha256s.map(_.value))
      db.run {
        sql"""SELECT a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height,
                     a.size_bytes, a.created_at
              FROM design.assets a
              JOIN design.owner_assets oa ON oa.asset_id = a.id
              WHERE oa.owner_kind = ${owner.kind} AND oa.owner_ref = ${owner.ref} AND a.sha256 = ANY($digests)"""
          .as[AssetRow]
          .run
      }.map(_.toList.map(_.toDomain))

  override def findByIds(ids: Set[AssetId]): Map[AssetId, DesignAssetRecord] < Async =
    if ids.isEmpty then Map.empty
    else
      val idChunk = Chunk.from(ids.toList.map(_.value))
      db.run {
        sql"""SELECT id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at
              FROM design.assets
              WHERE id = ANY($idChunk)"""
          .as[AssetRow]
          .run
      }.map(_.toList.map(r => r.id -> r.toDomain).toMap)

  override def transferOwner(from: Shopper, to: Shopper): Int < Async =
    db.tx {
      for
        moved <- sql"""INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
                       SELECT ${to.kind}, ${to.ref}, asset_id
                       FROM design.owner_assets
                       WHERE owner_kind = ${from.kind} AND owner_ref = ${from.ref}
                       ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING""".execute
        deleted <- sql"""DELETE FROM design.owner_assets
                         WHERE owner_kind = ${from.kind} AND owner_ref = ${from.ref}
                         RETURNING asset_id""".as[AssetId].run
      yield
        val _ = moved
        deleted.size
    }

private[design] final class PostgresDesignSnapshotRepository(db: Database) extends DesignSnapshotRepository:

  private def select(using Frame) =
    sql"""SELECT id, design_id, source_revision, name, document, order_id, line_index, component_key,
                 artwork_id, created_at
          FROM design.snapshots"""

  override def insert(s: DesignSnapshot): Unit < Async =
    db.tx {
      sql"""INSERT INTO design.snapshots
              (id, design_id, source_revision, name, document, order_id, line_index, component_key,
               artwork_id, created_at)
            VALUES (${s.id}, ${s.designId}, ${s.sourceRevision}, ${s.name}, ${s.document}, ${s.orderId},
                    ${s.lineIndex}, ${s.componentKey}, ${s.artworkId}, ${s.createdAt})""".execute
    }.unit

  override def findById(id: DesignSnapshotId): Option[DesignSnapshot] < Async =
    db.run((select ++ sql" WHERE id = $id").as[SnapshotRow].run).map(_.headOption.map(_.toDomain))

  override def findByOrder(orderId: OrderId): List[DesignSnapshot] < Async =
    db.run((select ++ sql" WHERE order_id = $orderId ORDER BY line_index, created_at").as[SnapshotRow].run)
      .map(_.toList.map(_.toDomain))

private[design] final class PostgresProductionOutputRepository(db: Database) extends ProductionOutputRepository:

  private def load(where: Sql.Fragment[Any])(using Frame): List[ProductionOutput] < Async =
    db.run {
      for
        outs <- (sql"""SELECT id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                              profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                              requested_by, created_at, completed_at
                       FROM design.production_outputs""" ++ where).as[OutputRow].run
        ids = Chunk.from(outs.map(_.id.value))
        files <- sql"""SELECT output_id, role, file_name, blob_key, format, size_bytes, sha256
                       FROM design.production_output_files
                       WHERE output_id = ANY($ids)
                       ORDER BY output_id, role""".as[OutputFileRow].run
      yield
        val filesBy = files.toList.groupMap(_.outputId)(_.toDomain)
        outs.toList.map(r => r.toDomain(filesBy.getOrElse(r.id, Nil)))
    }

  override def save(o: ProductionOutput): Unit < Async =
    val (status, failureReason) = outputStatusColumns(o.status)
    val isGenerating            = o.status == ProductionOutputStatus.Generating
    db.tx {
      for
        _ <- sql"""INSERT INTO design.production_outputs
                     (id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                      profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                      requested_by, created_at, started_at, completed_at)
                   VALUES (${o.id}, ${o.snapshotId}, ${o.orderId}, ${o.lineIndex}, ${o.componentKey},
                           ${o.artworkId}, ${o.profileId}, ${o.profileName}, ${o.ripProvider}, ${o.packaging},
                           ${o.includeWhiteUnderprint}, $status, $failureReason, ${o.requestedBy}, ${o.createdAt},
                           CASE WHEN $isGenerating THEN now() ELSE NULL END, ${o.completedAt})
                   ON CONFLICT (id) DO UPDATE SET
                     status = EXCLUDED.status,
                     failure_reason = EXCLUDED.failure_reason,
                     started_at = CASE WHEN EXCLUDED.status = 'Generating' THEN COALESCE(design.production_outputs.started_at, now())
                                       WHEN EXCLUDED.status = 'Queued' THEN NULL
                                       ELSE design.production_outputs.started_at END,
                     completed_at = EXCLUDED.completed_at""".execute
        _ <- sql"DELETE FROM design.production_output_files WHERE output_id = ${o.id}".execute
        _ <- Kyo.foreachDiscard(o.files) { f =>
          sql"""INSERT INTO design.production_output_files
                  (output_id, role, file_name, blob_key, format, size_bytes, sha256)
                VALUES (${o.id}, ${f.role}, ${f.fileName}, ${f.blobKey}, ${f.format}, ${f.size}, ${f.sha256})""".execute
        }
      yield ()
    }

  override def findById(id: ProductionOutputId): Option[ProductionOutput] < Async =
    load(sql" WHERE id = $id").map(_.headOption)

  override def findByOrder(orderId: OrderId): List[ProductionOutput] < Async =
    load(sql" WHERE order_id = $orderId ORDER BY created_at DESC")

  override def claimQueued(limit: Int): List[ProductionOutput] < Async =
    val bounded = math.max(1, limit)
    db.tx {
      sql"""UPDATE design.production_outputs
               SET status = 'Generating', failure_reason = NULL, started_at = now(), completed_at = NULL
             WHERE id IN (
               SELECT id FROM design.production_outputs
                WHERE status = 'Queued'
                ORDER BY created_at ASC, id ASC
                FOR UPDATE SKIP LOCKED
                LIMIT $bounded
             )
            RETURNING id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                      profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                      requested_by, created_at, completed_at""".as[OutputRow].run
    }.map(_.toList.map(_.toDomain(Nil)))

  override def requeueStaleGenerating(olderThan: Instant): Int < Async =
    db.tx {
      sql"""UPDATE design.production_outputs
               SET status = 'Queued', started_at = NULL
             WHERE status = 'Generating' AND COALESCE(started_at, created_at) < $olderThan""".execute
    }.map(_.toInt)

object DesignDb:
  val migrations: MigrationSet = MigrationSet("design", "V1__design.sql")

  final case class Services(
      designs: DesignService,
      production: DesignProductionService
  )

  private[design] def projectRepository(db: Database): DesignRepository =
    new PostgresDesignRepository(db)

  private[design] def assetRepository(db: Database): DesignAssetRepository =
    new PostgresDesignAssetRepository(db)

  private[design] def snapshotRepository(db: Database): DesignSnapshotRepository =
    new PostgresDesignSnapshotRepository(db)

  private[design] def outputRepository(db: Database): ProductionOutputRepository =
    new PostgresProductionOutputRepository(db)

  def services(
      db: Database,
      blobs: BlobStorage,
      events: Option[EventBus] = None,
      renderer: PdfRenderer = StubPdfRenderer
  ): Services =
    val projects  = projectRepository(db)
    val assets    = assetRepository(db)
    val snapshots = snapshotRepository(db)
    val outputs   = outputRepository(db)
    Services(
      designs = DesignServiceLive.make(projects, assets, snapshots, blobs, events),
      production = DesignProductionServiceLive.make(snapshots, assets, outputs, blobs, renderer, events)
    )
