//! Scala `02-o-db` `PostgresDesignRepositories` / `DesignDb`: the `design` schema (`V1__design.sql`) — relational
//! metadata columns, the scene-graph `DesignDocument` as JSONB.

use std::collections::{BTreeMap, BTreeSet};
use std::sync::Arc;

use async_trait::async_trait;
use mp_platform_db::columns::{corrupt, decoded, enum_name};
use mp_platform_db::sqlx::{self, FromRow, types::Json};
use mp_platform_db::{Database, MigrationSet};
use mp_shared::{
    ArtworkId, BlobKey, BlobStorage, ByteSize, ComponentKey, CustomerId, DesignId,
    DesignSnapshotId, EmployeeId, EventBus, FileFormat, GuestId, Instant, NonEmptyString, OrderId,
    Sha256Digest, Shopper,
};

use crate::api::{DesignAssetRecord, DesignProject, DesignServices, DesignSnapshot, DesignStatus};
use crate::core::{
    DesignAssetRepository, DesignRepository, DesignSnapshotRepository, ProductionOutputRepository,
};
use crate::memory::{Repositories, services_over};
use crate::model::{AssetId, DesignDocument};
use crate::production::{
    OutputPackaging, PdfRenderer, ProductionFile, ProductionFileRole, ProductionOutput,
    ProductionOutputId, ProductionOutputStatus, ProductionProfileId, RipProvider,
};

/// `design` schema migrations (`V1__design.sql`).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("design", ["V1__design.sql"])
}

/// Scala `DesignDb.services(db, blobs, events, renderer)`: the design services over PostgreSQL.
pub fn services(
    db: Database,
    blobs: Arc<dyn BlobStorage>,
    events: Option<EventBus>,
    renderer: Arc<dyn PdfRenderer>,
) -> DesignServices {
    services_over(repositories(db), blobs, events, renderer)
}

pub(crate) fn repositories(db: Database) -> Repositories {
    Repositories {
        projects: Arc::new(PostgresDesignRepository { db: db.clone() }),
        assets: Arc::new(PostgresDesignAssetRepository { db: db.clone() }),
        snapshots: Arc::new(PostgresDesignSnapshotRepository { db: db.clone() }),
        outputs: Arc::new(PostgresProductionOutputRepository { db }),
    }
}

fn decode_shopper(kind: &str, reference: &str) -> Shopper {
    match kind {
        "Customer" => {
            Shopper::customer(decoded("CustomerId", reference, CustomerId::new(reference)))
        }
        _ => Shopper::guest(decoded("GuestId", reference, GuestId::new(reference))),
    }
}

// ── Projects ────────────────────────────────────────────────────────────────

#[derive(FromRow)]
struct ProjectRow {
    id: String,
    name: String,
    owner_kind: String,
    owner_ref: String,
    status: String,
    submitted_artwork_id: Option<String>,
    submitted_at: Option<Instant>,
    revision: i64,
    document: Json<DesignDocument>,
    created_at: Instant,
    updated_at: Instant,
}

impl ProjectRow {
    fn into_domain(self) -> DesignProject {
        let status = match self.status.as_str() {
            "Submitted" => {
                let art = self
                    .submitted_artwork_id
                    .unwrap_or_else(|| corrupt("submitted_artwork_id", "NULL", "missing"));
                DesignStatus::Submitted {
                    artwork_id: decoded("ArtworkId", &art, ArtworkId::new(&art)),
                    submitted_at: self
                        .submitted_at
                        .unwrap_or_else(|| corrupt("submitted_at", "NULL", "missing")),
                }
            }
            "Archived" => DesignStatus::Archived {},
            _ => DesignStatus::Draft {},
        };
        DesignProject {
            id: decoded("DesignId", &self.id, DesignId::new(&self.id)),
            name: self.name,
            owner: decode_shopper(&self.owner_kind, &self.owner_ref),
            document: self.document.0,
            revision: self.revision,
            status,
            created_at: self.created_at,
            updated_at: self.updated_at,
        }
    }
}

const PROJECT_SELECT: &str = "SELECT id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, \
     revision, document, created_at, updated_at FROM design.projects";

