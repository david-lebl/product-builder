# Streaming Artwork Uploads (binary transport, progress, streaming blob storage)

**Status:** Option B implemented (2026-12-07) as staged uploads in parts (see
[backend-persistence-and-http-api.md §6](../backend-persistence-and-http-api.md) for the protocol and the upload
client). The code sketches below are the original analysis, not the implementation.
**Related:** [artwork-storage-limits.md](artwork-storage-limits.md) (policy, quotas, signed URLs — phase 1),
[backend-persistence-and-http-api.md](../backend-persistence-and-http-api.md).

**Goal:** artwork bytes no longer travel as base64 `data:` URLs inside JSON; the browser shows real upload
progress (and can cancel); the server streams bytes straight into `LocalFileBlobStorage` / `GcsBlobStorage`
with constant memory, validating format, size and checksum on the fly.

---

## 1. How it works today

| Step | Where | What happens |
|---|---|---|
| Pick / drop file | `BrowserGlue.installArtworkFileBridge` → `processFile` | `FileReader.readAsDataURL(file)`; the whole file becomes a base64 string used as **both** `downloadUrl` and `previewUrl` (images are also decoded once by an `Image` probe for pixel size) |
| Send | `ApiCaller.json` → `PlatformHttpTransport` (`window.fetch`) | The data URL is embedded in `DraftArtworkRequest` / `OrderLineArtworkRequest` / `ArtworkUploadPayload` / `StaffArtworkUploadPayload` JSON. `fetch` exposes **no upload progress** |
| Receive | `StorefrontRoutes` / `BackofficeRoutes` `.request(_.bodyJson[…])` | kyo-http buffers the whole body (`maxContentLength = policy.maxUploadRequestBytes` ≈ 136 MiB) and decodes JSON into a `String` |
| Ingest | `ArtworkServiceLive.storing` → `BlobIngest.ingest` | `DataUrl.decode` (base64 → `Array[Byte]` → `Chunk`), `FileFormat.sniff`, SVG check, `blobs.put(key, Chunk[Byte], mime)` |
| Store | `LocalFileBlobStorage.put` / `GcsBlobStorage.put` | `Sha256.hex(bytes.toArray)` (copy), `Files.write(tmp, bytes.toArray)` (copy) / `storage.create(blobInfo, bytes.toArray)` (copy, single non-resumable request) |
| Download | `SystemRoutes` `GET /api/v1/blobs/<key>` | `blobs.get` reads the **whole** object into memory (`Files.readAllBytes` / `blob.getContent()`), then `Span.from(c.bytes.toArray)` (copy) |
| Copy draft | `ArtworkServiceLive.copyDraft` | `get` + `put` — full download + re-upload through the JVM heap |

### 1.1 Problems

1. **Memory amplification.** One 100 MiB B2B upload costs roughly: browser ≈ 133 MiB base64 string (UTF-16 in JS ⇒
   ~266 MB) + the JSON string again; server ≈ 133 MiB buffered body + 133 MiB JSON `String` + 100 MiB decoded array +
   `Chunk` + 2–3 `toArray` copies ⇒ **~5–7× the file size of heap per in-flight upload**. A handful of concurrent B2B
   uploads can OOM a small instance.
2. **Global body limit is huge.** `maxContentLength` is raised to ~136 MiB for **every** route (login, cart, search…),
   because kyo-http's limit is server-wide. Any JSON endpoint will buffer 136 MiB from an anonymous client.
3. **No progress, no cancel.** `fetch` has no upload progress events; the UI can only show an indeterminate spinner
   during a minutes-long request.
4. **33 % wire overhead** from base64, plus the client reads the whole file into memory before sending a byte.
5. **GCS single-shot upload.** `storage.create(info, bytes)` is one non-resumable request with the whole array; no
   retry of partial progress.
