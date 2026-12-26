package mpbuilder.design
package db

import core.*
import cats.effect.*
import cats.syntax.all.*
import mpbuilder.json.DesignCodecs.given
import mpbuilder.platform.db.*
import mpbuilder.platform.db.SharedColumns.*
import mpbuilder.shared.*
import skunk.*
import skunk.codec.all.*
import skunk.data.Completion
import skunk.implicits.*

import java.time.Instant

private[design] object DesignRows:

  val assetId: Codec[AssetId]                         = SqlColumns.text("AssetId")(AssetId(_))(_.value)
  val productionProfileId: Codec[ProductionProfileId] =
    SqlColumns.text("ProductionProfileId")(ProductionProfileId(_))(_.value)
  val productionOutputId: Codec[ProductionOutputId] =
    SqlColumns.text("ProductionOutputId")(ProductionOutputId(_))(_.value)
  val ripProvider: Codec[RipProvider]               = SqlColumns.enumName("RipProvider", RipProvider.values)
  val outputPackaging: Codec[OutputPackaging]       = SqlColumns.enumName("OutputPackaging", OutputPackaging.values)
  val productionFileRole: Codec[ProductionFileRole] =
    SqlColumns.enumName("ProductionFileRole", ProductionFileRole.values)
  val blobKey: Codec[BlobKey] =
    SqlColumns.text("BlobKey")(raw => Validation.fromEither(BlobKey(raw).left.map(_.message)))(_.value)
  val fileFormat: Codec[FileFormat] =
    SqlColumns.text("FileFormat")(raw =>
      Validation.fromOptionWith(s"unknown file format '$raw'")(FileFormat.fromId(raw))
    )(_.id)
  val sha256Digest: Codec[Sha256Digest]     = SqlColumns.text("Sha256Digest")(Sha256Digest(_))(_.value)
  val byteSize: Codec[ByteSize]             = int8.imap(ByteSize.fromBytes)(_.toBytes)
  val designDocument: Codec[DesignDocument] = SqlColumns.json[DesignDocument]("DesignDocument")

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

  val projectRowCodec: Codec[ProjectRow] =
    (designId *: text *: text *: text *: text *: artworkId.opt *: instant.opt *: int8 *:
      designDocument *: instant *: instant).to[ProjectRow]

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

  val assetRowCodec: Codec[AssetRow] =
    (assetId *: sha256Digest *: blobKey *: nonEmptyString *: fileFormat *: int4 *: int4 *: byteSize *: instant)
      .to[AssetRow]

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

  val snapshotRowCodec: Codec[SnapshotRow] =
    (designSnapshotId *: designId *: int8 *: text *: designDocument *: orderId *: int4 *: componentKey *:
      artworkId *: instant).to[SnapshotRow]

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

  val outputRowCodec: Codec[OutputRow] =
    (productionOutputId *: designSnapshotId *: orderId *: int4 *: componentKey *: artworkId *:
      productionProfileId *: text *: ripProvider *: outputPackaging *: bool *: text *: text.opt *:
      employeeId.opt *: instant *: instant.opt).to[OutputRow]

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

  val outputFileRowCodec: Codec[OutputFileRow] =
    (productionOutputId *: productionFileRole *: nonEmptyString *: blobKey *: fileFormat *: byteSize *: sha256Digest)
      .to[OutputFileRow]

import DesignRows.*

