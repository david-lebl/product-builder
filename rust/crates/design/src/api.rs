//! Scala `DesignApi.scala`: design projects (persistence & sync envelope), content-addressed photo assets,
//! immutable checkout snapshots, commands, errors, domain events and the inbound service ports.

use std::collections::BTreeMap;
use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{
    ArtworkId, BlobContent, BlobKey, ByteSize, CategoryId, ComponentKey, DesignId,
    DesignSnapshotId, DomainEvent, EmployeeId, FileFormat, Instant, NonEmptyString, OrderId,
    Sha256Digest, Shopper,
};
use serde::{Deserialize, Serialize};

use crate::model::{AssetId, DesignDocument, DesignProductKind};
use crate::production::{
    ProductionDispatchReport, ProductionFile, ProductionFileRole, ProductionOutput,
    ProductionOutputId, ProductionProfile, ProductionProfileId,
};

// ── Design projects ─────────────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum DesignStatus {
    /// Being edited.
    Draft {},
    /// Frozen: attached to a cart/order line as artwork. Further edits happen on a copy.
    Submitted {
        artwork_id: ArtworkId,
        submitted_at: Instant,
    },
    Archived {},
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignProject {
    pub id: DesignId,
    pub name: String,
    pub owner: Shopper,
    pub document: DesignDocument,
    pub revision: i64,
    pub status: DesignStatus,
    pub created_at: Instant,
    pub updated_at: Instant,
}

impl DesignProject {
    pub fn is_editable(&self) -> bool {
        self.status == DesignStatus::Draft {}
    }

    pub fn summary(&self) -> DesignSummary {
        DesignSummary {
            id: self.id.clone(),
            name: self.name.clone(),
            product_kind: self.document.product.kind,
            category_id: self.document.product.category_id.clone(),
            trim_width_mm: self.document.format.trim_width_mm,
            trim_height_mm: self.document.format.trim_height_mm,
            page_count: self.document.pages.len() as i32,
            revision: self.revision,
            status: self.status.clone(),
            created_at: self.created_at,
            updated_at: self.updated_at,
        }
    }
}

/// Lightweight listing row ("My designs").
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignSummary {
    pub id: DesignId,
    pub name: String,
    pub product_kind: DesignProductKind,
    pub category_id: Option<CategoryId>,
    pub trim_width_mm: f64,
    pub trim_height_mm: f64,
    pub page_count: i32,
    pub revision: i64,
    pub status: DesignStatus,
    pub created_at: Instant,
    pub updated_at: Instant,
}

/// One uploaded Design Studio photo original stored privately in `BlobStorage` under `designs/assets/<sha256>`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignAssetRecord {
    pub id: AssetId,
    pub sha256: Sha256Digest,
    pub storage_key: BlobKey,
    pub file_name: NonEmptyString,
    pub format: FileFormat,
    pub pixel_width: i32,
    pub pixel_height: i32,
    pub size: ByteSize,
    pub created_at: Instant,
}

impl DesignAssetRecord {
    /// Deterministic content-addressed id matching the browser editor's `img-<sha256.take(24)>` convention.
    pub fn id_for_sha256(sha256: &Sha256Digest) -> AssetId {
        AssetId::unchecked(format!("img-{}", &sha256.value()[..24]))
    }
}

/// Immutable frozen snapshot of a design captured at checkout for manufacturing PDF generation.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignSnapshot {
    pub id: DesignSnapshotId,
    pub design_id: DesignId,
    pub source_revision: i64,
    pub name: String,
    pub document: DesignDocument,
    pub order_id: OrderId,
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub artwork_id: ArtworkId,
    pub created_at: Instant,
}

// ── Commands ────────────────────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq)]
pub struct CreateDesignCmd {
    pub id: DesignId,
    pub owner: Shopper,
    pub name: String,
    pub document: DesignDocument,
}