6. **Downloads proxy whole files through the heap**, and `copyDraft` round-trips the bytes through the JVM.
7. **Security (pre-existing, related):** `/api/v1/blobs/<key>` is **unauthenticated** and keys are **predictable**
   (`artwork/art-<sequential n>/r1-<fileName>`, `ArtworkServiceLive.storageKey`). Anyone can enumerate customer
   print files. The stored `publicUrl` is also persisted into `AssetFileMetadata.downloadUrl`, freezing the URL scheme
   in the database.
8. **Deployment ceiling:** if the API ever runs on Google Cloud Run (HTTP/1), requests are capped at 32 MiB, below the
   50 / 100 MiB policy limits. Direct-to-GCS uploads (§4) avoid this.

### 1.2 kyo-http 1.0.0-RC7 capabilities (verified in the sources jar)

| Feature | Verdict |
|---|---|
| `.request(_.bodyStream)` → `Stream[Span[Byte], Async]` | ✅ Use it. Documented: *"Streaming request bodies are not subject to [`maxContentLength`]"* — so we must enforce the size cap ourselves. **Correction (verified in `UnsafeServerDispatch` while implementing):** only `Transfer-Encoding: chunked` bodies stream; a `Content-Length` body (what browsers send) is buffered whole even on `bodyStream` routes and refused before routing when over `maxContentLength` — so the limit stays at the largest upload (`ApiHttpServer.maxRequestBytes`) |
| `.request(_.bodyMultipart)` / `bodyMultipartStream` | ❌ **Not binary-safe.** `RouteUtil.parseMultipartStream`/`splitLines` decode bytes to a `String`, split on the boundary, `.trim` each section and re-encode as UTF-8 — any non-UTF-8 byte (every PDF/PNG/JPEG) is corrupted, and each part is buffered whole. Avoid `multipart/form-data` entirely |
| `.response(_.bodyStream)` | ✅ Use for downloads |
| OpenAPI | `bodyStream` routes appear as `application/octet-stream` |

⇒ **Raw `application/octet-stream` request bodies, metadata in JSON on separate calls (or headers/query).**

---

## 2. Options

| | A. Raw-body upload endpoint per artwork route | **B. Staged uploads (recommended)** | C. Direct-to-GCS signed resumable URLs |
|---|---|---|---|
| Shape | `POST …/artwork/drafts?componentKey=…&trim=…` with the file as body, metadata in query/headers | 1) `POST /uploads` (JSON intent) 2) `PUT /uploads/{id}` raw bytes, streamed 3) existing JSON artwork endpoints reference `uploadId` | Same 3 steps, but step 2 goes to a GCS V4-signed resumable session URL; bytes never touch the app |
| Metadata | Awkward: `Dimension2D`, `Option[Int]`, `ColorSpace`… in query params, duplicated across 6 routes | Stays typed JSON, unchanged DTOs except `downloadUrl/previewUrl` → `UploadId` | Same as B |
| Progress | ✅ (XHR) | ✅ (XHR) | ✅ (XHR to GCS) |
| Reuse | Per route | One upload pipe for originals, previews, design-studio assets, future attachments | Same as B |
| Server load | Streams through app | Streams through app | **Zero** app bandwidth/heap; resumable; no request-size ceiling |
| Validation | Inline while streaming | Inline while streaming (rejects before the artwork exists) | Deferred: on claim, read the first 4 KiB (sniff) + object metadata (size, CRC32C/MD5); full SHA-256/SVG scan needs one streamed read |
| Works with local file storage / static demo | ✅ | ✅ | GCS only (local falls back to B) |

**Recommendation: B, designed so C is a drop-in for GCS later.** Step 1 returns *where* to send the bytes
(`uploadUrl`), so the server can hand out its own `PUT /uploads/{id}` today and a signed GCS URL tomorrow without
any client change.

---

## 3. Recommended design (B)

### 3.1 HTTP API