struct PostgresDesignRepository {
    db: Database,
}

#[async_trait]
impl DesignRepository for PostgresDesignRepository {
    async fn find_by_id(&self, id: &DesignId) -> Option<DesignProject> {
        let sql = format!("{PROJECT_SELECT} WHERE id = $1");
        let row: Option<ProjectRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(id.value())
                    .fetch_optional(&mut *c)
                    .await
            })
            .await;
        row.map(ProjectRow::into_domain)
    }

    async fn find_by_owner(&self, owner: &Shopper) -> Vec<DesignProject> {
        let sql = format!(
            "{PROJECT_SELECT} WHERE owner_kind = $1 AND owner_ref = $2 ORDER BY updated_at DESC, id COLLATE \"C\""
        );
        let rows: Vec<ProjectRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(owner.kind())
                    .bind(owner.reference())
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        rows.into_iter().map(ProjectRow::into_domain).collect()
    }

    async fn save(&self, p: &DesignProject) {
        let (status, art_id, sub_at): (&str, Option<&str>, Option<Instant>) = match &p.status {
            DesignStatus::Draft {} => ("Draft", None, None),
            DesignStatus::Submitted {
                artwork_id,
                submitted_at,
            } => ("Submitted", Some(artwork_id.value()), Some(*submitted_at)),
            DesignStatus::Archived {} => ("Archived", None, None),
        };
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO design.projects
                       (id, name, owner_kind, owner_ref, status, submitted_artwork_id, submitted_at, revision,
                        document, created_at, updated_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
                     ON CONFLICT (id) DO UPDATE SET
                       name = EXCLUDED.name,
                       owner_kind = EXCLUDED.owner_kind,
                       owner_ref = EXCLUDED.owner_ref,
                       status = EXCLUDED.status,
                       submitted_artwork_id = EXCLUDED.submitted_artwork_id,
                       submitted_at = EXCLUDED.submitted_at,
                       revision = EXCLUDED.revision,
                       document = EXCLUDED.document,
                       updated_at = EXCLUDED.updated_at",
                )
                .bind(p.id.value())
                .bind(&p.name)
                .bind(p.owner.kind())
                .bind(p.owner.reference())
                .bind(status)
                .bind(art_id)
                .bind(sub_at)
                .bind(p.revision)
                .bind(Json(&p.document))
                .bind(p.created_at)
                .bind(p.updated_at)
                .execute(&mut *c)
                .await?;
                Ok(())
            })
            .await
    }

    async fn delete(&self, id: &DesignId) {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM design.projects WHERE id = $1")
                    .bind(id.value())
                    .execute(&mut *c)
                    .await?;
                Ok(())
            })
            .await
    }
}

// ── Assets ──────────────────────────────────────────────────────────────────

#[derive(FromRow)]
struct AssetRow {
    id: String,
    sha256: String,
    storage_key: String,
    file_name: String,
    format: String,
    pixel_width: i32,
    pixel_height: i32,
    size_bytes: i64,
    created_at: Instant,
}

impl AssetRow {
    fn into_domain(self) -> DesignAssetRecord {
        DesignAssetRecord {
            id: decoded("AssetId", &self.id, AssetId::new(&self.id)),
            sha256: decoded(
                "Sha256Digest",
                &self.sha256,
                Sha256Digest::new(&self.sha256),
            ),
            storage_key: decoded(
                "BlobKey",
                &self.storage_key,
                BlobKey::new(&self.storage_key),
            ),
            file_name: decoded(
                "NonEmptyString",
                &self.file_name,
                NonEmptyString::new(&self.file_name),
            ),
            format: decode_format(&self.format),
            pixel_width: self.pixel_width,
            pixel_height: self.pixel_height,
            size: ByteSize::from_bytes(self.size_bytes),
            created_at: self.created_at,
        }
    }
}

fn decode_format(raw: &str) -> FileFormat {
    FileFormat::from_id(raw)
        .unwrap_or_else(|| corrupt("FileFormat", raw, format!("unknown file format '{raw}'")))
}

const ASSET_COLUMNS: &str = "a.id, a.sha256, a.storage_key, a.file_name, a.format, a.pixel_width, a.pixel_height, \
     a.size_bytes, a.created_at";

