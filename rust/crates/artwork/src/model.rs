//! Public artwork models (Scala `ArtworkApi.scala`, "Public Models" section) and their wire encodings
//! (`modules/json/ArtworkCodecs.scala`).

use std::fmt;

use chrono::{DateTime, SecondsFormat, Utc};
use indexmap::IndexSet;
use serde::{Deserialize, Deserializer, Serialize};

use mp_shared::time::Instant;
use mp_shared::{
    ArtworkId, BlobKey, ByteSize, ComponentKey, DesignId, DesignSnapshotId, Dimension2D,
    EmployeeId, FileFormat, NonEmptyString, NonNegativeMm, OrderId, Sha256Digest, Shopper,
};

/// `Instant.toString` (for the Scala `toString`s embedded in messages).
pub(crate) fn instant_string(at: &Instant) -> String {
    at.to_rfc3339_opts(SecondsFormat::AutoSi, true)
}

/// Scala `Shopper.toString`: `Guest(guest-1)` / `Customer(cust-1)`.
pub(crate) fn shopper_string(shopper: &Shopper) -> String {
    format!("{}({})", shopper.kind(), shopper.reference())
}

/// A draft belongs to the shopper who uploaded it until checkout moves it to the order line it was ordered with.
/// JSON: `{"Draft": {"shopper": …}}` / `{"OrderLineRef": {"orderId": "ord-1", "lineIndex": 0}}`.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ArtworkOwner {
    Draft { shopper: Shopper },
    OrderLineRef { order_id: OrderId, line_index: i32 },
}

impl ArtworkOwner {
    pub fn draft(shopper: Shopper) -> ArtworkOwner {
        ArtworkOwner::Draft { shopper }
    }

    pub fn order_line(order_id: OrderId, line_index: i32) -> ArtworkOwner {
        ArtworkOwner::OrderLineRef {
            order_id,
            line_index,
        }
    }

    pub fn is_draft(&self) -> bool {
        matches!(self, ArtworkOwner::Draft { .. })
    }
}

/// Scala `toString`: `Draft(Guest(guest-7))`, `OrderLineRef(ord-1,0)`.
impl fmt::Display for ArtworkOwner {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ArtworkOwner::Draft { shopper } => write!(f, "Draft({})", shopper_string(shopper)),
            ArtworkOwner::OrderLineRef {
                order_id,
                line_index,
            } => write!(f, "OrderLineRef({order_id},{line_index})"),
        }
    }
}

mp_shared::named_enum! {
    /// JSON: the case name (`"CMYK"`).
    pub enum ColorSpace { CMYK, RGB, Grayscale, SpotPantone, CMYKWithSpot }
}

/// One verified file in `BlobStorage`: the format detected from its content (never the client's claim), its exact
/// size and SHA-256. Never a URL — download links are derived from `key` at read time by the HTTP / UI layers.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct StoredFile {
    pub key: BlobKey,
    pub format: FileFormat,
    pub size: ByteSize,
    pub sha256: Sha256Digest,
}

/// The files of one revision: the print original and an optional separate (lightweight) preview image.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AssetFileMetadata {
    pub file_name: NonEmptyString,
    pub original: StoredFile,
    pub preview: Option<StoredFile>,
}

impl AssetFileMetadata {
    /// What to show as a thumbnail: the dedicated preview, else the original itself.
    pub fn preview_or_original(&self) -> &StoredFile {
        self.preview.as_ref().unwrap_or(&self.original)
    }