```
POST /api/v1/storefront/uploads            (Authorization: session)       — also /api/v1/admin/uploads for staff
  { "fileName": "flyer.pdf", "sizeBytes": 52428800, "role": "original" | "preview" }
→ 201 { "uploadId": "upl_7f3c…(128-bit random)", "uploadUrl": "/api/v1/storefront/uploads/upl_7f3c…",
        "method": "PUT", "headers": {"Content-Type": "application/octet-stream"}, "maxBytes": 52428800,
        "expiresAt": "…" }

PUT  /api/v1/storefront/uploads/{uploadId}  Content-Type: application/octet-stream, Content-Length: N
     <raw bytes, streamed>                    (rate-limited by uploadFilter)
→ 200 { "uploadId", "sizeBytes", "checksumSha256", "format": "pdf" }
→ 413 / 415 / 422 typed ApiError (TooLarge / UnsupportedFormat / UnsafeContent) — rejected mid-stream

POST /api/v1/storefront/artwork/drafts     (unchanged route, changed body)
  { "componentKey", "expectedTrimSize", …, "payload": { "fileName", "original": "upl_7f3c…", "preview": "upl_…"?,
    "resolutionDpi", "bleedMm", … } }
```

- `sizeBytes` is declared up front so the server rejects over-limit files **before** a byte is sent (cheap 413 for
  the tier: `policy.maxFileBytes(uploader)`), and the PUT is additionally capped at `min(declared, tierMax)` by
  counting bytes while streaming (`Content-Length` mismatch ⇒ reject).
- An upload record (`StagedUpload`: id, owner = shopper / employee, role, declared size, state, detected format,
  sha256, size, createdAt) lives in the **artwork** context (in-memory + Postgres table `artwork_upload`). Only the
  owner may PUT to or claim it; a claimed upload can't be claimed twice.
- `maxContentLength` drops back to a small value (e.g. 1 MiB) for every JSON route — the largest JSON body is now a
  few KiB. `ArtworkStoragePolicy.maxUploadRequestBytes` is deleted.
- No `multipart/form-data` anywhere (see §1.2).

### 3.2 Artwork core

```scala
final case class FileUpload(fileName: NonEmptyString, original: UploadId, preview: Option[UploadId])

trait ArtworkService:
  def beginUpload(owner: UploadOwner, role: UploadRole, fileName: NonEmptyString, declaredSize: Long, uploader: Uploader)
      : StagedUploadView < (Async & Abort[ArtworkError])
  def receiveUpload(id: UploadId, owner: UploadOwner, bytes: Stream[Span[Byte], Async])
      : StagedUploadView < (Async & Abort[ArtworkError])
  def upload(cmd: UploadArtworkCmd): …          // now *claims* cmd.file.original / preview
  …
```

- `BlobIngest` / `DataUrl` / `BlobError.InvalidDataUrl` / `UrlNotAllowed` and the "`blob:` URL passes through"
  branch are **deleted**. `ArtworkUploadPayload.downloadUrl/previewUrl/mimeType/sizeBytes` become
  `original: UploadId, preview: Option[UploadId]` (breaking change, fine per CLAUDE.md). Format & size always come
  from the stored bytes — no more client-declared metadata-only uploads (demo seeders write blobs directly).
- **Claim** (inside `upload` / `uploadRevision`): load the `StagedUpload` (owner check, state = `Received`, role
  matches), then `blobs.move(stagingKey, finalKey)`; on a failed `record`, the existing `onAbort(deleteFiles)`
  stays.
- `AssetFileMetadata` stores `storageKey` + `checksumSha256` + detected mime/size only; **no persisted URL**.
  Download URLs are derived at read time (`/api/v1/blobs/…` today, signed URLs later — §5).
- Keys: staging `staging/<uploadId>`; final `artwork/<artworkId>/r<n>-<uploadId>` (unguessable; the original file
  name stays in metadata and in `Content-Disposition`).

### 3.3 `BlobStorage` port — streaming

