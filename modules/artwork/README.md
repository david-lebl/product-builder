# `modules/artwork` — Artwork Submissions, Prepress Preflight & Staged Uploads

Bounded context managing customer and staff artwork submissions, immutable revision histories, prepress preflight evaluation, storage policy enforcement, and staged part-based binary uploads into `BlobStorage`.

For historical design rationale and security analysis, see:
- [docs/archive/artwork-storage-limits.md](../../docs/archive/artwork-storage-limits.md)
- [docs/archive/artwork-upload-streaming.md](../../docs/archive/artwork-upload-streaming.md)

---

## Module Boundaries

| Module | Platform | Role & Dependencies |
|---|---|---|
| `modules/artwork/01-c-core` | JVM + JS | Pure domain & ports (`modules/shared` only): `ArtworkService`, `ArtworkSubmissionView`, `ArtworkRevision`, `ArtworkStoragePolicy`, `PreflightRequirement` / `PreflightReport`, staged upload protocol (`BeginUploadCmd`, `UploadTicket`, `UploadParts`, `UploadProgress`, `FileUpload`, `StagingArea`), and core implementation (`ArtworkCore`, `StagedUploads`). |
| `modules/artwork/02-o-db` | JVM | PostgreSQL `artwork` schema (`V1__artwork.sql`: `staged_uploads`, `submissions`, `revisions`, `preflight_checks`) and `PostgresArtworkRepository`. |
| `modules/artwork/02-o-memory` | JVM + JS | In-memory (`AtomicRef`) repositories + `ArtworkMemory` constructors; reference adapter for `ArtworkRepositoryContractSpec`. |

Binary storage itself lives behind the cross-platform `BlobStorage` port in `modules/shared`, implemented on the JVM by `LocalFileBlobStorage` and `GcsBlobStorage` in `platform/blob`.

---

## Capabilities & Lifecycle

### Ownership & Revisions
- **Ownership (`ArtworkOwner`)** — Drafts belong to `ArtworkOwner.Draft(shopper: Shopper)` (either `Guest` or signed-in `Customer`). Signing in moves drafts and unclaimed staged uploads via `transferDrafts(from, to)`. Checkout transfers ownership to `ArtworkOwner.OrderLineRef(orderId, lineIndex)` via `reassignOwner` (enforcing `NotADraft` if already attached to an order).
- **Immutable revisions** — Each upload appends an `ArtworkRevision(revisionNumber, file, extractedSpecs, preflight, uploadedAt)` without overwriting or renumbering previous revisions.
- **Source tracking (`ArtworkSource`)** — Distinguishes `CustomerUpload` from `DesignStudio(designId, snapshotId)` (where the artwork file is a low-res customer proof and backoffice generates manufacturing PDFs from the frozen snapshot).

### Prepress Preflight & Review
- **Preflight (`PreflightRequirement` → `PreflightReport`)** — Evaluates `ExtractedFileSpecs` across `Resolution`, `Bleed`, `TrimDimensions` (with tolerance), `ColorSpace`, `PageCount`, `FontEmbedding`, and `Transparency`, producing `Passed`, `Warning`, or `Failed` check results.
- **Review state machine (`ArtworkStatus`)** — Transitions from `Uploaded` → `PreflightPassed` / `PreflightFailed` → `ChangesRequested(notes)` / `Rejected(reason)` / `OperatorApproved(approvedBy, approvedAt)`. Approving a failed preflight requires explicit `overrideWarningsOrFailures = true`. Publishes `ArtworkUploaded`, `ArtworkApproved`, `ArtworkChangesRequested`, and `ArtworkRejected` on `EventBus`.

---

## `ArtworkStoragePolicy`

Configured in code (`ArtworkStoragePolicy.default` in `ArtworkApi.scala`) so the API server and static demo share one policy:

- **Content-sniffed formats** — Formats are detected from magic bytes (`FileFormat.sniff` / `ContentIngest`), never trusted from client MIME headers. Archives are not a `FileFormat` and cannot be enabled.
  - `Original`: `Pdf`, `Tiff`, `Png`, `Jpeg`, `Svg`
  - `Preview` & `DesignAsset`: `Png`, `Jpeg`, `Webp`, `Svg`
- **Size & revision tiers (`Uploader`)**:
  - `Standard` (guests & individual customers): **50 MiB** max original, **10** max revisions/artwork.
  - `B2b` (active business/agency customers): **100 MiB** max original, **25** max revisions/artwork.
  - `Staff` (prepress): largest original limit (**100 MiB**), **no** revision cap.
