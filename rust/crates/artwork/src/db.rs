//! PostgreSQL artwork adapter (Scala `02-o-db` `PostgresArtworkRepository`, `PostgresStagedUploadRepository`,
//! `ArtworkDb`): the relational `artwork` schema of `migrations/V1__artwork.sql`.

use std::collections::HashMap;
use std::sync::Arc;

use async_trait::async_trait;
use rust_decimal::Decimal;
use sqlx::PgConnection;

use mp_platform_db::columns::{corrupt, decoded};
use mp_platform_db::{Database, MigrationSet, Numeric};
use mp_shared::time::Instant;
use mp_shared::{
    ArtworkId, BlobKey, BlobStorage, ByteSize, ComponentKey, CustomerId, DesignId,
    DesignSnapshotId, Dimension2D, DirectUploads, EmployeeId, EventBus, FileFormat, GuestId,
    NonEmptyString, NonEmptyVec, NonNegativeMm, OrderId, PositiveMm, Sha256Digest, Shopper,
    VerifiedContent,
};

use crate::core::live::ArtworkServiceLive;
use crate::core::staged::{
    StagedUpload, StagedUploadRepository, StagedUploadState, UploadTransfer,
};
use crate::core::submission::{ArtworkRepository, ArtworkSubmission};
use crate::model::{
    ArtworkOwner, ArtworkRevision, ArtworkSource, ArtworkStatus, AssetFileMetadata, CheckOutcome,
    ColorSpace, ExtractedFileSpecs, PreflightCheckKind, PreflightCheckResult, PreflightReport,
    StoredFile,
};
use crate::policy::ArtworkStoragePolicy;
use crate::service::ArtworkService;
use crate::uploads::{PartNumber, UploadId, UploadOwner, UploadPurpose};

/// The `artwork` schema's migrations (Scala `ArtworkDb.migrations`).
pub fn migrations() -> MigrationSet {
    mp_platform_db::migration_set!("artwork", ["V1__artwork.sql"])
}

/// `ArtworkService` backed by PostgreSQL (Scala `ArtworkDb.service`); `direct_uploads` when the blob store lets
/// clients upload straight to it.
pub fn service(
    db: Database,
    event_bus: EventBus,
    blobs: Arc<dyn BlobStorage>,
    policy: ArtworkStoragePolicy,
    direct_uploads: Option<Arc<dyn DirectUploads>>,
) -> Arc<dyn ArtworkService> {
    Arc::new(ArtworkServiceLive::new(
        repository(db.clone()),
        staged_uploads(db),
        event_bus,
        blobs,
        policy,
        direct_uploads,
    ))
}

/// Saves `submissions` when the `artwork.submissions` table is empty (demo seeding; Scala `ArtworkDb.seedIfEmpty`).
/// Returns whether it seeded. The files they reference must be put into the blob store separately.
pub async fn seed_if_empty(db: &Database, submissions: &[ArtworkSubmission]) -> bool {
    let repo = PostgresArtworkRepository { db: db.clone() };
    if repo.is_empty().await {
        for s in submissions {
            repo.save(s).await;
        }
        true
    } else {
        false
    }
}

pub(crate) fn repository(db: Database) -> Arc<dyn ArtworkRepository> {
    Arc::new(PostgresArtworkRepository { db })
}

pub(crate) fn staged_uploads(db: Database) -> Arc<dyn StagedUploadRepository> {
    Arc::new(PostgresStagedUploadRepository { db })
}

// ── Column codecs ───────────────────────────────────────────────────────────────

fn color_space(raw: &str) -> ColorSpace {
    ColorSpace::from_name(raw).unwrap_or_else(|| corrupt("ColorSpace", raw, "unknown value"))
}

fn check_kind(raw: &str) -> PreflightCheckKind {
    PreflightCheckKind::from_name(raw)
        .unwrap_or_else(|| corrupt("PreflightCheckKind", raw, "unknown value"))
}

