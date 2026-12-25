# mp-artwork

Rust port of `modules/artwork` — `01-c-core` (models, `ArtworkService`, preflight, storage policy, staged
uploads), `02-o-memory` (`memory`), `02-o-db` (`db`, migration `V1__artwork.sql` copied verbatim) — and the artwork
encodings of `modules/json/ArtworkCodecs.scala`. Depends on `mp-shared` and `mp-platform-db` only.

| Module | Scala source | Contents |
|---|---|---|
| `model` | `ArtworkApi.scala` (models) | `ArtworkOwner`, `ColorSpace`, `StoredFile`, `AssetFileMetadata`, `ExtractedFileSpecs`, `PreflightRequirement`, `PreflightCheckKind`, `CheckOutcome`, `PreflightCheckResult`, `PreflightReport`, `ArtworkStatus`, `ArtworkSource`, `ArtworkRevision`, `ArtworkSubmissionView`, `Uploader` |
| `uploads` | `ArtworkApi.scala` (staged uploads) | `UploadId`, `UploadOwner`, `UploadPurpose`, `BeginUploadCmd`, `PartNumber`, `UploadParts`, `UploadTarget`, `UploadTicket`, `ReceivedUpload`, `UploadProgress`, `StagingArea`, `FileUpload` |
| `error` | `ArtworkError` | `ArtworkError` + `message()` (= `Display`) |
| `policy` | `ArtworkStoragePolicy` | `ArtworkStoragePolicy` (`Default` = Scala `.default`), `ArtworkTierLimits` |
| `events` | domain events | `ArtworkUploaded`, `ArtworkApproved`, `ArtworkChangesRequested`, `ArtworkRejected` |
| `service` | `trait ArtworkService` | `ArtworkService`, `UploadArtworkCmd`, `UploadRevisionCmd`, `DestinationKey` |
| `core` | `core/ArtworkCore.scala`, `core/StagedUploads.scala` | `ArtworkSubmission` (pub aggregate); crate-private: preflight evaluator, `ArtworkServiceLive`, staged-upload state machine, repository ports |
| `memory` | `ArtworkMemory` | `memory::service(...)` |
| `db` | `ArtworkDb`, `PostgresArtworkRepository` | `db::migrations()`, `db::service(...)`, `db::seed_if_empty(...)` |

Everything listed is re-exported at the crate root (`mp_artwork::ArtworkService`, …).

## Constructors

```rust
// In-memory (showcase / dev): bytes always travel through the API (no direct uploads).
// The files `initial` references must already be in `blobs`.
pub fn memory::service(event_bus: EventBus, blobs: Arc<dyn BlobStorage>, policy: ArtworkStoragePolicy,
                       initial: Vec<ArtworkSubmission>) -> Arc<dyn ArtworkService>;

// PostgreSQL (schema `artwork`). `direct_uploads`: Some when the store presigns client uploads (none today).
pub fn db::migrations() -> mp_platform_db::MigrationSet;
pub fn db::service(db: Database, event_bus: EventBus, blobs: Arc<dyn BlobStorage>, policy: ArtworkStoragePolicy,
                   direct_uploads: Option<Arc<dyn DirectUploads>>) -> Arc<dyn ArtworkService>;
// Demo seeding (Scala `ArtworkDb.seedIfEmpty`): saves the submissions if `artwork.submissions` is empty.
pub async fn db::seed_if_empty(db: &Database, submissions: &[ArtworkSubmission]) -> bool;
```

Seed data: `ArtworkSubmission` is `pub` with serde in the exporter's shape, so
`serde_json::from_str::<Vec<ArtworkSubmission>>(include_str!(".../artwork-submissions.json"))` decodes
`rust/crates/demo-data/data/artwork-submissions.json`; put the files of `artwork-files.json` into the blob store
(`blobs.put(&key, &content_type, mp_shared::blob::stream_of(bytes))`) and pass the list to `memory::service` /
`db::seed_if_empty` (tested in `tests/wire_format.rs`).

## `ArtworkService` (`#[async_trait]`, shared as `Arc<dyn ArtworkService>`)

