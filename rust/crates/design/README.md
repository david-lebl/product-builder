# mp-design

Rust port of the **server side** of the `design` context (Design Studio projects, content-addressed photo assets,
immutable checkout snapshots, backoffice manufacturing PDF outputs):

| Rust module | Scala source |
|---|---|
| `model` | `01-c-core` `DesignModel.scala` (+ `ClipartKind` of `Clipart.scala`, the font keys of `FontCatalog.scala`) |
| `api` | `DesignApi.scala`: projects, summaries, asset records, snapshots, commands, `DesignError`, events, service traits, `DesignServices` |
| `production` | `ProductionModel.scala`: `DesignAssetArea` / `ProductionArea`, profiles, outputs, `PdfRenderer` port, `StubPdfRenderer` |
| `validation` | `DesignValidation.scala` |
| `preflight` | `DesignPreflight.scala` |
| `geometry` | the reachable parts of `DesignGeometry.scala` + `CutGeometry.scala` (used by `Placement`, preflight) |
| `presets` | `DesignPresets` + `DesignTemplates.blank` (test/helper use only) |
| `core` | `core/DesignCore.scala`: repository ports, `DesignServiceLive`, `DesignProductionServiceLive`, `ProductionPdfDispatcher` |
| `memory` | `02-o-memory` `DesignMemory` |
| `db` | `02-o-db` `PostgresDesignRepositories` / `DesignDb` (+ `migrations/V1__design.sql`, verbatim) |
| `codecs` | `modules/json/DesignCodecs.scala` (`encode/decode_document`, `encode/decode_project`); the serde derives are the codecs |

Everything public is re-exported at the crate root (`use mp_design::*;`), except the modules `geometry`,
`preflight` (functions), `presets`, `validation`, `codecs`, `memory`, `db`.

## Public API

### Services (`api`)

```rust
#[async_trait]
pub trait DesignService: Send + Sync {
    async fn create(&self, cmd: CreateDesignCmd) -> Result<DesignProject, DesignError>;
    async fn save(&self, cmd: SaveDesignCmd) -> Result<DesignProject, DesignError>;          // optimistic revision
    async fn get(&self, id: &DesignId, requester: &Shopper) -> Result<DesignProject, DesignError>;
    async fn list_by_owner(&self, owner: &Shopper) -> Vec<DesignSummary>;                    // non-archived, newest first
    async fn rename(&self, id: &DesignId, requester: &Shopper, name: &str) -> Result<DesignProject, DesignError>;
    async fn duplicate(&self, id: &DesignId, new_id: &DesignId, requester: &Shopper, name: &str)
        -> Result<DesignProject, DesignError>;
    async fn delete(&self, id: &DesignId, requester: &Shopper) -> Result<(), DesignError>;   // Submitted → Archived
    async fn mark_submitted(&self, id: &DesignId, requester: &Shopper, artwork_id: &ArtworkId)
        -> Result<DesignProject, DesignError>;                                                // publishes DesignSubmitted
    async fn transfer_designs(&self, from: &Shopper, to: &Shopper) -> i32;                   // designs moved (+ asset grants)
    async fn get_for_production(&self, id: &DesignId) -> Result<DesignProject, DesignError>; // only NotFound
    async fn check_assets(&self, owner: &Shopper, sha256s: &[Sha256Digest])
        -> BTreeMap<Sha256Digest, DesignAssetRecord>;
    async fn register_asset(&self, cmd: RegisterDesignAssetCmd) -> Result<DesignAssetRecord, DesignError>;
    async fn get_asset(&self, asset_id: &AssetId, requester: &Shopper) -> Result<DesignAssetRecord, DesignError>;
    async fn open_asset(&self, asset_id: &AssetId, requester: &Shopper)
        -> Result<(DesignAssetRecord, BlobContent), DesignError>;
    async fn create_snapshot(&self, cmd: CreateSnapshotCmd) -> Result<DesignSnapshot, DesignError>; // publishes DesignSnapshotCreated
    async fn get_snapshot(&self, snapshot_id: &DesignSnapshotId) -> Result<DesignSnapshot, DesignError>;
    async fn list_snapshots_by_order(&self, order_id: &OrderId) -> Vec<DesignSnapshot>;     // by line index, created_at
}

#[async_trait]
pub trait DesignProductionService: Send + Sync {                // backoffice only
    fn list_profiles(&self) -> Vec<ProductionProfile>;
    async fn recommend_profile(&self, snapshot_id: &DesignSnapshotId) -> Result<ProductionProfile, DesignError>;
    async fn enqueue(&self, cmd: GenerateProductionPdfCmd) -> Result<ProductionOutput, DesignError>;  // Queued, no render
    async fn generate(&self, cmd: GenerateProductionPdfCmd) -> Result<ProductionOutput, DesignError>; // Ready or Failed(reason)
    async fn process_queued(&self, limit: i32) -> ProductionDispatchReport;   // Scala default: DEFAULT_PROCESS_LIMIT (8)
    async fn recover_stale_generating(&self, older_than: Instant) -> i32;
    async fn list_by_order(&self, order_id: &OrderId) -> Vec<ProductionOutput>;              // newest first
    async fn get_output(&self, output_id: &ProductionOutputId) -> Result<ProductionOutput, DesignError>;
    async fn open_file(&self, output_id: &ProductionOutputId, role: ProductionFileRole)
        -> Result<(ProductionFile, BlobContent), DesignError>;
}

#[derive(Clone)]
pub struct DesignServices { pub designs: Arc<dyn DesignService>, pub production: Arc<dyn DesignProductionService> }
```

