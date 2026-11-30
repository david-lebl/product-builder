# 2026-11-29 — Artwork Storage Abuse Protection (Phase 0)

**PR:** t3/artwork-storage-limits
**Author:** agent (Claude)
**Type:** feature

## Summary

First phase of the artwork storage plan ([analysis/artwork-storage-limits.md](../analysis/artwork-storage-limits.md)):
closes the security holes that made the platform usable as free file hosting and adds configurable upload
limits. Retention, quotas and signed URLs follow in phases 1–2.

## Changes Made

- `backend/shared`: new `FileFormat` (magic-byte sniffing, SVG script check); `BlobError` cases
  `UnsupportedFormat` / `UnsafeContent` / `UrlNotAllowed`; `UploadRules` / `IngestRules`; `BlobIngest.ingest`
  validates size + format, stores the detected MIME, rejects non-`data:`/`blob:` URLs and removes the original
  when its preview is rejected.
- `backend/artwork`: `ArtworkStoragePolicy` (formats, preview limit, `standard` / `b2b` tiers);
  `UploadRevisionCmd.maxRevisions` → `ArtworkError.TooManyRevisions`; `reassignOwner` only moves drafts
  (`ArtworkError.NotADraft`); schemas in `backend/json`.
- `backend/storefront`: tiered ingest rules (active Business/Agency = B2B), draft session id validation,
  ownership checks (`StorefrontError.DraftArtworkNotOwned`) for draft delete, add-to-cart, quick order and
  checkout (validated before the order is placed), revision cap checked before bytes are stored, blobs removed
  when the follow-up domain write fails. `deleteDraftArtwork(sessionId, id)`, `uploadDraftArtwork(…, sessionToken)`,
  `addConfiguredProductToCart(…, draftSessionId)`, `QuickOrderItem.draftSessionId`.
- `backend/backoffice`: staff uploads use the same format checks (largest tier size, no revision cap).
- HTTP: `X-Draft-Session` header on `DELETE /artwork/drafts/{id}` (allowed in CORS); `draftSessionId` on
  add-to-cart; optional bearer token on draft upload; `UploadRateLimiter` filter (api-kernel) on upload routes;
  `GET /api/v1/blobs` re-sniffs, `nosniff`, inline only for images/PDF, sandbox CSP for non-PDF.
- Limits are plain Scala values: `ArtworkStoragePolicy.default` (artwork core) and `UploadRateLimit.default`
  (api-kernel); `backend/app` derives the HTTP body limit and blob adapter max from the policy.
- UI: random draft session per configurator; draft session passed on cart/quick order/delete; browser glue
  sends the real file bytes as `data:` URL (download = preview); configurator shows why an upload was
  rejected (EN + CS).
- Tests: `BlobStorageSpec` (sniffing, SVG safety, ingest rules), `ArtworkDomainSpec` (revision cap, reassign
  guard, policy), `StorefrontFacadeSpec` (ownership & abuse scenarios, tier revision cap without orphans),
  `UploadLimitsSpec` (body limit, rate limiter), `PlatformE2ESpec` (HTTP headers, ownership, 429),
  `StorefrontUiSpec` (rejection message).

## Decisions & Rationale

- Formats are an enum the server can *detect*; config chooses among them, so archives (not detectable as an
  allowed type) can never be enabled by mistake.
- SVG stays accepted (Design Studio proofs) but is content-checked and never served inline.
- PDF is served inline without the sandbox CSP because the sandbox breaks browser PDF viewers; type is
  verified and `nosniff` is set.
- kyo-http exposes no peer address, so per-client rate limiting relies on trusted proxy headers
  (`trustProxyHeaders`, off by default); a global budget always applies.
- The random draft session id is an interim ownership token (`kyo.Random` is not a CSPRNG); phase 1 binds
  drafts to the server-side cart.

## Issues Encountered

- All suites pass, including the PostgreSQL ones (run against a local server via `TEST_DATABASE_URL`).

## Follow-up Items

- [ ] Phase 1: drafts owned by the cart, blob ledger table, per-session/customer quotas, signed expiring URLs.
- [ ] Phase 2: retention policy (code-level settings), sweeper, tombstones, legal hold.