fn purpose(raw: &str) -> UploadPurpose {
    UploadPurpose::from_name(raw).unwrap_or_else(|| corrupt("UploadPurpose", raw, "unknown value"))
}

fn file_format(raw: &str) -> FileFormat {
    FileFormat::from_id(raw)
        .unwrap_or_else(|| corrupt("FileFormat", raw, format!("unknown file format '{raw}'")))
}

fn blob_key(raw: &str) -> BlobKey {
    decoded("BlobKey", raw, BlobKey::new(raw).map_err(|e| e.message()))
}

fn sha256(raw: &str) -> Sha256Digest {
    decoded("Sha256Digest", raw, Sha256Digest::new(raw))
}

fn non_empty(raw: &str) -> NonEmptyString {
    decoded("NonEmptyString", raw, NonEmptyString::new(raw))
}

fn artwork_id(raw: &str) -> ArtworkId {
    decoded("ArtworkId", raw, ArtworkId::new(raw))
}

fn upload_id(raw: &str) -> UploadId {
    decoded("UploadId", raw, UploadId::new(raw))
}

fn employee_id(raw: &str) -> EmployeeId {
    decoded("EmployeeId", raw, EmployeeId::new(raw))
}

fn shopper(kind: &str, reference: &str) -> Shopper {
    match kind {
        "Customer" => {
            Shopper::customer(decoded("CustomerId", reference, CustomerId::new(reference)))
        }
        _ => Shopper::guest(decoded("GuestId", reference, GuestId::new(reference))),
    }
}

/// `owner_kind`, `owner_ref` of a staged upload.
fn upload_owner_columns(o: &UploadOwner) -> (&'static str, String) {
    match o {
        UploadOwner::Shopper { shopper } => (shopper.kind(), shopper.reference().to_string()),
        UploadOwner::Staff { employee } => ("Staff", employee.value().to_string()),
    }
}

/// `owner_kind`, `owner_ref`, `owner_line_index` of a submission.
fn owner_columns(o: &ArtworkOwner) -> (&'static str, String, Option<i32>) {
    match o {
        ArtworkOwner::Draft { shopper } => (shopper.kind(), shopper.reference().to_string(), None),
        ArtworkOwner::OrderLineRef {
            order_id,
            line_index,
        } => (
            "OrderLineRef",
            order_id.value().to_string(),
            Some(*line_index),
        ),
    }
}

/// `state`, `next_part` and the `verified_*` columns.
struct StateColumns {
    state: &'static str,
    next_part: Option<i32>,
    format: Option<String>,
    size: Option<i64>,
    sha256: Option<String>,
}

fn state_columns(s: &StagedUploadState) -> StateColumns {
    let verified = |state, c: &VerifiedContent| StateColumns {
        state,
        next_part: None,
        format: Some(c.format.id().to_string()),
        size: Some(c.size.to_bytes()),
        sha256: Some(c.sha256.value().to_string()),
    };
    match s {
        StagedUploadState::Receiving { next } => StateColumns {
            state: "Receiving",
            next_part: Some(next.value()),
            format: None,
            size: None,
            sha256: None,
        },
        StagedUploadState::Received { content } => verified("Received", content),
        StagedUploadState::Claiming { content } => verified("Claiming", content),
    }
}

/// `status`, `status_note`, `approved_by`, `approved_at`.
fn status_columns(
    s: &ArtworkStatus,
) -> (
    &'static str,
    Option<String>,
    Option<String>,
    Option<Instant>,
) {
    match s {
        ArtworkStatus::ChangesRequested { notes } => {
            (s.name(), Some(notes.value().to_string()), None, None)
        }
        ArtworkStatus::Rejected { reason } => {
            (s.name(), Some(reason.value().to_string()), None, None)
        }
        ArtworkStatus::OperatorApproved {
            approved_by,
            approved_at,
        } => (
            s.name(),
            None,
            Some(approved_by.value().to_string()),
            Some(*approved_at),
        ),
        other => (other.name(), None, None, None),
    }
}