Commands (plain structs, no serde): `CreateDesignCmd { id, owner, name, document }`,
`SaveDesignCmd { id, requester, expected_revision: i64, name, document }`,
`RegisterDesignAssetCmd { owner, file_name: NonEmptyString, storage_key: BlobKey, format: FileFormat, size: ByteSize,
sha256, pixel_width: i32, pixel_height: i32 }`,
`CreateSnapshotCmd { snapshot_id, design_id, requester, order_id, line_index: i32, component_key, artwork_id }`,
`GenerateProductionPdfCmd { output_id, snapshot_id, profile_id, requested_by: Option<EmployeeId>,
include_white_underprint: bool }` (`GenerateProductionPdfCmd::new(output, snapshot, profile)` = Scala defaults).

Behaviour notes (identical to Scala): names are trimmed, 1–120 characters (`InvalidName`); documents are
asset-pruned then validated (`InvalidDocument { errors }` with all errors); `save` checks owner → editable (Draft)
→ revision; `rename` bumps the revision even on submitted designs; `transfer_designs` bumps each moved design's
revision; `register_asset` derives the id `img-<sha256[..24]>`, clamps pixel sizes to ≥ 1, and the first record for an
id wins (later registrations only add an ownership grant); `open_asset` maps storage errors to
`StorageUnavailable { detail }` and a missing blob to `AssetNotFound`; `create_snapshot` freezes the pruned document
and refuses `DeviceOnly` photos (`PendingAssetUploads { design_id, asset_ids }`).

### Constructors

```rust
mp_design::memory::services(blobs: Arc<dyn BlobStorage>, events: Option<EventBus>, renderer: Arc<dyn PdfRenderer>)
    -> DesignServices;                                              // Scala DesignMemory.services
mp_design::db::services(db: Database, blobs: Arc<dyn BlobStorage>, events: Option<EventBus>,
    renderer: Arc<dyn PdfRenderer>) -> DesignServices;              // Scala DesignDb.services
mp_design::db::migrations() -> MigrationSet;                        // schema "design", V1__design.sql
```

The Scala default renderer is the stub: pass `StubPdfRenderer::shared()` (or `mp_design::renderer_for(&PdfRendererConfig)`,
which always returns the stub and warns when another engine mode is configured). Repository traits are `pub(crate)`.

### PDF renderer port & production dispatcher (`production`, `core`)

```rust
#[async_trait]
pub trait PdfRenderer: Send + Sync {
    async fn render(&self, req: &RenderProductionPdfRequest) -> Result<Vec<RenderedPdfFile>, String>;
}
pub struct RenderProductionPdfRequest { pub snapshot: DesignSnapshot, pub profile: ProductionProfile,
    pub assets: BTreeMap<AssetId, DesignAssetRecord>, pub include_white_underprint: bool }
pub struct RenderedPdfFile { pub role: ProductionFileRole, pub file_name: NonEmptyString, pub bytes: bytes::Bytes }
pub struct StubPdfRenderer;   // impl PdfRenderer; StubPdfRenderer::shared() -> Arc<dyn PdfRenderer>; render_now(&req)
```