private[design] final class PostgresDesignRepository(db: Database) extends DesignRepository:

  private val findByIdQuery: Query[DesignId, ProjectRow] =
    sql"""SELECT id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
                 document, created_at, updated_at
          FROM design.projects
          WHERE id = $designId""".query(projectRowCodec)

  private val findByOwnerQuery: Query[(String, String), ProjectRow] =
    sql"""SELECT id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
                 document, created_at, updated_at
          FROM design.projects
          WHERE owner_kind = $text AND owner_ref = $text
          ORDER BY updated_at DESC""".query(projectRowCodec)

  private val upsertProject: Command[ProjectRow] =
    sql"""INSERT INTO design.projects
            (id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
             document, created_at, updated_at)
          VALUES ($projectRowCodec)
          ON CONFLICT (id) DO UPDATE SET
            name = EXCLUDED.name,
            owner_kind = EXCLUDED.owner_kind,
            owner_ref = EXCLUDED.owner_ref,
            status = EXCLUDED.status,
            submitted_artwork_id = EXCLUDED.submitted_artwork_id,
            submitted_at = EXCLUDED.submitted_at,
            revision = EXCLUDED.revision,
            document = EXCLUDED.document,
            updated_at = EXCLUDED.updated_at""".command

  private val deleteProject: Command[DesignId] =
    sql"DELETE FROM design.projects WHERE id = $designId".command

  override def findById(id: DesignId): IO[Option[DesignProject]] =
    db.run(_.option(findByIdQuery)(id)).map(_.map(_.toDomain))

  override def findByOwner(owner: Shopper): IO[List[DesignProject]] =
    db.run(_.execute(findByOwnerQuery)((owner.kind, owner.ref))).map(_.map(_.toDomain))

  override def save(p: DesignProject): IO[Unit] =
    val (status, artId, subAt) = statusColumns(p.status)
    val row                    = ProjectRow(
      p.id,
      p.name,
      p.owner.kind,
      p.owner.ref,
      status,
      artId,
      subAt,
      p.revision,
      p.document,
      p.createdAt,
      p.updatedAt
    )
    db.tx(_.execute(upsertProject)(row)).void

  override def delete(id: DesignId): IO[Unit] =
    db.tx(_.execute(deleteProject)(id)).void

private[design] final class PostgresDesignAssetRepository(db: Database) extends DesignAssetRepository:

  private val insertAsset: Command[AssetRow] =
    sql"""INSERT INTO design.assets
            (id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at)
          VALUES ($assetRowCodec)
          ON CONFLICT (id) DO NOTHING""".command

  private val insertOwnerAsset: Command[(String, String, AssetId)] =
    sql"""INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
          VALUES ($text, $text, $assetId)
          ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING""".command

  private val findOwnedByIdQuery: Query[(String, String, AssetId), AssetRow] =
    sql"""SELECT a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height,
                 a.size_bytes, a.created_at
          FROM design.assets a
          JOIN design.owner_assets oa ON oa.asset_id = a.id
          WHERE oa.owner_kind = $text AND oa.owner_ref = $text AND a.id = $assetId""".query(assetRowCodec)

  private val findOwnedBySha256sQuery: Query[(String, String, List[String]), AssetRow] =
    sql"""SELECT a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height,
                 a.size_bytes, a.created_at
          FROM design.assets a
          JOIN design.owner_assets oa ON oa.asset_id = a.id
          WHERE oa.owner_kind = $text AND oa.owner_ref = $text AND a.sha256 = ANY(${SqlColumns.textList})"""
      .query(assetRowCodec)

  private val findByIdsQuery: Query[List[String], AssetRow] =
    sql"""SELECT id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at
          FROM design.assets
          WHERE id = ANY(${SqlColumns.textList})""".query(assetRowCodec)

  private val copyOwnerAssetsCmd: Command[(String, String, String, String)] =
    sql"""INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
          SELECT $text, $text, asset_id
          FROM design.owner_assets
          WHERE owner_kind = $text AND owner_ref = $text
          ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING""".command

  private val deleteOwnerAssetsQuery: Query[(String, String), AssetId] =
    sql"""DELETE FROM design.owner_assets
          WHERE owner_kind = $text AND owner_ref = $text
          RETURNING asset_id""".query(assetId)

  override def save(asset: DesignAssetRecord, owner: Shopper): IO[Unit] =
    val row = AssetRow(
      asset.id,
      asset.sha256,
      asset.storageKey,
      asset.fileName,
      asset.format,
      asset.pixelWidth,
      asset.pixelHeight,
      asset.size,
      asset.createdAt
    )
    db.tx { s =>
      for
        _ <- s.execute(insertAsset)(row)
        _ <- s.execute(insertOwnerAsset)((owner.kind, owner.ref, asset.id))
      yield ()
    }

  override def findOwnedById(owner: Shopper, id: AssetId): IO[Option[DesignAssetRecord]] =
    db.run(_.option(findOwnedByIdQuery)((owner.kind, owner.ref, id))).map(_.map(_.toDomain))

  override def findOwnedBySha256s(owner: Shopper, sha256s: List[Sha256Digest]): IO[List[DesignAssetRecord]] =
    if sha256s.isEmpty then IO.pure(Nil)
    else
      db.run(_.execute(findOwnedBySha256sQuery)((owner.kind, owner.ref, sha256s.map(_.value))))
        .map(_.map(_.toDomain))

  override def findByIds(ids: Set[AssetId]): IO[Map[AssetId, DesignAssetRecord]] =
    if ids.isEmpty then IO.pure(Map.empty)
    else
      db.run(_.execute(findByIdsQuery)(ids.toList.map(_.value)))
        .map(_.map(r => r.id -> r.toDomain).toMap)

  override def transferOwner(from: Shopper, to: Shopper): IO[Int] =
    db.tx { s =>
      for
        _       <- s.execute(copyOwnerAssetsCmd)((to.kind, to.ref, from.kind, from.ref))
        deleted <- s.execute(deleteOwnerAssetsQuery)((from.kind, from.ref))
      yield deleted.size
    }