struct PostgresDesignAssetRepository {
    db: Database,
}

#[async_trait]
impl DesignAssetRepository for PostgresDesignAssetRepository {
    async fn save(&self, asset: &DesignAssetRecord, owner: &Shopper) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO design.assets
                       (id, sha256, storage_key, file_name, format, pixel_width, pixel_height, size_bytes, created_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
                     ON CONFLICT (id) DO NOTHING",
                )
                .bind(asset.id.value())
                .bind(asset.sha256.value())
                .bind(asset.storage_key.value())
                .bind(asset.file_name.value())
                .bind(asset.format.id())
                .bind(asset.pixel_width)
                .bind(asset.pixel_height)
                .bind(asset.size.to_bytes())
                .bind(asset.created_at)
                .execute(&mut *c)
                .await?;
                sqlx::query(
                    "INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
                     VALUES ($1, $2, $3)
                     ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING",
                )
                .bind(owner.kind())
                .bind(owner.reference())
                .bind(asset.id.value())
                .execute(&mut *c)
                .await?;
                Ok(())
            })
            .await
    }

    async fn find_owned_by_id(&self, owner: &Shopper, id: &AssetId) -> Option<DesignAssetRecord> {
        let sql = format!(
            "SELECT {ASSET_COLUMNS} FROM design.assets a
             JOIN design.owner_assets oa ON oa.asset_id = a.id
             WHERE oa.owner_kind = $1 AND oa.owner_ref = $2 AND a.id = $3"
        );
        let row: Option<AssetRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(owner.kind())
                    .bind(owner.reference())
                    .bind(id.value())
                    .fetch_optional(&mut *c)
                    .await
            })
            .await;
        row.map(AssetRow::into_domain)
    }

    async fn find_owned_by_sha256s(
        &self,
        owner: &Shopper,
        sha256s: &[Sha256Digest],
    ) -> Vec<DesignAssetRecord> {
        if sha256s.is_empty() {
            return Vec::new();
        }
        let digests: Vec<String> = sha256s.iter().map(|s| s.value().to_string()).collect();
        let sql = format!(
            "SELECT {ASSET_COLUMNS} FROM design.assets a
             JOIN design.owner_assets oa ON oa.asset_id = a.id
             WHERE oa.owner_kind = $1 AND oa.owner_ref = $2 AND a.sha256 = ANY($3)"
        );
        let rows: Vec<AssetRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(owner.kind())
                    .bind(owner.reference())
                    .bind(&digests)
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        rows.into_iter().map(AssetRow::into_domain).collect()
    }

    async fn find_by_ids(&self, ids: &BTreeSet<AssetId>) -> BTreeMap<AssetId, DesignAssetRecord> {
        if ids.is_empty() {
            return BTreeMap::new();
        }
        let id_list: Vec<String> = ids.iter().map(|i| i.value().to_string()).collect();
        let sql = format!("SELECT {ASSET_COLUMNS} FROM design.assets a WHERE a.id = ANY($1)");
        let rows: Vec<AssetRow> = self
            .db
            .run(async |c| sqlx::query_as(&sql).bind(&id_list).fetch_all(&mut *c).await)
            .await;
        rows.into_iter()
            .map(|r| {
                let rec = r.into_domain();
                (rec.id.clone(), rec)
            })
            .collect()
    }

    async fn transfer_owner(&self, from: &Shopper, to: &Shopper) -> i32 {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO design.owner_assets (owner_kind, owner_ref, asset_id)
                     SELECT $1, $2, asset_id
                     FROM design.owner_assets
                     WHERE owner_kind = $3 AND owner_ref = $4
                     ON CONFLICT (owner_kind, owner_ref, asset_id) DO NOTHING",
                )
                .bind(to.kind())
                .bind(to.reference())
                .bind(from.kind())
                .bind(from.reference())
                .execute(&mut *c)
                .await?;
                let deleted: Vec<(String,)> = sqlx::query_as(
                    "DELETE FROM design.owner_assets
                     WHERE owner_kind = $1 AND owner_ref = $2
                     RETURNING asset_id",
                )
                .bind(from.kind())
                .bind(from.reference())
                .fetch_all(&mut *c)
                .await?;
                Ok(deleted.len() as i32)
            })
            .await
    }
}