```rust
async fn begin_upload(&self, cmd: BeginUploadCmd) -> Result<UploadTicket, ArtworkError>;
async fn receive_upload(&self, id: &UploadId, owner: &UploadOwner, part: PartNumber, body: ByteStream)
    -> Result<UploadProgress, ArtworkError>;
async fn purge_expired_uploads(&self) -> i32;
async fn upload(&self, cmd: UploadArtworkCmd) -> Result<ArtworkSubmissionView, ArtworkError>;
async fn upload_revision(&self, cmd: UploadRevisionCmd) -> Result<ArtworkSubmissionView, ArtworkError>;
async fn run_preflight(&self, artwork_id: &ArtworkId, requirement: &PreflightRequirement)
    -> Result<ArtworkSubmissionView, ArtworkError>;
async fn approve(&self, artwork_id: &ArtworkId, operator_id: &EmployeeId, override_warnings_or_failures: bool)
    -> Result<ArtworkSubmissionView, ArtworkError>;            // Scala default override = false
async fn request_changes(&self, artwork_id: &ArtworkId, notes: NonEmptyString) -> Result<ArtworkSubmissionView, ArtworkError>;
async fn reject(&self, artwork_id: &ArtworkId, operator_id: &EmployeeId, reason: NonEmptyString)
    -> Result<ArtworkSubmissionView, ArtworkError>;
async fn reassign_owner(&self, artwork_id: &ArtworkId, new_owner: ArtworkOwner) -> Result<ArtworkSubmissionView, ArtworkError>;
async fn copy_draft(&self, source_id: &ArtworkId, new_id: &ArtworkId) -> Result<ArtworkSubmissionView, ArtworkError>;
async fn delete_draft(&self, artwork_id: &ArtworkId) -> Result<(), ArtworkError>;
async fn transfer_drafts(&self, from: &Shopper, to: &Shopper) -> i32;   // drafts moved (+ unclaimed uploads)
async fn claim_design_asset_upload(&self, upload_id: &UploadId, owner: &UploadOwner,
    destination_key: DestinationKey<'_>) -> Result<(NonEmptyString, StoredFile), ArtworkError>;
async fn attach_design_snapshot(&self, artwork_id: &ArtworkId, snapshot_id: &DesignSnapshotId)
    -> Result<ArtworkSubmissionView, ArtworkError>;
async fn get_by_id(&self, artwork_id: &ArtworkId) -> Result<ArtworkSubmissionView, ArtworkError>; // only NotFound
async fn list_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmissionView>;

pub type DestinationKey<'a> = &'a (dyn Fn(&Sha256Digest) -> Result<BlobKey, BlobError> + Send + Sync);
// e.g. svc.claim_design_asset_upload(&id, &owner, &|sha| BlobKey::new(format!("designs/assets/{sha}"))).await
```

Commands (plain structs, all fields `pub`; Scala defaults noted):

- `BeginUploadCmd { owner: UploadOwner, purpose: UploadPurpose, file_name: NonEmptyString, size: ByteSize, uploader: Uploader }`
- `UploadArtworkCmd { artwork_id, owner: ArtworkOwner, component_key, file: FileUpload, extracted_specs, requirement: Option<PreflightRequirement>, uploader, uploaded_by: UploadOwner, version_index: i32 /* 1 */, source: ArtworkSource /* Default = CustomerUpload */ }`
- `UploadRevisionCmd { artwork_id, file: FileUpload, extracted_specs, requirement: Option<_>, uploader, uploaded_by }`

## Upload protocol & types

1. `begin_upload` checks size (`Empty` → `FileRejected{Empty}`, over `policy.max_file_bytes(purpose, uploader)` →
   `FileTooLarge`) and the open-upload cap (`TooManyOpenUploads`), returns
   `UploadTicket { id: UploadId /* upl_<32 hex> */, target: UploadTarget, size, expires_at }` with
   `UploadTarget::ThroughApi { part_size }` (or `Direct { request: PresignedRequest }` with direct uploads).
2. The client sends `UploadParts::new(size, part_size)` parts `0..count` (`PartNumber`, 0-based) — the HTTP layer
   streams each request body as a `mp_shared::ByteStream` into `receive_upload`. Each part is streamed straight into
   the blob store (`staging/<id>.part<n>`, held to its exact size; part 0 format-sniffed); the last part assembles
   them, streaming, into `staging/<id>` while verifying the whole file (a one-part upload is just moved). Answers
   `UploadProgress::PartStored { id, next }` or `UploadProgress::Complete { upload: ReceivedUpload { id, file_name, content: VerifiedContent } }`.
   Replaying the last part after completion answers `Complete` again. Nothing is buffered beyond what
   `ContentIngest` does (SVG up to `max_svg_bytes`).
3. `upload` / `upload_revision` / `claim_design_asset_upload` claim the uploads (`FileUpload { original, preview: Option }`;
   `FileUpload::new(id)`, `FileUpload::with_preview(o, p)`), moving bytes to `artwork/<artworkId>/r<rev>-<uploadId>`
   (design assets: `destination_key(sha256)`, deduplicated). A failure (or panic in the repository) moves the
   bytes back; the upload stays claimable.

Helpers: `PartNumber::{new, unchecked, parse, below, value, next, FIRST}`; `UploadParts::{count, all, is_last,
offset_of, size_of}`; `StagingArea::{FOLDER, contains(&BlobKey)}` (the blob download route must refuse these keys);
`UploadId::{new, unchecked, random, value}`; `UploadOwner::{shopper, staff}`; `UploadPurpose`
(`Original | Preview | DesignAsset`, `name()/from_name()`); `Uploader` (`Standard | B2b | Staff`).