private[design] final class PostgresDesignSnapshotRepository(db: Database) extends DesignSnapshotRepository:

  private val insertSnapshot: Command[SnapshotRow] =
    sql"""INSERT INTO design.snapshots
            (id, design_id, source_revision, name, document, order_id, line_index, component_key,
             artwork_id, created_at)
          VALUES ($snapshotRowCodec)""".command

  private val findByIdQuery: Query[DesignSnapshotId, SnapshotRow] =
    sql"""SELECT id, design_id, source_revision, name, document, order_id, line_index, component_key,
                 artwork_id, created_at
          FROM design.snapshots
          WHERE id = $designSnapshotId""".query(snapshotRowCodec)

  private val findByOrderQuery: Query[OrderId, SnapshotRow] =
    sql"""SELECT id, design_id, source_revision, name, document, order_id, line_index, component_key,
                 artwork_id, created_at
          FROM design.snapshots
          WHERE order_id = $orderId
          ORDER BY line_index, created_at""".query(snapshotRowCodec)

  override def insert(snap: DesignSnapshot): IO[Unit] =
    val row = SnapshotRow(
      snap.id,
      snap.designId,
      snap.sourceRevision,
      snap.name,
      snap.document,
      snap.orderId,
      snap.lineIndex,
      snap.componentKey,
      snap.artworkId,
      snap.createdAt
    )
    db.tx(_.execute(insertSnapshot)(row)).void

  override def findById(id: DesignSnapshotId): IO[Option[DesignSnapshot]] =
    db.run(_.option(findByIdQuery)(id)).map(_.map(_.toDomain))

  override def findByOrder(oid: OrderId): IO[List[DesignSnapshot]] =
    db.run(_.execute(findByOrderQuery)(oid)).map(_.map(_.toDomain))

