# 2026-12-02 — Artwork Upload Validation, Storage Policy & Safe Blob Serving

**PR:** t3/artwork-upload-safety-serving
**Author:** agent
**Type:** feature

## Summary

Enforced magic-byte format detection, SVG active-content checks, tier-based storage policy, atomic orphan cleanup, safe blob HTTP serving headers, single-source HTTP body limits, and browser `data:` URL uploads with localized EN/CS rejection errors.

## Changes Made

- `backend/shared/src/main/scala/mpbuilder/shared/FileFormat.scala` & `FileFormatSpec.scala`: added `FileFormat` (`Pdf`, `Png`, `Jpeg`, `Webp`, `Tiff`, `Svg`, `Eps`, `Psd`), magic-byte `detect` (1 KiB PDF window), and `validateSvgSafety`.
- `backend/shared/src/main/scala/mpbuilder/shared/BlobStorage.scala` & `Effects.scala`: hardened `validateKey`, added pre-decode size estimation (`DataUrl.estimateDecodedSize` / `decodeBounded`), `BlobError` variants, and `Effects.onAbort`.
- `backend/artwork/01-c-core/src/main/scala/mpbuilder/artwork/{ArtworkApi.scala,ArtworkStoragePolicy.scala,core/ArtworkCore.scala}`: moved `BlobStorage` ingestion into `ArtworkServiceLive`, enforced `ArtworkStoragePolicy` (`Uploader.Standard | B2b | Staff`), stored detected MIME types under `artwork/<id>/r<rev>-<sanitized>`, and cleaned up orphaned blobs on failed preview/save/draft delete.
- `backend/storefront` & `backend/backoffice`: removed `BlobStorage` and `BlobFailure`; storefront derives `Standard`/`B2b` via `CustomerView.isActiveB2b` and backoffice uses `Uploader.Staff`.
- `backend/app/src/main/scala/mpbuilder/app/http/{SystemRoutes.scala,ApiHttpServer.scala}` & `PlatformE2ESpec.scala`: re-detect `FileFormat` on every `GET /api/v1/blobs/<key>` download (`inline` only for inline-safe raster/PDF, `attachment` otherwise, `nosniff`, sandbox CSP except PDF) and derived `maxContentLength` from `ArtworkStoragePolicy.default.maxHttpRequestBytes`.
- `modules/ui-browser/.../BrowserGlue.scala` & `modules/ui-core/...`: upload real file bytes via `FileReader.readAsDataURL` without `blob:` links or duplicate full-size previews, support `/api/v1/blobs/...` in preview/share links, preserve existing drafts when replacement uploads fail, and display localized EN/CS rejection errors.
- `docs/backend-persistence-and-http-api.md`: updated blob storage & limitations docs.

## Decisions & Rationale

- Placing storage ingestion, policy checks, and blob cleanup inside `ArtworkServiceLive` ensures storefront and backoffice facades share identical security guarantees and leaves no orphaned files when a preview or repository write aborts.
- Deriving the server request limit directly from `ArtworkStoragePolicy.default.maxHttpRequestBytes` keeps transport limits synchronized with upload tier limits.

## Issues Encountered

- None.

## Follow-up Items

- [ ] Build PR 2 (`identity` guest sessions), PR 3 (single session per storefront client + draft ownership), and PR 4 (single cart per shopper).