/// Optimistic-concurrency save: succeeds only when `expected_revision` equals the stored revision.
#[derive(Debug, Clone, PartialEq)]
pub struct SaveDesignCmd {
    pub id: DesignId,
    pub requester: Shopper,
    pub expected_revision: i64,
    pub name: String,
    pub document: DesignDocument,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RegisterDesignAssetCmd {
    pub owner: Shopper,
    pub file_name: NonEmptyString,
    pub storage_key: BlobKey,
    pub format: FileFormat,
    pub size: ByteSize,
    pub sha256: Sha256Digest,
    pub pixel_width: i32,
    pub pixel_height: i32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CreateSnapshotCmd {
    pub snapshot_id: DesignSnapshotId,
    pub design_id: DesignId,
    pub requester: Shopper,
    pub order_id: OrderId,
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub artwork_id: ArtworkId,
}

/// Scala defaults: `requested_by = None`, `include_white_underprint = false` (see [`GenerateProductionPdfCmd::new`]).
#[derive(Debug, Clone, PartialEq)]
pub struct GenerateProductionPdfCmd {
    pub output_id: ProductionOutputId,
    pub snapshot_id: DesignSnapshotId,
    pub profile_id: ProductionProfileId,
    pub requested_by: Option<EmployeeId>,
    pub include_white_underprint: bool,
}

impl GenerateProductionPdfCmd {
    pub fn new(
        output_id: ProductionOutputId,
        snapshot_id: DesignSnapshotId,
        profile_id: ProductionProfileId,
    ) -> Self {
        GenerateProductionPdfCmd {
            output_id,
            snapshot_id,
            profile_id,
            requested_by: None,
            include_white_underprint: false,
        }
    }
}

// ── Errors ──────────────────────────────────────────────────────────────────

/// Scala `DesignError`. Wire: `{"NotFound": {"id": "…"}}`, … `Display` / [`DesignError::message`] = Scala `message`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
pub enum DesignError {
    #[error("Design '{id}' not found")]
    NotFound { id: DesignId },
    #[error("Design '{id}' already exists")]
    AlreadyExists { id: DesignId },
    #[error("Design '{id}' belongs to someone else")]
    AccessDenied { id: DesignId },
    #[error("Design '{id}' was changed elsewhere (expected revision {expected}, found {actual})")]
    RevisionConflict {
        id: DesignId,
        expected: i64,
        actual: i64,
    },
    #[error("Design '{id}' was already submitted and can no longer be edited")]
    NotEditable { id: DesignId },
    #[error("Invalid design: {}", errors.join("; "))]
    InvalidDocument {
        #[serde(default)]
        errors: Vec<String>,
    },
    #[error("Design name must be 1–120 characters")]
    InvalidName { name: String },
    #[error("Design '{design_id}' still has {} photo(s) not uploaded to the server", asset_ids.len())]
    PendingAssetUploads {
        design_id: DesignId,
        #[serde(default)]
        asset_ids: Vec<AssetId>,
    },
    #[error("Design asset '{asset_id}' not found")]
    AssetNotFound { asset_id: AssetId },
    #[error("Design snapshot '{snapshot_id}' not found")]
    SnapshotNotFound { snapshot_id: DesignSnapshotId },
    #[error("Production profile '{profile_id}' not found")]
    ProfileNotFound { profile_id: ProductionProfileId },
    #[error("Production output '{output_id}' not found")]
    OutputNotFound { output_id: ProductionOutputId },
    #[error("Production output '{output_id}' has no {} file", role.file_slug())]
    OutputFileNotFound {
        output_id: ProductionOutputId,
        role: ProductionFileRole,
    },
    #[error("Design storage is unavailable: {detail}")]
    StorageUnavailable { detail: String },
}

impl DesignError {
    pub fn message(&self) -> String {
        self.to_string()
    }
}

// ── Domain events ───────────────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq)]
pub struct DesignSubmitted {
    pub design_id: DesignId,
    pub artwork_id: ArtworkId,
    pub revision: i64,
    pub occurred_at: Instant,
}

impl DomainEvent for DesignSubmitted {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct DesignSnapshotCreated {
    pub snapshot_id: DesignSnapshotId,
    pub design_id: DesignId,
    pub order_id: OrderId,
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub artwork_id: ArtworkId,
    pub occurred_at: Instant,
}

impl DomainEvent for DesignSnapshotCreated {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct ProductionPdfGenerated {
    pub output_id: ProductionOutputId,
    pub order_id: OrderId,
    pub snapshot_id: DesignSnapshotId,
    pub profile_id: ProductionProfileId,
    pub occurred_at: Instant,
}

impl DomainEvent for ProductionPdfGenerated {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

// ── Inbound ports ───────────────────────────────────────────────────────────

/// Customer-facing design service (Scala `DesignService`).
#[async_trait]
pub trait DesignService: Send + Sync {
    async fn create(&self, cmd: CreateDesignCmd) -> Result<DesignProject, DesignError>;
    async fn save(&self, cmd: SaveDesignCmd) -> Result<DesignProject, DesignError>;
    async fn get(&self, id: &DesignId, requester: &Shopper) -> Result<DesignProject, DesignError>;
    /// Non-archived designs of `owner`, most recently updated first.
    async fn list_by_owner(&self, owner: &Shopper) -> Vec<DesignSummary>;
    async fn rename(
        &self,
        id: &DesignId,
        requester: &Shopper,
        name: &str,
    ) -> Result<DesignProject, DesignError>;
    async fn duplicate(
        &self,
        id: &DesignId,
        new_id: &DesignId,
        requester: &Shopper,
        name: &str,
    ) -> Result<DesignProject, DesignError>;
    /// Drafts are deleted; submitted designs are archived (kept for production, hidden from the owner).
    async fn delete(&self, id: &DesignId, requester: &Shopper) -> Result<(), DesignError>;

    /// Freezes the design as the artwork of a cart/order line (publishes [`DesignSubmitted`]).
    async fn mark_submitted(
        &self,
        id: &DesignId,
        requester: &Shopper,
        artwork_id: &ArtworkId,
    ) -> Result<DesignProject, DesignError>;

    /// Moves every design and owned design asset from `from` (guest) to `to` (signed-in customer). Returns designs
    /// moved.
    async fn transfer_designs(&self, from: &Shopper, to: &Shopper) -> i32;

    /// Staff / production read access (no owner check). Only ever fails with [`DesignError::NotFound`].
    async fn get_for_production(&self, id: &DesignId) -> Result<DesignProject, DesignError>;

    /// Which of `sha256s` are already owned by `owner` (instant deduplication without re-uploading).
    async fn check_assets(
        &self,
        owner: &Shopper,
        sha256s: &[Sha256Digest],
    ) -> BTreeMap<Sha256Digest, DesignAssetRecord>;

    /// Records an uploaded photo asset (bytes already verified & moved to `designs/assets/<sha256>`) and links it to
    /// `cmd.owner`.
    async fn register_asset(
        &self,
        cmd: RegisterDesignAssetCmd,
    ) -> Result<DesignAssetRecord, DesignError>;

    /// An asset owned by `requester` (for cross-device editor loading).
    async fn get_asset(
        &self,
        asset_id: &AssetId,
        requester: &Shopper,
    ) -> Result<DesignAssetRecord, DesignError>;

    /// Opens an asset's bytes for `requester` (owner-checked; never served via public `/api/v1/blobs/`).
    async fn open_asset(
        &self,
        asset_id: &AssetId,
        requester: &Shopper,
    ) -> Result<(DesignAssetRecord, BlobContent), DesignError>;

    /// Freezes an immutable snapshot of `cmd.design_id` for an order line (publishes [`DesignSnapshotCreated`]).
    /// Rejects with [`DesignError::PendingAssetUploads`] if any used photo is still `DeviceOnly`.
    async fn create_snapshot(&self, cmd: CreateSnapshotCmd) -> Result<DesignSnapshot, DesignError>;

    async fn get_snapshot(
        &self,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<DesignSnapshot, DesignError>;

    /// Snapshots of an order, by line index then creation time.
    async fn list_snapshots_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot>;
}

/// Backoffice-only manufacturing PDF orchestration (Scala `DesignProductionService`). Never exposed on the
/// storefront: customers only ever receive low-res proofs.
#[async_trait]
pub trait DesignProductionService: Send + Sync {
    fn list_profiles(&self) -> Vec<ProductionProfile>;
    async fn recommend_profile(
        &self,
        snapshot_id: &DesignSnapshotId,
    ) -> Result<ProductionProfile, DesignError>;

    /// Enqueues a manufacturing PDF generation job (`Queued`) without rendering; picked up by
    /// [`crate::ProductionPdfDispatcher`].
    async fn enqueue(&self, cmd: GenerateProductionPdfCmd)
    -> Result<ProductionOutput, DesignError>;

    /// Generates a manufacturing PDF synchronously (on-demand backoffice generation). Renderer / storage failures
    /// are not errors: the output comes back (and is stored) as `Failed(reason)`.
    async fn generate(
        &self,
        cmd: GenerateProductionPdfCmd,
    ) -> Result<ProductionOutput, DesignError>;

    /// Claims up to `limit` (≥ 1; Scala default [`DEFAULT_PROCESS_LIMIT`]) `Queued` jobs and renders them.
    async fn process_queued(&self, limit: i32) -> ProductionDispatchReport;

    /// Resets `Generating` jobs started before `older_than` back to `Queued` (crash recovery on restart).
    async fn recover_stale_generating(&self, older_than: Instant) -> i32;

    /// Outputs of an order, newest first.
    async fn list_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput>;
    async fn get_output(
        &self,
        output_id: &ProductionOutputId,
    ) -> Result<ProductionOutput, DesignError>;
    async fn open_file(
        &self,
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> Result<(ProductionFile, BlobContent), DesignError>;
}

/// Scala `processQueued(limit: Int = 8)`.
pub const DEFAULT_PROCESS_LIMIT: i32 = 8;

/// The design services built over one adapter family (in-memory or PostgreSQL).
#[derive(Clone)]
pub struct DesignServices {
    pub designs: Arc<dyn DesignService>,
    pub production: Arc<dyn DesignProductionService>,
}