```scala
trait BlobStorage:
  /** Streams `data` into `key`, enforcing `maxBytes`, computing size + SHA-256 incrementally. The object becomes
    * visible only on success; any failure / interruption leaves nothing behind. `inspect` sees the first
    * `inspectBytes` (format sniffing) before anything is committed and may abort.
    */
  def putStream(key: String, data: Stream[Span[Byte], Async], limits: WriteLimits,
                inspect: Chunk[Byte] => Either[BlobError, String /*mime*/]): StoredBlob < (Async & Abort[BlobError])
  def head(key: String): Option[StoredBlob] < (Async & Abort[BlobError])
  def read(key: String): Option[(StoredBlob, Stream[Span[Byte], Async])] < (Async & Scope & Abort[BlobError])
  def move(from: String, to: String): StoredBlob < (Async & Abort[BlobError])
  def copy(from: String, to: String): StoredBlob < (Async & Abort[BlobError])
  def delete(key: String): Unit < (Async & Abort[BlobError])
```

A shared, pure **`IngestPipeline`** (in `shared`, cross-platform) wraps the incoming stream once, independent of the
adapter:

1. **Head buffer** — accumulate the first 4 KiB, run `FileFormat.sniff` + allowlist → mime type, *before* the
   adapter opens its sink (GCS needs `Content-Type` up front).
2. **Byte counter** — abort `TooLarge` as soon as `maxBytes` is exceeded (the client is told mid-stream; kyo-http
   closes the connection).
3. **Incremental SHA-256** — `MessageDigest.update(span)` per chunk (JVM; JS demo uses a pure-Scala SHA-256 or
   skips it).
4. **SVG** — `checkSvgSafety` regexes need the whole text: SVG uploads are buffered (cap them at e.g. 5 MiB — SVG
   print files are small) and checked before commit; every other format streams.

Adapters:

| Adapter | `putStream` | `move` / `copy` | `read` |
|---|---|---|---|
| `LocalFileBlobStorage` | `FileChannel` on `createTempFile(parent, ".upload-")`, write each `Span`; on success `ATOMIC_MOVE` + `.meta`; `Scope.ensure` deletes the temp file on failure/interrupt | `Files.move(ATOMIC_MOVE)` / `Files.copy` (+ `.meta`) | `FileChannel` read in 64 KiB chunks → `Stream` |
| `GcsBlobStorage` | `storage.writer(blobInfo, BlobWriteOption.doesNotExist())` (resumable `WriteChannel`, `setChunkSize(8–16 MiB)`); write spans; `close()` commits; on abort just don't close (session expires). Store `sha256` as metadata via a final `blob.toBuilder.setMetadata(…).build().update()` or set it on claim | `storage.copy(CopyRequest)` (server-side; same location+class ⇒ no data rewrite) + `delete` | `storage.reader(blobId)` `ReadChannel` → `Stream` |
| `InMemoryBlobStorage` (demo/tests) | collect the stream into a `Chunk` | map rename | single-chunk stream |