// ── Snapshots ───────────────────────────────────────────────────────────────

#[derive(FromRow)]
struct SnapshotRow {
    id: String,
    design_id: String,
    source_revision: i64,
    name: String,
    document: Json<DesignDocument>,
    order_id: String,
    line_index: i32,
    component_key: String,
    artwork_id: String,
    created_at: Instant,
}

impl SnapshotRow {
    fn into_domain(self) -> DesignSnapshot {
        DesignSnapshot {
            id: decoded(
                "DesignSnapshotId",
                &self.id,
                DesignSnapshotId::new(&self.id),
            ),
            design_id: decoded("DesignId", &self.design_id, DesignId::new(&self.design_id)),
            source_revision: self.source_revision,
            name: self.name,
            document: self.document.0,
            order_id: decoded("OrderId", &self.order_id, OrderId::new(&self.order_id)),
            line_index: self.line_index,
            component_key: decoded(
                "ComponentKey",
                &self.component_key,
                ComponentKey::new(&self.component_key),
            ),
            artwork_id: decoded(
                "ArtworkId",
                &self.artwork_id,
                ArtworkId::new(&self.artwork_id),
            ),
            created_at: self.created_at,
        }
    }
}

const SNAPSHOT_SELECT: &str = "SELECT id, design_id, source_revision, name, document, order_id, line_index, \
     component_key, artwork_id, created_at FROM design.snapshots";

struct PostgresDesignSnapshotRepository {
    db: Database,
}

#[async_trait]
impl DesignSnapshotRepository for PostgresDesignSnapshotRepository {
    async fn insert(&self, s: &DesignSnapshot) {
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO design.snapshots
                       (id, design_id, source_revision, name, document, order_id, line_index, component_key,
                        artwork_id, created_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)",
                )
                .bind(s.id.value())
                .bind(s.design_id.value())
                .bind(s.source_revision)
                .bind(&s.name)
                .bind(Json(&s.document))
                .bind(s.order_id.value())
                .bind(s.line_index)
                .bind(s.component_key.value())
                .bind(s.artwork_id.value())
                .bind(s.created_at)
                .execute(&mut *c)
                .await?;
                Ok(())
            })
            .await
    }

    async fn find_by_id(&self, id: &DesignSnapshotId) -> Option<DesignSnapshot> {
        let sql = format!("{SNAPSHOT_SELECT} WHERE id = $1");
        let row: Option<SnapshotRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(id.value())
                    .fetch_optional(&mut *c)
                    .await
            })
            .await;
        row.map(SnapshotRow::into_domain)
    }

    async fn find_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot> {
        let sql = format!("{SNAPSHOT_SELECT} WHERE order_id = $1 ORDER BY line_index, created_at");
        let rows: Vec<SnapshotRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&sql)
                    .bind(order_id.value())
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        rows.into_iter().map(SnapshotRow::into_domain).collect()
    }
}

// ── Production outputs ──────────────────────────────────────────────────────

#[derive(FromRow)]
struct OutputRow {
    id: String,
    snapshot_id: String,
    order_id: String,
    line_index: i32,
    component_key: String,
    artwork_id: String,
    profile_id: String,
    profile_name: String,
    rip_provider: String,
    packaging: String,
    include_white_underprint: bool,
    status: String,
    failure_reason: Option<String>,
    requested_by: Option<String>,
    created_at: Instant,
    completed_at: Option<Instant>,
}