/// `source_kind`, `design_id`, `design_snapshot_id`.
fn source_columns(s: &ArtworkSource) -> (&'static str, Option<String>, Option<String>) {
    match s {
        ArtworkSource::CustomerUpload {} => ("CustomerUpload", None, None),
        ArtworkSource::DesignStudio {
            design_id,
            snapshot_id,
        } => (
            "DesignStudio",
            Some(design_id.value().to_string()),
            snapshot_id.as_ref().map(|s| s.value().to_string()),
        ),
    }
}

fn outcome_columns(o: &CheckOutcome) -> (&'static str, Option<&str>) {
    match o {
        CheckOutcome::Passed {} => ("Passed", None),
        CheckOutcome::Warning { detail } => ("Warning", Some(detail)),
        CheckOutcome::Failed { detail } => ("Failed", Some(detail)),
    }
}

// ── Rows ────────────────────────────────────────────────────────────────────────

#[derive(sqlx::FromRow)]
struct SubmissionRow {
    id: String,
    owner_kind: String,
    owner_ref: String,
    owner_line_index: Option<i32>,
    component_key: String,
    version_index: i32,
    status: String,
    status_note: Option<String>,
    approved_by: Option<String>,
    approved_at: Option<Instant>,
    source_kind: String,
    design_id: Option<String>,
    design_snapshot_id: Option<String>,
}

impl SubmissionRow {
    fn owner(&self) -> ArtworkOwner {
        match (self.owner_kind.as_str(), self.owner_line_index) {
            ("OrderLineRef", Some(line)) => ArtworkOwner::order_line(
                decoded("OrderId", &self.owner_ref, OrderId::new(&self.owner_ref)),
                line,
            ),
            (kind, _) => ArtworkOwner::draft(shopper(kind, &self.owner_ref)),
        }
    }

    fn status(&self) -> ArtworkStatus {
        let note = || non_empty(self.status_note.as_deref().unwrap_or(""));
        match self.status.as_str() {
            "PreflightPassed" => ArtworkStatus::PreflightPassed {},
            "PreflightFailed" => ArtworkStatus::PreflightFailed {},
            "ChangesRequested" => ArtworkStatus::ChangesRequested { notes: note() },
            "OperatorApproved" => ArtworkStatus::OperatorApproved {
                approved_by: employee_id(self.approved_by.as_deref().unwrap_or("")),
                approved_at: self
                    .approved_at
                    .unwrap_or_else(|| corrupt("approved_at", "NULL", "missing approval time")),
            },
            "Rejected" => ArtworkStatus::Rejected { reason: note() },
            _ => ArtworkStatus::Uploaded {},
        }
    }

    fn source(&self) -> ArtworkSource {
        match self.source_kind.as_str() {
            "DesignStudio" => {
                let design = self.design_id.as_deref().unwrap_or("");
                ArtworkSource::DesignStudio {
                    design_id: decoded("DesignId", design, DesignId::new(design)),
                    snapshot_id: self
                        .design_snapshot_id
                        .as_deref()
                        .map(|s| decoded("DesignSnapshotId", s, DesignSnapshotId::new(s))),
                }
            }
            _ => ArtworkSource::CustomerUpload {},
        }
    }
}

#[derive(sqlx::FromRow)]
struct RevisionRow {
    artwork_id: String,
    revision_number: i32,
    file_name: String,
    original_key: String,
    original_format: String,
    original_size: i64,
    original_sha256: String,
    preview_key: Option<String>,
    preview_format: Option<String>,
    preview_size: Option<i64>,
    preview_sha256: Option<String>,
    resolution_dpi: i32,
    trim_width_mm: Numeric,
    trim_height_mm: Numeric,
    bleed_mm: Numeric,
    color_space: String,
    page_count: i32,
    fonts_embedded: bool,
    has_unflattened_transparency: bool,
    preflight_evaluated_at: Option<Instant>,
    uploaded_at: Instant,
}