private[design] final class PostgresProductionOutputRepository(db: Database) extends ProductionOutputRepository:

  private val selectBase: AppliedFragment =
    sql"""SELECT id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                 profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                 requested_by, created_at, completed_at
          FROM design.production_outputs"""(Void)

  private val selectFiles: Query[List[String], OutputFileRow] =
    sql"""SELECT output_id, role, file_name, blob_key, format, size_bytes, sha256
          FROM design.production_output_files
          WHERE output_id = ANY(${SqlColumns.textList})
          ORDER BY output_id, role""".query(outputFileRowCodec)

  private val upsertOutput =
    sql"""INSERT INTO design.production_outputs
            (id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
             profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
             requested_by, created_at, started_at, completed_at)
          VALUES ($productionOutputId, $designSnapshotId, $orderId, $int4, $componentKey,
                  $artworkId, $productionProfileId, $text, $ripProvider, $outputPackaging,
                  $bool, $text, ${text.opt}, ${employeeId.opt}, $instant,
                  CASE WHEN $bool THEN now() ELSE NULL END, ${instant.opt})
          ON CONFLICT (id) DO UPDATE SET
            status = EXCLUDED.status,
            failure_reason = EXCLUDED.failure_reason,
            started_at = CASE WHEN EXCLUDED.status = 'Generating' THEN COALESCE(design.production_outputs.started_at, now())
                              WHEN EXCLUDED.status = 'Queued' THEN NULL
                              ELSE design.production_outputs.started_at END,
            completed_at = EXCLUDED.completed_at""".command

  private val deleteFiles: Command[ProductionOutputId] =
    sql"DELETE FROM design.production_output_files WHERE output_id = $productionOutputId".command

  private val insertFile: Command[OutputFileRow] =
    sql"""INSERT INTO design.production_output_files
            (output_id, role, file_name, blob_key, format, size_bytes, sha256)
          VALUES ($outputFileRowCodec)""".command

  private val claimQueuedQuery: Query[Int, OutputRow] =
    sql"""UPDATE design.production_outputs
             SET status = 'Generating', failure_reason = NULL, started_at = now(), completed_at = NULL
           WHERE id IN (
             SELECT id FROM design.production_outputs
              WHERE status = 'Queued'
              ORDER BY created_at ASC, id ASC
              FOR UPDATE SKIP LOCKED
              LIMIT $int4
           )
          RETURNING id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                    profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                    requested_by, created_at, completed_at""".query(outputRowCodec)

  private val requeueStaleCmd: Command[Instant] =
    sql"""UPDATE design.production_outputs
             SET status = 'Queued', started_at = NULL
           WHERE status = 'Generating' AND COALESCE(started_at, created_at) < $instant""".command

  private def load(where: AppliedFragment): IO[List[ProductionOutput]] =
    val af = selectBase |+| where
    db.run { s =>
      for
        outs <- s.execute(af.fragment.query(outputRowCodec))(af.argument)
        ids = outs.map(_.id.value)
        files <- if ids.isEmpty then IO.pure(Nil) else s.execute(selectFiles)(ids)
      yield
        val filesBy = files.groupMap(_.outputId)(_.toDomain)
        outs.map(r => r.toDomain(filesBy.getOrElse(r.id, Nil)))
    }

  override def save(o: ProductionOutput): IO[Unit] =
    val (status, failureReason) = outputStatusColumns(o.status)
    val isGenerating            = o.status == ProductionOutputStatus.Generating
    db.tx { s =>
      for
        _ <- s.execute(upsertOutput)(
          (
            o.id,
            o.snapshotId,
            o.orderId,
            o.lineIndex,
            o.componentKey,
            o.artworkId,
            o.profileId,
            o.profileName,
            o.ripProvider,
            o.packaging,
            o.includeWhiteUnderprint,
            status,
            failureReason,
            o.requestedBy,
            o.createdAt,
            isGenerating,
            o.completedAt
          )
        )
        _ <- s.execute(deleteFiles)(o.id)
        _ <- o.files.traverse_ { f =>
          s.execute(insertFile)(
            OutputFileRow(o.id, f.role, f.fileName, f.blobKey, f.format, f.size, f.sha256)
          )
        }
      yield ()
    }

  override def findById(id: ProductionOutputId): IO[Option[ProductionOutput]] =
    load(sql" WHERE id = $productionOutputId"(id)).map(_.headOption)

  override def findByOrder(oid: OrderId): IO[List[ProductionOutput]] =
    load(sql" WHERE order_id = $orderId ORDER BY created_at DESC"(oid))

  override def claimQueued(limit: Int): IO[List[ProductionOutput]] =
    val bounded = math.max(1, limit)
    db.tx(_.execute(claimQueuedQuery)(bounded)).map(_.map(_.toDomain(Nil)))

  override def requeueStaleGenerating(olderThan: Instant): IO[Int] =
    db.tx(_.execute(requeueStaleCmd)(olderThan)).map {
      case Completion.Insert(n) => n
      case Completion.Update(n) => n
      case Completion.Delete(n) => n
      case _                    => 0
    }

object DesignDb:
  val migrations: MigrationSet =
    MigrationSet.fromEmbedded("design", EmbeddedMigrations.scripts, "V1__design.sql")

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
  ): DesignServices =
    val projects  = projectRepository(db)
    val assets    = assetRepository(db)
    val snapshots = snapshotRepository(db)
    val outputs   = outputRepository(db)
    DesignServices(
      designs = DesignServiceLive.make(projects, assets, snapshots, blobs, events),
      production = DesignProductionServiceLive.make(snapshots, assets, outputs, blobs, renderer, events)
    )
