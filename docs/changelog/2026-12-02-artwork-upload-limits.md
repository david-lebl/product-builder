# 2026-12-02 — Artwork Upload Limits & Safe File Serving

**PR:** t3/artwork-upload-limits
**Author:** agent (Claude)
**Type:** feature

## Summary

Phase 0 of the artwork storage plan ([analysis/artwork-storage-limits.md](../analysis/artwork-storage-limits.md)):
uploads are validated by content and limited per customer class, stored files are served safely, and upload
routes are rate-limited, so the platform can no longer be used as free file hosting. Draft ownership comes
with the storefront session refactor (next PR); retention, quotas and signed URLs are later phases.

## Changes Made

- `backend/shared`: `FileFormat` (magic-byte sniffing, SVG script check); `BlobError` cases
  `UnsupportedFormat` / `UnsafeContent` / `UrlNotAllowed`; `UploadRules` / `IngestRules`; `BlobIngest.ingest`
  validates size and format, stores the detected MIME, refuses non-`data:`/`blob:` URLs and removes the original
  when its preview is refused; `Effects.onAbort`; `CustomerSegment.isB2b`.
- `backend/artwork`: `ArtworkService` owns uploads. Commands carry `FileUpload` + `Uploader`
  (`Standard` / `B2b` / `Staff`); `ArtworkStoragePolicy` (formats, preview limit, `standard` / `b2b` tiers);
  files under `artwork/<id>/r<rev>-<name>`; `ArtworkError.TooManyRevisions` (checked before storing) and
  `FileRejected`; stored files removed when the database write fails and when a draft is deleted.
- `backend/storefront`, `backend/backoffice`: drop `BlobStorage` and their copied ingest helpers;
  `StorefrontError.BlobFailure` / `BackofficeError.BlobFailure` removed. `CustomerView.isActiveB2b` picks the
  B2B tier.
- HTTP: `RateLimiter` (api-kernel) on the upload routes (`RateLimit.uploads`); body limit derived from the
  policy (`HttpConfig.maxRequestBytes` removed); `GET /api/v1/blobs` re-sniffs, `nosniff`, inline only for
  images/PDF, sandbox CSP for non-PDF.
- UI: both SPAs send the real file bytes as a `data:` URL (download = preview); the configurator shows why an
  upload was refused (EN + CS).
- Tests: `FileFormatSpec`, `BlobStorageSpec` (ingest rules), `ArtworkDomainSpec` (revision cap, cleanup,
  policy), `UploadLimitsSpec` (body limit, rate limiter), `PlatformE2ESpec` (serving headers, 429),
  `StorefrontUiSpec` (rejection message).

## Decisions & Rationale

- The artwork service, not each facade, applies the policy: one place decides storage keys, caps and
  cleanup, and the two facades no longer carry copies of the same ingest code.
- Formats are an enum the server can *detect*; config chooses among them, so archives can never be enabled
  by mistake.
- SVG stays accepted (Design Studio proofs) but is content-checked and never served inline.
- PDF is served inline without the sandbox CSP because the sandbox breaks browser PDF viewers; the type is
  verified and `nosniff` is set.
- kyo-http exposes no peer address, so per-client rate limiting relies on trusted proxy headers
  (`trustProxyHeaders`, off by default); a global budget always applies.
- Draft uploads use the standard tier until the storefront knows the shopper (session refactor).

## Follow-up Items

- [ ] Draft ownership (session refactor, next PR).
- [ ] Phase 1: blob ledger table, per-shopper quotas, signed expiring URLs.
- [ ] Phase 2: retention policy, sweeper, tombstones, legal hold.