impl RevisionRow {
    fn file(&self) -> AssetFileMetadata {
        let preview = match (
            &self.preview_key,
            &self.preview_format,
            self.preview_size,
            &self.preview_sha256,
        ) {
            (Some(key), Some(format), Some(size), Some(sha)) => Some(StoredFile {
                key: blob_key(key),
                format: file_format(format),
                size: ByteSize::from_bytes(size),
                sha256: sha256(sha),
            }),
            _ => None,
        };
        AssetFileMetadata {
            file_name: non_empty(&self.file_name),
            original: StoredFile {
                key: blob_key(&self.original_key),
                format: file_format(&self.original_format),
                size: ByteSize::from_bytes(self.original_size),
                sha256: sha256(&self.original_sha256),
            },
            preview,
        }
    }

    fn specs(&self) -> ExtractedFileSpecs {
        let mm = |name: &str, d: Decimal| decoded(name, d, PositiveMm::new(d));
        ExtractedFileSpecs {
            resolution_dpi: self.resolution_dpi,
            trim_size: Dimension2D::new(
                mm("PositiveMm", self.trim_width_mm.0),
                mm("PositiveMm", self.trim_height_mm.0),
            ),
            bleed: decoded(
                "NonNegativeMm",
                self.bleed_mm.0,
                NonNegativeMm::new(self.bleed_mm.0),
            ),
            color_space: color_space(&self.color_space),
            page_count: self.page_count,
            fonts_embedded: self.fonts_embedded,
            has_unflattened_transparency: self.has_unflattened_transparency,
        }
    }
}

#[derive(sqlx::FromRow)]
struct CheckRow {
    artwork_id: String,
    revision_number: i32,
    kind: String,
    outcome: String,
    detail: Option<String>,
}

impl CheckRow {
    fn result(&self) -> PreflightCheckResult {
        let outcome = match (self.outcome.as_str(), &self.detail) {
            ("Warning", Some(d)) => CheckOutcome::Warning { detail: d.clone() },
            ("Failed", Some(d)) => CheckOutcome::Failed { detail: d.clone() },
            _ => CheckOutcome::Passed {},
        };
        PreflightCheckResult {
            kind: check_kind(&self.kind),
            outcome,
        }
    }
}

#[derive(sqlx::FromRow)]
struct StagedUploadRow {
    id: String,
    owner_kind: String,
    owner_ref: String,
    purpose: String,
    file_name: String,
    declared_size: i64,
    /// `None` for a direct upload (the `transfer` column says so too; a `CHECK` keeps them in step).
    part_size: Option<i64>,
    state: String,
    next_part: Option<i32>,
    verified_format: Option<String>,
    verified_size: Option<i64>,
    verified_sha256: Option<String>,
    created_at: Instant,
    expires_at: Instant,
}

impl StagedUploadRow {
    fn into_domain(self) -> StagedUpload {
        let owner = match self.owner_kind.as_str() {
            "Staff" => UploadOwner::staff(employee_id(&self.owner_ref)),
            kind => UploadOwner::shopper(shopper(kind, &self.owner_ref)),
        };
        let content = match (
            &self.verified_format,
            self.verified_size,
            &self.verified_sha256,
        ) {
            (Some(format), Some(size), Some(sha)) => Some(VerifiedContent {
                format: file_format(format),
                size: ByteSize::from_bytes(size),
                sha256: sha256(sha),
            }),
            _ => None,
        };
        let state = match (self.state.as_str(), content) {
            ("Received", Some(content)) => StagedUploadState::Received { content },
            ("Claiming", Some(content)) => StagedUploadState::Claiming { content },
            _ => StagedUploadState::receiving(
                self.next_part
                    .map(|n| decoded("PartNumber", n, PartNumber::new(n)))
                    .unwrap_or(PartNumber::FIRST),
            ),
        };
        let transfer = match self.part_size {
            Some(size) => UploadTransfer::ThroughApi {
                part_size: ByteSize::from_bytes(size),
            },
            None => UploadTransfer::Direct,
        };
        StagedUpload {
            id: upload_id(&self.id),
            owner,
            purpose: purpose(&self.purpose),
            file_name: non_empty(&self.file_name),
            declared_size: ByteSize::from_bytes(self.declared_size),
            transfer,
            state,
            created_at: self.created_at,
            expires_at: self.expires_at,
        }
    }
}