impl OutputRow {
    fn into_domain(self, files: Vec<ProductionFile>) -> ProductionOutput {
        let status = match self.status.as_str() {
            "Generating" => ProductionOutputStatus::Generating {},
            "Ready" => ProductionOutputStatus::Ready {},
            "Failed" => ProductionOutputStatus::Failed {
                reason: self
                    .failure_reason
                    .unwrap_or_else(|| "Unknown error".to_string()),
            },
            _ => ProductionOutputStatus::Queued {},
        };
        ProductionOutput {
            id: decoded(
                "ProductionOutputId",
                &self.id,
                ProductionOutputId::new(&self.id),
            ),
            snapshot_id: decoded(
                "DesignSnapshotId",
                &self.snapshot_id,
                DesignSnapshotId::new(&self.snapshot_id),
            ),
            order_id: decoded("OrderId", &self.order_id, OrderId::new(&self.order_id)),
            line_index: self.line_index,
            component_key: decoded(
                "ComponentKey",
                &self.component_key,
                ComponentKey::new(&self.component_key),
            ),
            artwork_id: decoded(
                "ArtworkId",
                &self.artwork_id,
                ArtworkId::new(&self.artwork_id),
            ),
            profile_id: decoded(
                "ProductionProfileId",
                &self.profile_id,
                ProductionProfileId::new(&self.profile_id),
            ),
            profile_name: self.profile_name,
            rip_provider: enum_name("RipProvider", &self.rip_provider, RipProvider::ALL, |e| {
                e.name()
            }),
            packaging: enum_name(
                "OutputPackaging",
                &self.packaging,
                OutputPackaging::ALL,
                |e| e.name(),
            ),
            status,
            files,
            requested_by: self
                .requested_by
                .map(|r| decoded("EmployeeId", &r, EmployeeId::new(&r))),
            created_at: self.created_at,
            completed_at: self.completed_at,
            include_white_underprint: self.include_white_underprint,
        }
    }
}

#[derive(FromRow)]
struct OutputFileRow {
    output_id: String,
    role: String,
    file_name: String,
    blob_key: String,
    format: String,
    size_bytes: i64,
    sha256: String,
}

impl OutputFileRow {
    fn into_domain(self) -> ProductionFile {
        ProductionFile {
            role: enum_name(
                "ProductionFileRole",
                &self.role,
                ProductionFileRole::ALL,
                |e| e.name(),
            ),
            file_name: decoded(
                "NonEmptyString",
                &self.file_name,
                NonEmptyString::new(&self.file_name),
            ),
            blob_key: decoded("BlobKey", &self.blob_key, BlobKey::new(&self.blob_key)),
            format: decode_format(&self.format),
            size: ByteSize::from_bytes(self.size_bytes),
            sha256: decoded(
                "Sha256Digest",
                &self.sha256,
                Sha256Digest::new(&self.sha256),
            ),
        }
    }
}

const OUTPUT_COLUMNS: &str = "id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id, \
     profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason, requested_by, \
     created_at, completed_at";

struct PostgresProductionOutputRepository {
    db: Database,
}

impl PostgresProductionOutputRepository {
    /// Loads outputs matching `where_sql` (one optional text parameter `$1`) with their files.
    async fn load(&self, where_sql: &str, param: &str) -> Vec<ProductionOutput> {
        let sql = format!("SELECT {OUTPUT_COLUMNS} FROM design.production_outputs {where_sql}");
        let (outs, files): (Vec<OutputRow>, Vec<OutputFileRow>) = self
            .db
            .run(async |c| {
                let outs: Vec<OutputRow> =
                    sqlx::query_as(&sql).bind(param).fetch_all(&mut *c).await?;
                let ids: Vec<String> = outs.iter().map(|o| o.id.clone()).collect();
                let files: Vec<OutputFileRow> = sqlx::query_as(
                    "SELECT output_id, role, file_name, blob_key, format, size_bytes, sha256
                     FROM design.production_output_files
                     WHERE output_id = ANY($1)
                     ORDER BY output_id, role",
                )
                .bind(&ids)
                .fetch_all(&mut *c)
                .await?;
                Ok((outs, files))
            })
            .await;
        let mut files_by: BTreeMap<String, Vec<ProductionFile>> = BTreeMap::new();
        for f in files {
            files_by
                .entry(f.output_id.clone())
                .or_default()
                .push(f.into_domain());
        }
        outs.into_iter()
            .map(|r| {
                let files = files_by.remove(&r.id).unwrap_or_default();
                r.into_domain(files)
            })
            .collect()
    }
}