Blocking JDK / GCS SDK calls stay inside `Sync.defer` as today (Kyo's scheduler compensates for blocked workers);
per-chunk calls keep each blocking section short.

Staging hygiene: GCS bucket **lifecycle rule** deletes `staging/` objects older than 1 day; locally a small
periodic sweep (or on startup) deletes `staging/*` older than the upload TTL; the `artwork_upload` rows expire with
them.

### 3.4 Browser: upload with progress

`fetch` can't report upload progress; use **`XMLHttpRequest`** with `xhr.upload.onprogress`, sending the picked
`File` object directly (`xhr.send(file)`) — no `FileReader`, no base64, the browser streams from disk.

- `BrowserGlue.processFile` stops calling `readAsDataURL`. `BrowserPickedFile` carries `blob:` object URL (local
  preview, `<img>` probe for pixel size) + an opaque `fileHandle` (registered in a JS-side `Map[String, dom.File]`).
- New port in `ui-http-client` (DOM-free signature, platform impls like `HttpTransport`):
  ```scala
  trait UploadTransport:
    def put(url: String, headers: Seq[(String, String)], file: FileHandle,
            onProgress: (Long, Long) => Unit < Sync): HttpTransport.Response < Async   // interrupt ⇒ xhr.abort()
  ```
  JS: XHR; JVM (tests): kyo-http client with a `Stream` body.
- Facades get `beginUpload` + `sendUpload(handle, progress)`; the static demo (`apps.runtime.showcase`, no server) implements
  `sendUpload` by `file.arrayBuffer()` → `InMemoryBlobStorage.putStream` and reports progress from
  `FileReader.onprogress` (real, just fast).
- UI state (`ConfiguratorState`, `CartLineArtwork`, `AccountView`, `OrderDetailView`): per drop zone a
  `SignalRef[UploadState]` = `Idle | Uploading(sent, total) | Processing | Done(view) | Failed(err)`. The drop handler
  only sets the signal; a `Loaders.observe` fiber runs begin → PUT → claim (CLAUDE.md: handlers never await I/O).
  Leaving the page / picking another file closes the scope ⇒ fiber interrupted ⇒ XHR aborted ⇒ server sees a
  broken stream ⇒ temp file / GCS session dropped.
- Render: determinate bar `42 % · 21 / 50 MB` while `Uploading`, then indeterminate "Checking file…" during
  claim + preflight. New EN/CS keys in `Translations` / `AdminTranslations`. The existing `NetworkActivity` top bar
  should not count the long PUT as a normal request (or show its percentage).
- Previews: stop uploading the original again as "preview". For raster images, generate a ≤2 MiB WebP/JPEG
  thumbnail client-side (`<canvas>.toBlob`) and upload it as role `preview`; PDFs keep the existing server-side
  proof / placeholder.

---

## 4. Phase 2 — direct-to-GCS (option C)

`beginUpload` on the GCS adapter returns a **V4 signed resumable-session URL** (`storage.signUrl(…,
SignUrlOption.withV4Signature(), httpMethod POST, x-goog-resumable: start)` or a server-initiated session URI) plus
`x-goog-content-length-range: 0,<maxBytes>` so GCS itself enforces the size. Claim then:

1. `head` the staged object (size, `crc32c`), read the first 4 KiB with a ranged `ReadChannel` → sniff/allowlist;
2. stream it once to compute SHA-256 (+ SVG scan) — or accept GCS `crc32c`/`md5` as the stored checksum and drop
   SHA-256 for GCS-staged files;
3. `copy` to the final key.

Needs: bucket CORS for the storefront origin (`PUT`, `POST`, `Content-Type`, `x-goog-resumable`), and signing
credentials (service-account key, or IAM `signBlob` with `roles/iam.serviceAccountTokenCreator` under Workload
Identity). Client code is unchanged because it already PUTs to whatever `uploadUrl` it was given; resumable retry
(`Content-Range` continuation) can be added to `UploadTransport` for very large files.

---

## 5. Downloads & related optimisations

| # | Change | Why |
|---|---|---|
| D1 | `SystemRoutes` serves `blobs.read` via `.response(_.bodyStream)` (+ `Content-Length`, `ETag` = sha256, optional `Range`) | No more whole-file heap loads + `toArray` copy |
| D2 | GCS: respond `302` to a short-lived V4 **signed GET URL** (with `response-content-disposition`/`-type`) | App serves no bytes at all |
| D3 | **Authorize downloads**: either signed, expiring `/api/v1/blobs/<key>?exp=…&sig=HMAC` URLs minted when a view is built, or check session ownership in the route | Closes the enumeration hole (§1.1 #7); matches phase 1 of artwork-storage-limits.md |
| D4 | `copyDraft` uses `blobs.copy` | Server-side copy, no heap |
| D5 | `get` no longer recomputes SHA-256 when metadata is missing on the hot path | Avoid a full hash per download |
| D6 | Keep `Cache-Control: private` but add `ETag` / `If-None-Match` → 304 | Previews in cart/order lists stop re-downloading |

---

## 6. Plan / slices

1. **Port & adapters:** streaming `BlobStorage` (`putStream`, `read`, `head`, `move`, `copy`) + `IngestPipeline`;
   Local, GCS (resumable writer/reader, server-side copy), in-memory. Contract spec run against all three (GCS via
   `fake-gcs-server` pod). Covers D1, D4, D5.
2. **Staged uploads in artwork core:** `StagedUpload` aggregate + repository (in-memory + Postgres `V<n>`
   migration appended to the artwork `MigrationSet`), `beginUpload` / `receiveUpload` / claim; delete
   `BlobIngest`/`DataUrl`; `FileUpload` & payload DTOs reshaped; seeders write blobs directly.
3. **HTTP:** `POST /uploads` + `PUT /uploads/{id}` (`bodyStream`) in both BFFs, typed errors, `uploadFilter` on the PUT;
   `maxContentLength` back to ~1 MiB; OpenAPI docs.
4. **Clients:** `UploadTransport` (XHR / kyo-http), `HttpStorefrontFacade` / `HttpBackofficeFacade`, sample facade
   in-browser path; `BrowserGlue` without `FileReader`.
5. **UI:** `UploadState` signals, progress bar + cancel, client-side thumbnails, EN/CS strings; UI specs for
   progress states and cancel.
6. **Downloads:** authorized/signed blob URLs (D2, D3, D6), stop persisting URLs in `AssetFileMetadata`.
7. **Later:** direct-to-GCS (§4), resumable client retries.

### Open questions

- Is Cloud Run (32 MiB HTTP/1 request cap) the intended production host? If yes, §4 moves up to slice 3.
- SHA-256 for GCS direct uploads: keep (one extra streamed read on claim) or switch the stored checksum to CRC32C?
- Max SVG size to buffer for the safety scan (proposal: 5 MiB).
- Staging TTL (proposal: 24 h) and whether unclaimed uploads count towards the per-shopper quota of
  artwork-storage-limits.md phase 1.

---

## 7. Implementation notes (review hardening)

What the implemented protocol adds on top of the plan above:

- **Compare-and-set state.** `StagedUploadRepository` has no blind upsert: `insert` once, then
  `transition(id, from, to)` (`UPDATE … WHERE` the whole state equals `from`, never touching owner, purpose, size or
  transfer). A request that loses a race fails with a `409` conflict unless the winner already reached the same
  state (a retried part); a purged or claimed upload is never resurrected, and bytes a late part wrote are deleted.
- **States** `Receiving(next)` → `Received(content)` → `Claiming(content)` → (record deleted). A claim reserves its
  uploads first, then moves the bytes and records the artwork; on failure the bytes are moved back and the uploads
  released, so the claim can be retried. Purge deletes every key an upload may own (`staging/<id>`,
  `staging/<id>.claimed`, all parts) whatever its state.
- **Lost answers.** The last part sent again after completion answers the same `complete` receipt; the HTTP
  client's single network retry therefore always converges.
- **One-part uploads** are verified in full while their part streams in and promoted by `move` (no re-read).
- **Direct uploads** record `UploadTransfer.Direct`: API parts are refused, and the claim moves `staging/<id>` to
  the client-unreachable `staging/<id>.claimed` before verifying and promoting it, so bytes cannot be swapped
  between verification and promotion. Presigned URLs must be create-only (GCS `x-goog-if-generation-match: 0`).
- **Abuse:** at most `maxOpenUploads` (20) unexpired uploads per owner (`429 TooManyOpenUploads`); keys whose
  segments start with `.` are invalid (adapter temp files); `staging/` is matched case-insensitively for serving.
- **Backstop:** GCS bucket lifecycle rule deleting `staging/` objects older than 2 days.
- **UI:** one running upload per drop zone (`FileUploads[K, T]`, `Loaders.latestEach`), so multi-component
  products upload in parallel; every server refusal maps to a translated `UploadIssue` case.