// ── Submissions ─────────────────────────────────────────────────────────────────

const SELECT_SUBMISSIONS: &str = "SELECT id, owner_kind, owner_ref, owner_line_index, component_key, version_index, \
     status, status_note, approved_by, approved_at, source_kind, design_id, design_snapshot_id \
     FROM artwork.submissions";

enum Filter<'a> {
    Id(&'a ArtworkId),
    Owner(&'a ArtworkOwner),
}

struct PostgresArtworkRepository {
    db: Database,
}

async fn load_rows(
    c: &mut PgConnection,
    filter: &Filter<'_>,
) -> Result<(Vec<SubmissionRow>, Vec<RevisionRow>, Vec<CheckRow>), sqlx::Error> {
    let subs: Vec<SubmissionRow> = match filter {
        Filter::Id(id) => {
            sqlx::query_as(&format!("{SELECT_SUBMISSIONS} WHERE id = $1"))
                .bind(id.value())
                .fetch_all(&mut *c)
                .await?
        }
        Filter::Owner(owner) => {
            let (kind, reference, line) = owner_columns(owner);
            sqlx::query_as(&format!(
                "{SELECT_SUBMISSIONS} WHERE owner_kind = $1 AND owner_ref = $2 \
                 AND owner_line_index IS NOT DISTINCT FROM CAST($3 AS INT) ORDER BY id"
            ))
            .bind(kind)
            .bind(reference)
            .bind(line)
            .fetch_all(&mut *c)
            .await?
        }
    };
    let ids: Vec<String> = subs.iter().map(|s| s.id.clone()).collect();
    let revs: Vec<RevisionRow> = sqlx::query_as(
        "SELECT artwork_id, revision_number, file_name, original_key, original_format, original_size, \
                original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi, \
                trim_width_mm, trim_height_mm, bleed_mm, color_space, page_count, fonts_embedded, \
                has_unflattened_transparency, preflight_evaluated_at, uploaded_at \
         FROM artwork.revisions WHERE artwork_id = ANY($1) ORDER BY artwork_id, revision_number",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    let checks: Vec<CheckRow> = sqlx::query_as(
        "SELECT artwork_id, revision_number, kind, outcome, detail FROM artwork.preflight_checks \
         WHERE artwork_id = ANY($1) ORDER BY artwork_id, revision_number, position",
    )
    .bind(&ids)
    .fetch_all(&mut *c)
    .await?;
    Ok((subs, revs, checks))
}

fn assemble(
    subs: Vec<SubmissionRow>,
    revs: Vec<RevisionRow>,
    checks: Vec<CheckRow>,
) -> Vec<ArtworkSubmission> {
    let mut checks_by: HashMap<(String, i32), Vec<PreflightCheckResult>> = HashMap::new();
    for c in &checks {
        checks_by
            .entry((c.artwork_id.clone(), c.revision_number))
            .or_default()
            .push(c.result());
    }
    let mut revs_by: HashMap<String, Vec<ArtworkRevision>> = HashMap::new();
    for r in &revs {
        let preflight = r.preflight_evaluated_at.map(|at| PreflightReport {
            checks: checks_by
                .remove(&(r.artwork_id.clone(), r.revision_number))
                .unwrap_or_default(),
            evaluated_at: at,
        });
        revs_by
            .entry(r.artwork_id.clone())
            .or_default()
            .push(ArtworkRevision {
                revision_number: r.revision_number,
                file: r.file(),
                extracted_specs: r.specs(),
                preflight,
                uploaded_at: r.uploaded_at,
            });
    }
    subs.into_iter()
        .map(|s| {
            let revisions = NonEmptyVec::from_vec(revs_by.remove(&s.id).unwrap_or_default())
                .unwrap_or_else(|| panic!("Artwork '{}' has no revisions", s.id));
            ArtworkSubmission {
                id: artwork_id(&s.id),
                owner: s.owner(),
                component_key: decoded(
                    "ComponentKey",
                    &s.component_key,
                    ComponentKey::new(&s.component_key),
                ),
                version_index: s.version_index,
                status: s.status(),
                source: s.source(),
                revisions,
            }
        })
        .collect()
}

impl PostgresArtworkRepository {
    async fn load(&self, filter: Filter<'_>) -> Vec<ArtworkSubmission> {
        let (subs, revs, checks) = self.db.run(async |c| load_rows(c, &filter).await).await;
        assemble(subs, revs, checks)
    }

    async fn is_empty(&self) -> bool {
        let count: i64 = self
            .db
            .run(async |c| {
                sqlx::query_scalar("SELECT count(*) FROM artwork.submissions")
                    .fetch_one(&mut *c)
                    .await
            })
            .await;
        count == 0
    }
}

async fn save_submission(c: &mut PgConnection, s: &ArtworkSubmission) -> Result<(), sqlx::Error> {
    let (kind, reference, line) = owner_columns(&s.owner);
    let (status, note, by, at) = status_columns(&s.status);
    let (src_kind, design_id, snapshot_id) = source_columns(&s.source);
    sqlx::query(
        "INSERT INTO artwork.submissions
           (id, owner_kind, owner_ref, owner_line_index, component_key, version_index, status, status_note,
            approved_by, approved_at, source_kind, design_id, design_snapshot_id)
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13)
         ON CONFLICT (id) DO UPDATE SET
           owner_kind = EXCLUDED.owner_kind, owner_ref = EXCLUDED.owner_ref,
           owner_line_index = EXCLUDED.owner_line_index, component_key = EXCLUDED.component_key,
           version_index = EXCLUDED.version_index, status = EXCLUDED.status,
           status_note = EXCLUDED.status_note, approved_by = EXCLUDED.approved_by,
           approved_at = EXCLUDED.approved_at, source_kind = EXCLUDED.source_kind,
           design_id = EXCLUDED.design_id, design_snapshot_id = EXCLUDED.design_snapshot_id,
           updated_at = now()",
    )
    .bind(s.id.value())
    .bind(kind)
    .bind(reference)
    .bind(line)
    .bind(s.component_key.value())
    .bind(s.version_index)
    .bind(status)
    .bind(note)
    .bind(by)
    .bind(at)
    .bind(src_kind)
    .bind(design_id)
    .bind(snapshot_id)
    .execute(&mut *c)
    .await?;
    // Revisions are immutable apart from a (re-)evaluated preflight report.
    for r in s.revisions.iter() {
        let o = &r.file.original;
        let p = r.file.preview.as_ref();
        let sp = &r.extracted_specs;
        sqlx::query(
            "INSERT INTO artwork.revisions
               (artwork_id, revision_number, file_name, original_key, original_format, original_size,
                original_sha256, preview_key, preview_format, preview_size, preview_sha256, resolution_dpi,
                trim_width_mm, trim_height_mm, bleed_mm, color_space, page_count, fonts_embedded,
                has_unflattened_transparency, preflight_evaluated_at, uploaded_at)
             VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19, $20, $21)
             ON CONFLICT (artwork_id, revision_number) DO UPDATE SET
               preflight_evaluated_at = EXCLUDED.preflight_evaluated_at",
        )
        .bind(s.id.value())
        .bind(r.revision_number)
        .bind(r.file.file_name.value())
        .bind(o.key.value())
        .bind(o.format.id())
        .bind(o.size.to_bytes())
        .bind(o.sha256.value())
        .bind(p.map(|f| f.key.value().to_string()))
        .bind(p.map(|f| f.format.id()))
        .bind(p.map(|f| f.size.to_bytes()))
        .bind(p.map(|f| f.sha256.value().to_string()))
        .bind(sp.resolution_dpi)
        .bind(Numeric(sp.trim_size.width.value()))
        .bind(Numeric(sp.trim_size.height.value()))
        .bind(Numeric(sp.bleed.value()))
        .bind(sp.color_space.name())
        .bind(sp.page_count)
        .bind(sp.fonts_embedded)
        .bind(sp.has_unflattened_transparency)
        .bind(r.preflight.as_ref().map(|p| p.evaluated_at))
        .bind(r.uploaded_at)
        .execute(&mut *c)
        .await?;
    }
    sqlx::query("DELETE FROM artwork.preflight_checks WHERE artwork_id = $1")
        .bind(s.id.value())
        .execute(&mut *c)
        .await?;
    for r in s.revisions.iter() {
        let checks = r
            .preflight
            .as_ref()
            .map(|p| p.checks.as_slice())
            .unwrap_or(&[]);
        for (i, check) in checks.iter().enumerate() {
            let (outcome, detail) = outcome_columns(&check.outcome);
            sqlx::query(
                "INSERT INTO artwork.preflight_checks (artwork_id, revision_number, position, kind, outcome, detail)
                 VALUES ($1, $2, $3, $4, $5, $6)",
            )
            .bind(s.id.value())
            .bind(r.revision_number)
            .bind(i as i32)
            .bind(check.kind.name())
            .bind(outcome)
            .bind(detail)
            .execute(&mut *c)
            .await?;
        }
    }
    Ok(())
}