    /// Every stored object of this revision.
    pub fn stored_files(&self) -> Vec<&StoredFile> {
        std::iter::once(&self.original)
            .chain(self.preview.as_ref())
            .collect()
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExtractedFileSpecs {
    pub resolution_dpi: i32,
    pub trim_size: Dimension2D,
    pub bleed: NonNegativeMm,
    pub color_space: ColorSpace,
    pub page_count: i32,
    pub fonts_embedded: bool,
    #[serde(default)]
    pub has_unflattened_transparency: bool,
}

/// Print-readiness contract owned by `artwork` (decoupled from `catalog` via ACL translation).
///
/// `allowed_color_spaces` is a Scala `Set`: kept in insertion (decode) order, which is the order Scala iterates
/// (and writes) sets of up to four elements in. A missing **or empty** JSON array decodes to the default set
/// (jsoniter returns the field default for an empty collection).
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PreflightRequirement {
    pub expected_trim_size: Dimension2D,
    #[serde(default = "PreflightRequirement::default_tolerance")]
    pub dimension_tolerance_mm: NonNegativeMm,
    pub required_bleed: NonNegativeMm,
    #[serde(default = "PreflightRequirement::default_min_resolution")]
    pub min_resolution_dpi: i32,
    pub expected_page_count: Option<i32>,
    #[serde(
        default = "PreflightRequirement::default_color_spaces",
        deserialize_with = "color_spaces_or_default"
    )]
    pub allowed_color_spaces: IndexSet<ColorSpace>,
    #[serde(default = "default_true")]
    pub require_embedded_fonts: bool,
}

fn default_true() -> bool {
    true
}

fn color_spaces_or_default<'de, D: Deserializer<'de>>(
    d: D,
) -> Result<IndexSet<ColorSpace>, D::Error> {
    let set = IndexSet::<ColorSpace>::deserialize(d)?;
    Ok(if set.is_empty() {
        PreflightRequirement::default_color_spaces()
    } else {
        set
    })
}

impl PreflightRequirement {
    /// The requirement with every Scala default: ±1 mm, 300 DPI, any page count, CMYK / Grayscale / CMYK+spot,
    /// embedded fonts.
    pub fn new(expected_trim_size: Dimension2D, required_bleed: NonNegativeMm) -> Self {
        PreflightRequirement {
            expected_trim_size,
            dimension_tolerance_mm: Self::default_tolerance(),
            required_bleed,
            min_resolution_dpi: Self::default_min_resolution(),
            expected_page_count: None,
            allowed_color_spaces: Self::default_color_spaces(),
            require_embedded_fonts: true,
        }
    }

    pub fn default_tolerance() -> NonNegativeMm {
        NonNegativeMm::unchecked_int(1)
    }

    pub fn default_min_resolution() -> i32 {
        300
    }

    pub fn default_color_spaces() -> IndexSet<ColorSpace> {
        [
            ColorSpace::CMYK,
            ColorSpace::Grayscale,
            ColorSpace::CMYKWithSpot,
        ]
        .into_iter()
        .collect()
    }
}

mp_shared::named_enum! {
    pub enum PreflightCheckKind { Resolution, Bleed, TrimDimensions, ColorSpace, PageCount, FontEmbedding, Transparency }
}

/// JSON: `{"Passed": {}}`, `{"Warning": {"detail": "…"}}`, `{"Failed": {"detail": "…"}}`.
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum CheckOutcome {
    Passed {},
    Warning { detail: String },
    Failed { detail: String },
}

impl CheckOutcome {
    pub fn is_failed(&self) -> bool {
        matches!(self, CheckOutcome::Failed { .. })
    }