## Policy

`ArtworkStoragePolicy { allowed_formats, preview_formats: Vec<FileFormat>, max_preview_bytes, max_svg_bytes,
upload_ttl: chrono::Duration, max_open_uploads: i32, upload_part_size, standard, b2b: ArtworkTierLimits {
max_file_bytes, max_revisions_per_artwork: i32 } }`. `ArtworkStoragePolicy::default()`: originals PDF/TIFF/PNG/JPEG/SVG,
previews & design assets PNG/JPEG/WebP/SVG, preview 2 MiB, SVG 5 MiB, TTL 24 h, 20 open uploads, parts 8 MiB,
standard 50 MiB / 10 revisions, B2B 100 MiB / 25. Methods: `max_file_bytes(purpose, uploader)`,
`revision_cap(uploader) -> Option<i32>`, `content_rules(purpose, declared) -> ContentRules`.

## Events (`impl mp_shared::DomainEvent`, `Debug + Clone + PartialEq`)

- `ArtworkUploaded { artwork_id, owner: ArtworkOwner, component_key, revision_number: i32, occurred_at }` — upload,
  revision, and `copy_draft` (revision 1)
- `ArtworkApproved { artwork_id, owner, approved_by: EmployeeId, occurred_at }`
- `ArtworkChangesRequested { artwork_id, owner, component_key, notes: NonEmptyString, occurred_at }`
- `ArtworkRejected { artwork_id, owner, component_key, rejected_by: EmployeeId, reason: NonEmptyString, occurred_at }`

## Errors

`ArtworkError` (serde wrapped `{"Case": {…}}`, `message()` = Scala text, verified against
`fixtures/artwork/ArtworkError.messages.json`): `NotFound{id}`, `InvalidVersionIndex{version_index}`,
`CannotApproveFailedPreflight{id}`, `AlreadyFinalized{id,status}`, `CannotDeleteNonDraft{id,owner}`,
`TooManyRevisions{id,max}`, `NotADraft{id,owner}`, `FileRejected{reason: ContentRejection}`, `FileTooLarge{size,max}`,
`UploadNotFound{id}`, `UploadExpired{id}`, `UploadNotReceived{id}`, `UploadAlreadyReceived{id}`,
`UploadTransferMismatch{id}`, `TooManyOpenUploads{max}`, `UnexpectedPart{id,part,expected}`,
`UploadPurposeMismatch{id,expected}`, `StorageUnavailable{detail}`. `Display` of `ArtworkOwner` / `ArtworkStatus` /
`UploadOwner` reproduces the Scala `toString`s embedded in messages.

## Wire format notes

- `PreflightRequirement.allowed_color_spaces` is an `IndexSet` (Scala `Set` insertion order); a missing **or empty**
  array decodes to the default `["CMYK","Grayscale","CMYKWithSpot"]` (fixtures quirk #2).
- `UploadProgress`, `BeginUploadCmd`, the commands and `ArtworkStoragePolicy` have no Scala codec and no serde
  (`Uploader` / `UploadPurpose` serialize as strings via `named_enum!`).
- `ArtworkSubmission` serde = the exporter-derived codec (demo data only).

## Tests

`cargo test -p mp-artwork` (59 tests): `src/tests/domain_spec.rs` = every scenario of `ArtworkDomainSpec` (+ design
asset claim, snapshot attach), `src/tests/contract_spec.rs` = `ArtworkRepositoryContractSpec` run against memory
and PostgreSQL (+ `seed_if_empty`, a Postgres end-to-end service run), `tests/wire_format.rs` = round trip of every
`fixtures/artwork/*.json`, the messages file, and the demo data (decode, round trip, seeding with the real files).

## Deviations from Scala

- Method names snake_case; ids/owners are passed by reference, commands/values by value; counts are `i32`.
- `get_by_id` returns `Result<_, ArtworkError>` (always `NotFound` on error) instead of the narrowed
  `IO[ArtworkError.NotFound, _]`.
- `ArtworkSubmission` is `pub` (Scala `private[artwork]`) so seed data can be passed in; repository ports, the
  staged-upload state machine and `ArtworkServiceLive` stay `pub(crate)`.
- ZIO defects → panics. `cleaningUp` catches a panic (e.g. a failing repository save), runs the compensation, then
  resumes the panic. Cancellation (dropping the future) cannot run async compensation, unlike ZIO `onError` on
  interruption; such an upload stays `Claiming` until purged.
- `ArtworkStoragePolicy.uploadTtl` is a `chrono::Duration`; `UploadId::random` uses `uuid` v4 (OS RNG).
- The in-memory repository lists by owner in id order (BTreeMap), like the PostgreSQL adapter (Scala: map order).
- Preflight messages print decimals with `toPlainString` semantics (Scala `BigDecimal.toString` would switch to
  scientific notation only for extreme scales).