#[async_trait]
impl ArtworkRepository for PostgresArtworkRepository {
    async fn find_by_id(&self, id: &ArtworkId) -> Option<ArtworkSubmission> {
        self.load(Filter::Id(id)).await.into_iter().next()
    }

    async fn find_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmission> {
        self.load(Filter::Owner(owner)).await
    }

    async fn save(&self, submission: &ArtworkSubmission) {
        self.db
            .tx(async |c| save_submission(c, submission).await)
            .await
    }

    async fn delete(&self, id: &ArtworkId) {
        self.db
            .tx(async |c| {
                sqlx::query("DELETE FROM artwork.submissions WHERE id = $1")
                    .bind(id.value())
                    .execute(&mut *c)
                    .await
                    .map(|_| ())
            })
            .await
    }
}

// ── Staged uploads ──────────────────────────────────────────────────────────────

const SELECT_UPLOADS: &str = "SELECT id, owner_kind, owner_ref, purpose, file_name, declared_size, part_size, state, \
     next_part, verified_format, verified_size, verified_sha256, created_at, expires_at FROM artwork.staged_uploads";

/// Staged uploads, relational. Rows are inserted once; state changes are single compare-and-set `UPDATE`s that
/// never touch the immutable columns, and `remove` is a single `DELETE … RETURNING` — so of two concurrent requests
/// only one wins, and a removed upload is never written back.
struct PostgresStagedUploadRepository {
    db: Database,
}