    pub fn is_warning(&self) -> bool {
        matches!(self, CheckOutcome::Warning { .. })
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub struct PreflightCheckResult {
    pub kind: PreflightCheckKind,
    pub outcome: CheckOutcome,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PreflightReport {
    #[serde(default)]
    pub checks: Vec<PreflightCheckResult>,
    pub evaluated_at: Instant,
}

impl PreflightReport {
    pub fn has_failures(&self) -> bool {
        self.checks.iter().any(|c| c.outcome.is_failed())
    }

    pub fn has_warnings(&self) -> bool {
        !self.has_failures() && self.checks.iter().any(|c| c.outcome.is_warning())
    }

    pub fn is_clean_pass(&self) -> bool {
        self.checks
            .iter()
            .all(|c| c.outcome == CheckOutcome::Passed {})
    }
}

/// JSON: wrapped (`{"Uploaded": {}}`, `{"OperatorApproved": {"approvedBy": "emp-1", "approvedAt": "…"}}`).
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ArtworkStatus {
    Uploaded {},
    PreflightPassed {},
    PreflightFailed {},
    ChangesRequested {
        notes: NonEmptyString,
    },
    OperatorApproved {
        approved_by: EmployeeId,
        approved_at: Instant,
    },
    Rejected {
        reason: NonEmptyString,
    },
}

impl ArtworkStatus {
    /// The case name (`"OperatorApproved"`), as stored in the `status` column.
    pub fn name(&self) -> &'static str {
        match self {
            ArtworkStatus::Uploaded {} => "Uploaded",
            ArtworkStatus::PreflightPassed {} => "PreflightPassed",
            ArtworkStatus::PreflightFailed {} => "PreflightFailed",
            ArtworkStatus::ChangesRequested { .. } => "ChangesRequested",
            ArtworkStatus::OperatorApproved { .. } => "OperatorApproved",
            ArtworkStatus::Rejected { .. } => "Rejected",
        }
    }
}

/// Scala `toString`: `Uploaded`, `ChangesRequested(notes)`, `OperatorApproved(emp-1,2025-02-19T23:50:00Z)`.
impl fmt::Display for ArtworkStatus {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            ArtworkStatus::ChangesRequested { notes } => write!(f, "ChangesRequested({notes})"),
            ArtworkStatus::OperatorApproved {
                approved_by,
                approved_at,
            } => write!(
                f,
                "OperatorApproved({approved_by},{})",
                instant_string(approved_at)
            ),
            ArtworkStatus::Rejected { reason } => write!(f, "Rejected({reason})"),
            other => f.write_str(other.name()),
        }
    }
}

/// Where this artwork originated.
///
/// - `CustomerUpload`: customer uploaded their own print file directly.
/// - `DesignStudio`: created in Design Studio; the artwork's file is only a low-res customer proof/preview, while
///   backoffice generates manufacturing PDF(s) from the frozen `snapshot_id` via `DesignProductionService`.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ArtworkSource {
    CustomerUpload {},
    DesignStudio {
        design_id: DesignId,
        snapshot_id: Option<DesignSnapshotId>,
    },
}

impl Default for ArtworkSource {
    fn default() -> Self {
        ArtworkSource::CustomerUpload {}
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtworkRevision {
    pub revision_number: i32,
    pub file: AssetFileMetadata,
    pub extracted_specs: ExtractedFileSpecs,
    pub preflight: Option<PreflightReport>,
    pub uploaded_at: Instant,
}

fn epoch() -> Instant {
    DateTime::<Utc>::UNIX_EPOCH
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtworkSubmissionView {
    pub id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub version_index: i32,
    pub status: ArtworkStatus,
    pub latest_revision: ArtworkRevision,
    pub revision_count: i32,
    #[serde(default)]
    pub revisions: Vec<ArtworkRevision>,
    #[serde(default = "epoch")]
    pub created_at: Instant,
    #[serde(default)]
    pub source: ArtworkSource,
}

impl ArtworkSubmissionView {
    pub fn all_revisions(&self) -> Vec<&ArtworkRevision> {
        if self.revisions.is_empty() {
            vec![&self.latest_revision]
        } else {
            self.revisions.iter().collect()
        }
    }
}

mp_shared::named_enum! {
    /// Who uploads a file; picks the file size limit and revision cap from the
    /// [`ArtworkStoragePolicy`](crate::ArtworkStoragePolicy). `Standard` = guests and individual customers, `B2b` =
    /// active business / agency customers, `Staff` = prepress staff (the largest file limit, no revision cap).
    /// (No Scala codec; the string encoding is a convenience.)
    pub enum Uploader { Standard, B2b, Staff }
}