The stub writes one minimal PDF 1.4 per packaging role (`CombinedPdf` → Combined; `SeparatePrintAndCut` → Print + Cut
with `-print` / `-cut` file-name suffixes; `PrintOnly` → Print; `CutOnly` → Cut), named
`<orderId>-<slug(name)>-<profileId>[-role].pdf`, **byte-identical to the Scala stub** (checked against the size and
SHA-256 of the Scala-generated `ProductionFile` fixtures). Rendered files are stored with `MediaType::pdf()` under
`production/<orderId>/<outputId>/<role>.pdf`; a renderer `Err(msg)` or panic → `Failed { reason: msg }`, a storage
failure → `Failed { reason: "Failed to store generated PDF: …" }`; success → `Ready`, files, `completed_at`, and the
`ProductionPdfGenerated` event.

```rust
pub struct ProductionPdfDispatcher;   // Clone
impl ProductionPdfDispatcher {
    pub fn new(service: Arc<dyn DesignProductionService>) -> Self;  // interval 2 s, stale_after 10 min
    pub fn with_interval(self, Duration) -> Self;
    pub fn with_stale_after(self, Duration) -> Self;
    pub async fn recover_once(&self) -> i32;   // requeue Generating jobs older than stale_after
    pub async fn cycle(&self);                 // process_queued(8) + logging, panics caught
    pub async fn run(self) -> Infallible;      // recover_once, then cycle + sleep forever
}
// server: tokio::spawn(ProductionPdfDispatcher::new(services.production.clone()).run());
```

### Key models (wire types; serde = the Scala `DesignCodecs` JSON)

- Document: `DesignDocument { format_version, product: ProductBinding, format: DesignFormat, page_policy: PagePolicy,
  pages: Vec<DesignPage>, assets: Vec<ImageAsset> }` (`CURRENT_FORMAT_VERSION = 1`, `used_asset_ids()`,
  `pending_uploads()`, `prune_assets()` = Scala `DesignOps.pruneAssets`), `DesignPage`, `DesignElement`,
  `ElementContent` (`Text | Image | Shape | Clipart | Calendar`), `Placement`, `Point`, `Fill`, `Stroke`, `TextStyle`,
  `ImageCrop`, `CalendarSpec`, `PageRole`, `BindingGuide`, `CutSpec`, `CutShape`, `ContourSource`, `BorderFill`,
  `VectorPath` / `VectorContour` / `PathSegment`, `ImageAsset`, `AssetStorage`, `ProductBinding`, string enums
  (`named_enum!`, with `name()` / `from_name()`), `Rect` (not wire), `Units`, `FontCatalog::contains`.
- Ids: `ElementId`, `PageId`, `AssetId`, `ProductionProfileId`, `ProductionOutputId` (token: letters/digits/`-_.`,
  ≤ 64), `DesignColor` (lower-case `#rrggbb`, `#abc` expanded; `black()`, `white()`, `ink()`).
- Envelope: `DesignProject` (+ `summary()`, `is_editable()`), `DesignSummary`, `DesignStatus`
  (`Draft {} | Submitted { artwork_id, submitted_at } | Archived {}`), `DesignAssetRecord` (+ `id_for_sha256`),
  `DesignSnapshot`.
- Production: `ProductionProfile` (+ `ProductionProfiles::{all, find, recommend_for, generic_press_pdf_x4,
  mimaki_raster_link, summa_go_sign_combined, summa_go_sign_split, roland_versa_works, onyx_caldera}`),
  `SpotLayerSpec`, `CmykPreview`, `ProductionMarks`, `RipProvider`, `PdfStandard`, `ColorProfile`, `OutputPackaging`,
  `CutRole`, `SpecialInkRole`, `ProductionFileRole` (`file_slug()`), `ProductionFile`, `ProductionOutput`,
  `ProductionOutputStatus` (`Queued {} | Generating {} | Ready {} | Failed { reason }`), `ProductionDispatchReport`
  (not wire), `DesignAssetArea::{asset_key, contains}`, `ProductionArea::{file_key, contains}`.
- Preflight: `IssueSeverity`, `IssueKind` (wire), `DesignIssue`; `preflight::{check(doc, include_upload_state),
  errors, warnings, minimum_dpi}`. Validation: `validation::validate(doc) -> Result<DesignDocument, Vec<String>>`.
- Codecs: `codecs::decode_document(json) -> Result<DesignDocument, String>` (decode + format-version handling +
  validation, errors joined with `"; "`), `encode_document`, `encode_project`, `decode_project`.

### Errors