#[async_trait]
impl StagedUploadRepository for PostgresStagedUploadRepository {
    async fn insert(&self, u: &StagedUpload) {
        let (owner_kind, owner_ref) = upload_owner_columns(&u.owner);
        let (transfer, part_size) = match u.transfer {
            UploadTransfer::ThroughApi { part_size } => ("ThroughApi", Some(part_size.to_bytes())),
            UploadTransfer::Direct => ("Direct", None),
        };
        let st = state_columns(&u.state);
        self.db
            .tx(async |c| {
                sqlx::query(
                    "INSERT INTO artwork.staged_uploads
                       (id, owner_kind, owner_ref, purpose, file_name, declared_size, transfer, part_size, state,
                        next_part, verified_format, verified_size, verified_sha256, created_at, expires_at)
                     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15)",
                )
                .bind(u.id.value())
                .bind(owner_kind)
                .bind(&owner_ref)
                .bind(u.purpose.name())
                .bind(u.file_name.value())
                .bind(u.declared_size.to_bytes())
                .bind(transfer)
                .bind(part_size)
                .bind(st.state)
                .bind(st.next_part)
                .bind(&st.format)
                .bind(st.size)
                .bind(&st.sha256)
                .bind(u.created_at)
                .bind(u.expires_at)
                .execute(&mut *c)
                .await
                .map(|_| ())
            })
            .await
    }

    async fn find(&self, id: &UploadId) -> Option<StagedUpload> {
        let row: Option<StagedUploadRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&format!("{SELECT_UPLOADS} WHERE id = $1"))
                    .bind(id.value())
                    .fetch_optional(&mut *c)
                    .await
            })
            .await;
        row.map(StagedUploadRow::into_domain)
    }

    async fn transition(
        &self,
        id: &UploadId,
        from: &StagedUploadState,
        to: &StagedUploadState,
    ) -> bool {
        let (f, t) = (state_columns(from), state_columns(to));
        let updated: Vec<String> = self
            .db
            .tx(async |c| {
                sqlx::query_scalar(
                    "UPDATE artwork.staged_uploads
                     SET state = $2, next_part = $3, verified_format = $4, verified_size = $5, verified_sha256 = $6
                     WHERE id = $1 AND state = $7
                       AND next_part IS NOT DISTINCT FROM $8
                       AND verified_format IS NOT DISTINCT FROM $9
                       AND verified_size IS NOT DISTINCT FROM $10
                       AND verified_sha256 IS NOT DISTINCT FROM $11
                     RETURNING id",
                )
                .bind(id.value())
                .bind(t.state)
                .bind(t.next_part)
                .bind(&t.format)
                .bind(t.size)
                .bind(&t.sha256)
                .bind(f.state)
                .bind(f.next_part)
                .bind(&f.format)
                .bind(f.size)
                .bind(&f.sha256)
                .fetch_all(&mut *c)
                .await
            })
            .await;
        !updated.is_empty()
    }

    async fn remove(&self, id: &UploadId) -> bool {
        let removed: Vec<String> = self
            .db
            .tx(async |c| {
                sqlx::query_scalar("DELETE FROM artwork.staged_uploads WHERE id = $1 RETURNING id")
                    .bind(id.value())
                    .fetch_all(&mut *c)
                    .await
            })
            .await;
        !removed.is_empty()
    }

    async fn expired(&self, now: Instant) -> Vec<StagedUpload> {
        let rows: Vec<StagedUploadRow> = self
            .db
            .run(async |c| {
                sqlx::query_as(&format!(
                    "{SELECT_UPLOADS} WHERE expires_at <= $1 ORDER BY expires_at"
                ))
                .bind(now)
                .fetch_all(&mut *c)
                .await
            })
            .await;
        rows.into_iter().map(StagedUploadRow::into_domain).collect()
    }

    async fn count_open(&self, owner: &UploadOwner, now: Instant) -> i32 {
        let (kind, reference) = upload_owner_columns(owner);
        let count: i64 = self
            .db
            .run(async |c| {
                sqlx::query_scalar(
                    "SELECT count(*) FROM artwork.staged_uploads
                     WHERE owner_kind = $1 AND owner_ref = $2 AND expires_at > $3",
                )
                .bind(kind)
                .bind(&reference)
                .bind(now)
                .fetch_one(&mut *c)
                .await
            })
            .await;
        count as i32
    }

    async fn transfer_owner(&self, from: &UploadOwner, to: &UploadOwner) -> i32 {
        let (from_kind, from_ref) = upload_owner_columns(from);
        let (to_kind, to_ref) = upload_owner_columns(to);
        let moved: Vec<String> = self
            .db
            .tx(async |c| {
                sqlx::query_scalar(
                    "UPDATE artwork.staged_uploads SET owner_kind = $1, owner_ref = $2
                     WHERE owner_kind = $3 AND owner_ref = $4
                     RETURNING id",
                )
                .bind(to_kind)
                .bind(&to_ref)
                .bind(from_kind)
                .bind(&from_ref)
                .fetch_all(&mut *c)
                .await
            })
            .await;
        moved.len() as i32
    }
}