- **Safety & staging limits**:
  - `maxPreviewBytes`: **2 MiB**
  - `maxSvgBytes`: **5 MiB** (SVG is buffered for whole-document safety checks; all other formats stream)
  - `uploadPartSize`: **8 MiB** (bounds every HTTP upload request body)
  - `uploadTtl`: **24 hours** (cleaned up via `purgeExpiredUploads`)
  - `maxOpenUploads`: **20** unexpired uploads per `UploadOwner` (`TooManyOpenUploads`)

---

## Staged Part-Based Streaming Upload Protocol

Artwork bytes never travel as base64 `data:` URLs inside JSON. Every upload (print originals, thumbnails, and Design Studio photo assets) uses one two-phase protocol:

1. **Begin (`beginUpload`)** — Client announces `BeginUploadCmd(owner, purpose, fileName, size, uploader)`. The server validates the size limit and open-upload cap up front and returns an `UploadTicket(id, target, size, expiresAt)` with a 122-bit random `UploadId` (`upl_<32 hex>`) and `UploadTarget.ThroughApi(partSize)` (or `UploadTarget.Direct(presignedRequest)`).
2. **Transfer (`PUT <bff>/uploads/{id}/parts/{n}` → `receiveUpload`)** — Client slices the file using `UploadParts(total, partSize)` and streams raw `application/octet-stream` parts (`0 until count`) in order.
   - `ContentIngest` verifies exact part sizes, sniffs the format on part 0, computes SHA-256 incrementally, and checks SVG safety.
   - **One-part fast path**: single-part uploads are verified in full while streaming and promoted by `move` with no re-read.
   - **Multi-part assembly**: parts land at `staging/<id>.part<n>` and are assembled + verified into `staging/<id>` on the last part.
   - **Compare-and-set concurrency**: `StagedUploadRepository.transition(id, from, to)` guards every state change (`Receiving(next)` → `Received(content)` → `Claiming(content)` → deleted on claim). Retrying the last part after a lost network response replays `UploadProgress.Complete` idempotently.
3. **Claim (`FileUpload(original, preview)`)** — `upload`, `uploadRevision`, or `claimDesignAssetUpload` verifies ownership and purpose, reserves the staged upload (`Claiming`), moves the verified bytes from `staging/` to the final key, and records the submission/asset. On any failure, bytes are moved back and the upload returns to `Received` so the claim can be retried cleanly.

---

## `BlobStorage` Keys (Never URLs)

- Aggregates store `StoredFile(key: BlobKey, format: FileFormat, size: ByteSize, sha256: Sha256Digest)` — **never** persisted URLs.
- Download URLs are derived at read time (`BlobPaths.download(key)` in HTTP/UI layers).
- `StagingArea` (`staging/...`, matched case-insensitively) holds unverified client bytes and is never served by the blob download route.
- `copyDraft` uses server-side `BlobStorage.copy` instead of buffering bytes through the JVM heap.

---

## Known Remaining Follow-Ups

Phase 0 security controls and staged streaming uploads are implemented; the following items from the archived analyses remain open:

- **Blob ledger & quotas**: per-shopper, per-customer, and global storage quotas backed by a dedicated blob ledger table.
- **Retention sweeper & tombstones**: automated expiry of abandoned drafts, cancelled/completed order originals, and superseded revisions (with `LegalHold` override and purged-file tombstones).
- **Authorized / signed download URLs**: replacing public `/api/v1/blobs/<key>` reads with short-lived HMAC-signed or GCS V4-signed URLs.
- **Direct-to-GCS uploads**: wiring `UploadTarget.Direct` to GCS V4-signed create-only (`x-goog-if-generation-match: 0`) resumable URLs so large B2B files bypass app bandwidth (the core `UploadTransfer.Direct` state machine and `staging/<id>.claimed` isolation are already in place).

---

## Key Paths

- Public API, policy & staged-upload models: `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/ArtworkApi.scala`
- Core service & preflight: `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/core/ArtworkCore.scala`
- Staged upload state machine & repository port: `modules/artwork/01-c-core/src/main/scala/mpbuilder/artwork/core/StagedUploads.scala`
- PostgreSQL adapter & schema: `modules/artwork/02-o-db/src/main/scala/mpbuilder/artwork/db/PostgresArtworkRepository.scala`, `modules/artwork/02-o-db/src/main/resources/db/migration/artwork/V1__artwork.sql`
- In-memory adapter: `modules/artwork/02-o-memory/src/main/scala/mpbuilder/artwork/memory/ArtworkMemory.scala`
- Shared blob port & ingest rules: `modules/shared/src/main/scala/mpbuilder/shared/`

---

## Testing

```bash
# Core domain, preflight, policy & staged upload specs
./mill 'modules.artwork.01-c-core.jvm.test'

# In-memory vs PostgreSQL repository contract tests (requires Docker/Podman or TEST_DATABASE_URL)
./mill 'modules.artwork.02-o-db.test'
```