`DesignError` (wire `{"Case": {…}}`, `message()` = Scala text, all verified against `DesignError.messages.json`):
`NotFound { id }`, `AlreadyExists { id }`, `AccessDenied { id }`, `RevisionConflict { id, expected, actual }`,
`NotEditable { id }`, `InvalidDocument { errors }`, `InvalidName { name }`, `PendingAssetUploads { design_id,
asset_ids }`, `AssetNotFound { asset_id }`, `SnapshotNotFound { snapshot_id }`, `ProfileNotFound { profile_id }`,
`OutputNotFound { output_id }`, `OutputFileNotFound { output_id, role }`, `StorageUnavailable { detail }`.

### Events (`impl mp_shared::DomainEvent`)

`DesignSubmitted { design_id, artwork_id, revision, occurred_at }`,
`DesignSnapshotCreated { snapshot_id, design_id, order_id, line_index, component_key, artwork_id, occurred_at }`,
`ProductionPdfGenerated { output_id, order_id, snapshot_id, profile_id, occurred_at }` — published only when the
services were built with `events: Some(bus)`.

## Wire format notes

All 66 files of `rust/fixtures/design/` round-trip (`tests/fixtures.rs`), `ProductionProfiles::all()` encodes exactly
like the Scala values, and every `DesignError.messages.json` message matches. `f64` geometry is written by serde_json
with a fraction (`10.0`, `-3.0`, `0.25`) exactly like jsoniter. Every field is written (defaults included), `None`
omitted; missing defaulted fields decode to the Scala defaults. `ProductionFileRole` is a bare case-name string;
`Map[CutRole|SpecialInkRole, SpotLayerSpec]` are JSON objects (`BTreeMap`, key order irrelevant). `decode_document`
has no migration steps yet (version 1 is current; any other version fails validation with
`Unsupported format version N`).

## Tests

- `tests/fixtures.rs` — golden fixture round trips, profile values, quirks.
- `tests/core_spec.rs` — port of `DesignCoreSpec` (service, production, preflight, validation, cut geometry) and
  `DesignCodecsSpec`; plus event publication, panicking renderer, dispatcher drain & crash recovery, byte-identical
  stub PDFs. Template documents come from the fixtures (`DesignDocument.json[3..=15]` = `DesignTemplates.all`).
- `src/contract_spec.rs` — `DesignRepositoryContractSpec` against memory and PostgreSQL (Testcontainers).

## Intentionally left out (UI-only, unreachable from server code)

`DesignTemplates` (template catalog; only `blank` + `DesignPresets` are in `presets`), `DesignSvg`, `Clipart` path
data (only the `ClipartKind` enum), `FontCatalog` metadata (faces, weights, CSS — only the key list),
`CalendarMath`, `ContourTracer`, `DesignOps` (only `pruneAssets` → `DesignDocument::prune_assets`), the editor parts
of `DesignGeometry` (`Handle`, resize/rotate/snap, `normalizeAngle`), `CutGeometry.toSvgPathD`, `PageLayouts`,
`DesignPresets.kindLabel`. Their Scala tests (templates, calendar math, contour tracing, SVG rendering, operations,
resize/rotate/snap) are not ported. The real PDF pipeline (`02-o-pdf`, `platform/pdf`) is out of scope.

## Deviations

- `find_by_owner` breaks `updated_at` ties by id (ascending, byte order) in both adapters (Postgres
  `ORDER BY updated_at DESC, id COLLATE "C"`); Scala leaves ties in map / database order. `list_by_owner` re-sorts
  stably and reverses like Scala, so a listing's ties come out by id, descending (the order the Scala transcripts
  recorded). Contract test: `*_owner_listing_breaks_updated_at_ties_by_id`.
- `DesignServiceLive` / `DesignProductionServiceLive` have crate-private constructors (their repository ports are
  `pub(crate)`); build services through `memory::services` / `db::services`.
- `get_for_production` returns `Result<_, DesignError>` (always `NotFound`) instead of the narrowed Scala type.
- `process_queued` takes the limit explicitly (`DEFAULT_PROCESS_LIMIT = 8`); counts are `i32`.
- A renderer panic (Scala defect) is caught and stored as `Failed { reason: <panic message> }`.
- `ProductionPdfDispatcher` is a struct with `run(self) -> Infallible` instead of `loop(...): UIO[Nothing]`.
- In-memory iteration orders that Scala leaves to hash order are deterministic here (e.g. `find_owned_by_sha256s`).
- `presets::blank(kind, page_count)` takes the two `TemplateContext` fields it uses instead of a context.