#[async_trait]
impl ProductionOutputRepository for PostgresProductionOutputRepository {
    async fn save(&self, o: &ProductionOutput) {
        let failure_reason = match &o.status {
            ProductionOutputStatus::Failed { reason } => Some(reason.as_str()),
            _ => None,
        };
        let is_generating = o.status == ProductionOutputStatus::Generating {};
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO design.production_outputs
                       (id, snapshot_id, order_id, line_index, component_key, artwork_id, profile_id,
                        profile_name, rip_provider, packaging, include_white_underprint, status, failure_reason,
                        requested_by, created_at, started_at, completed_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15,
                             CASE WHEN $16 THEN now() ELSE NULL END, $17)
                     ON CONFLICT (id) DO UPDATE SET
                       status = EXCLUDED.status,
                       failure_reason = EXCLUDED.failure_reason,
                       started_at = CASE WHEN EXCLUDED.status = 'Generating'
                                           THEN COALESCE(design.production_outputs.started_at, now())
                                         WHEN EXCLUDED.status = 'Queued' THEN NULL
                                         ELSE design.production_outputs.started_at END,
                       completed_at = EXCLUDED.completed_at",
                )
                .bind(o.id.value())
                .bind(o.snapshot_id.value())
                .bind(o.order_id.value())
                .bind(o.line_index)
                .bind(o.component_key.value())
                .bind(o.artwork_id.value())
                .bind(o.profile_id.value())
                .bind(&o.profile_name)
                .bind(o.rip_provider.name())
                .bind(o.packaging.name())
                .bind(o.include_white_underprint)
                .bind(o.status.name())
                .bind(failure_reason)
                .bind(o.requested_by.as_ref().map(|e| e.value()))
                .bind(o.created_at)
                .bind(is_generating)
                .bind(o.completed_at)
                .execute(&mut *c)
                .await?;
                sqlx::query("DELETE FROM design.production_output_files WHERE output_id = $1")
                    .bind(o.id.value())
                    .execute(&mut *c)
                    .await?;
                for f in &o.files {
                    sqlx::query(
                        "INSERT INTO design.production_output_files
                           (output_id, role, file_name, blob_key, format, size_bytes, sha256)
                         VALUES ($1, $2, $3, $4, $5, $6, $7)",
                    )
                    .bind(o.id.value())
                    .bind(f.role.name())
                    .bind(f.file_name.value())
                    .bind(f.blob_key.value())
                    .bind(f.format.id())
                    .bind(f.size.to_bytes())
                    .bind(f.sha256.value())
                    .execute(&mut *c)
                    .await?;
                }
                Ok(())
            })
            .await
    }

    async fn find_by_id(&self, id: &ProductionOutputId) -> Option<ProductionOutput> {
        self.load("WHERE id = $1", id.value())
            .await
            .into_iter()
            .next()
    }

    async fn find_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput> {
        self.load(
            "WHERE order_id = $1 ORDER BY created_at DESC",
            order_id.value(),
        )
        .await
    }

    async fn claim_queued(&self, limit: i32) -> Vec<ProductionOutput> {
        let bounded = limit.max(1) as i64;
        let sql = format!(
            "UPDATE design.production_outputs
                SET status = 'Generating', failure_reason = NULL, started_at = now(), completed_at = NULL
              WHERE id IN (
                SELECT id FROM design.production_outputs
                 WHERE status = 'Queued'
                 ORDER BY created_at ASC, id ASC
                 FOR UPDATE SKIP LOCKED
                 LIMIT $1
              )
             RETURNING {OUTPUT_COLUMNS}"
        );
        let rows: Vec<OutputRow> = self
            .db
            .tx(async |c| sqlx::query_as(&sql).bind(bounded).fetch_all(&mut *c).await)
            .await;
        rows.into_iter()
            .map(|r| r.into_domain(Vec::new()))
            .collect()
    }

    async fn requeue_stale_generating(&self, older_than: Instant) -> i32 {
        self.db
            .tx(async |c| {
                let r = sqlx::query(
                    "UPDATE design.production_outputs
                        SET status = 'Queued', started_at = NULL
                      WHERE status = 'Generating' AND COALESCE(started_at, created_at) < $1",
                )
                .bind(older_than)
                .execute(&mut *c)
                .await?;
                Ok(r.rows_affected() as i32)
            })
            .await
    }
}
