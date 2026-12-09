# 2026-12-07 — Streaming staged artwork uploads

**PR:** N/A
**Author:** Claude (orchestrated agents)
**Type:** feature / refactoring

## Summary

Implements option B of [analysis/artwork-upload-streaming.md](../analysis/artwork-upload-streaming.md): artwork bytes no
longer travel as base64 `data:` URLs inside JSON. Clients announce an upload, send the raw bytes in parts with real
progress (XHR), and claim the staged upload from the existing artwork endpoints. Every byte stream is verified once by a
storage-agnostic pipeline (`ContentIngest`: size, SHA-256, content-sniffed format allowlist, SVG script check) on its way
into a streaming `BlobStorage` port (in-memory, local filesystem, GCS). The domain stores blob keys, never URLs.

## Changes Made

- **Shared kernel** (`backend/shared`): `BlobKey`, `MediaType`, `Sha256Digest` opaque types; sizes as `kyo.ByteSize`;
  streaming `BlobStorage` (`put/stat/open/copy/move/delete`, atomic puts); incremental immutable `Sha256.State`;
  `ContentIngest`; optional `DirectUploads` capability (presigned, create-only URLs) for a future direct-to-GCS mode.
  Deleted `DataUrl`, `BlobIngest`, `StoredBlob`.
- **Platform**: `LocalFileBlobStorage` (temp file + atomic rename, finaliser cleanup on abort/interrupt, channel-backed
  read streams) and `GcsBlobStorage` (resumable writer committed only on close, `ReadChannel` streams, server-side
  copy/move); shared contract spec.
- **Artwork context**: `StagedUpload` aggregate (`Receiving(next part)` → `Received` → `Claiming`), compare-and-set
  repository transitions, `UploadId` (secure random), `UploadOwner`, `UploadPurpose`, `UploadTransfer`
  (`ThroughApi(partSize)` | `Direct`), `UploadParts`/`PartNumber` arithmetic, `StoredFile`; `AssetFileMetadata` keeps
  `original`/`preview` stored files (no URLs). Claims move staged bytes to unguessable keys
  `artwork/<artworkId>/r<n>-<uploadId>`; direct-mode claims verify a quarantined copy before promotion. Expired uploads
  are purged hourly; open uploads per owner are capped. Postgres: reshaped `artwork.revisions`, new
  `artwork.staged_uploads` (V1 edited in place).
- **HTTP**: `POST <bff>/uploads` → `UploadInstruction` (`parts` | `single`), `PUT <bff>/uploads/{id}/parts/{n}`
  (raw `application/octet-stream`) → `UploadReceipt` (`partStored` | `complete`, idempotent last part); typed status
  mapping (413/415/422/400/404/409/410/429/503). Blob downloads stream (`bodyStream`), `staging/` is never served.
  Global body limit = part size + 1 MiB.
- **Clients & UI**: `UploadTransport` (in-process for the static demo, HTTP/XHR with byte-level progress and abort on
  interruption), `FileSlicer` (`File.slice`, no `FileReader`), `BlobLinks`, browser `BrowserBlobStore` for the demo;
  per-zone `UploadState` (`Uploading → Verifying → Done | Failed`) with progress bar and cancel; EN/CS strings.

## Decisions & Rationale

- **Parts instead of one streamed PUT**: kyo-http 1.0.0-RC7 buffers every `Content-Length` request body (what browsers
  send) and caps it with the global `maxContentLength`; only chunked bodies stream. Parts keep server memory per request
  at one part, allow a small global body limit, early rejection of wrong formats (part 0), and retries.
- **Storage-agnostic verification**: verification is a stream transformer independent of the adapter, so a direct
  upload is verified by reading the object back through the same pipeline at claim time — clients never change.
- **Checksums are domain metadata**, not storage metadata; staged objects are untyped until `move` retypes them.

## Breaking changes

- Artwork payloads carry `file: FileUpload(original: UploadId, preview: Option[UploadId])` instead of
  `downloadUrl/previewUrl/mimeType/sizeBytes`; `AssetFileMetadata` has no URLs.
- `POST …/artwork/{id}/reupload` (metadata-only) and `ReuploadArtworkRequest` removed.
- `BLOB_PUBLIC_BASE_URL` removed; blob adapters lost `publicBaseUrl`/`maxBytes`.
- `AppRuntime` exposes `housekeeping` jobs; `BackofficeRoutes`/`StorefrontRoutes` take the upload part size.
- `ApiConventions.statusOf` maps errors exactly: `DeliveryOptionUnavailable`, `SpeedTierUnavailable`,
  `MachineUnavailable` are now 400 (previously documented as 503, but no 503 envelope existed).

## Follow-up Items

- [ ] Exercise the XHR upload path in a real browser (only the JVM transport is covered by tests).
- [ ] `DirectUploads` adapter for GCS (V4 signed resumable URL, `x-goog-if-generation-match: 0`, bucket CORS,
      `staging/` lifecycle rule); `Single` uploads should then send the `File` directly instead of slicing it in memory.
- [ ] Client-side preview thumbnails (`UploadPurpose.Preview`).
- [ ] Open-upload cap is soft (count-then-insert); signed/authorised blob download URLs (analysis §5 D2/D3).
