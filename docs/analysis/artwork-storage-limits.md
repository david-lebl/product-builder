# Artwork Storage Limits, Retention & Abuse Prevention

**Status:** Phase 0 implemented (2026-11-29); phase 1 in progress: drafts are owned by the session's shopper
(2026-11-30) and the artwork service owns ingest and the storage policy (§4.1, 2026-11-30); ledger, quotas
and signed URLs open; phases 2–3 open.

**Decisions (2026-11-29):** retention and limits are code-level settings (plain Scala values such as
`ArtworkStoragePolicy.default`, changed by redeploying; a file-based config can come later for the whole app), no
UI · B2B customers get higher quotas and longer retention · no customer notifications before purge ·
accepted formats are configured, archives are not accepted · storage stays behind the `BlobStorage` port
(Google Cloud Storage or on-prem later); no new infrastructure now.

**Phase 0 delivered:** S1 (sniffed types, safe serving), S3/S4 (draft ownership checks on delete, cart,
quick order, checkout, `reassignOwner`), an interim S5 fix (random draft session per configurator, id
format enforced), configurable format allowlist, tiered file size and revision caps, 2 MiB image-only
previews, external URLs rejected, upload rate limiting, no orphaned blobs on rejected uploads. Details:
[backend-persistence-and-http-api.md](../backend-persistence-and-http-api.md#upload-limits--abuse-protection).
**Goal:** Make it impossible (or pointless) to use the platform as free file storage / file hosting,
while keeping every file production actually needs for as long as it needs it.

---

## 1. How artwork storage works today

| Step | Where | Notes |
|---|---|---|
| Draft upload (product builder, before checkout) | `POST /api/v1/artwork/drafts` → `StorefrontFacade.uploadDraftArtwork` | **Anonymous.** Owner = `ArtworkOwner.DraftSession(sessionId)`; `sessionId` is a free client string (the UI sends the constant `"draft-session-ui"`, `ConfiguratorState.scala:86`). Key: `drafts/<sessionId>/art-<n>-<fileName>` |
| Bytes transport | `ArtworkUploadPayload.downloadUrl` / `previewUrl` as base64 `data:` URLs inside JSON → `BlobIngest.ingest` | Main file **and** a separate client-supplied preview are stored (2 blobs per upload) |
| Size limit | `BlobStorage.DefaultMaxBytes = 50 MiB` per blob; HTTP `maxRequestBytes = 80 MiB` | No count / total / per-user limit anywhere |
| MIME type | taken from the `data:` URL header (client-controlled) | No allowlist, no magic-byte sniffing |
| Attach to cart | `addConfiguredProductToCart(…, artworkIds)` | Artwork IDs are **not** ownership-checked |
| Checkout | `placeOrder` → `artworkService.reassignOwner(artId, OrderLineRef(order, idx))` | Blob key keeps its `drafts/…` prefix |
| Order-line upload / revisions | `/me/orders/{id}/artwork[/…/revisions]` (authenticated) | Every revision = new blob(s) `uploads/<order>/art-<n>-v<k>-…`; **unlimited revisions**, old ones never deleted |
| Download | `GET /api/v1/blobs/<key>` (`SystemRoutes`) | **Public, unauthenticated**, served with the stored (client) `Content-Type`, `Cache-Control: private, max-age=3600` |
| Delete | `DELETE /artwork/drafts/{id}` (anonymous) — best-effort blob delete | Only path that ever deletes bytes. No retention, no GC, no cleanup on cancel/complete |
| Storage backend | `LocalFileBlobStorage` (`./data/blobs`), in-memory for demo | S3/R2 planned |
| Design Studio images | `AssetStorage.DeviceOnly` (IndexedDB) | Not yet uploaded server-side — will become a second ingress (see §7) |

### Abuse scenario ("platform as a free CDN")

1. `POST /artwork/drafts` with a 50 MB `data:` URL (any type) + a second 50 MB "preview" → no login needed.
2. Response contains `downloadUrl = /api/v1/blobs/drafts/…` — a permanent, public, hot-linkable URL.
3. Repeat in a loop. Nothing expires, nothing counts, nothing rate-limits.

---

## 2. Findings (ranked)

### Security defects found during the analysis (fix first — independent of quotas)

| # | Finding | Impact |
|---|---|---|
| S1 | **Stored XSS via blobs:** `GET /api/v1/blobs/*` echoes the client-declared MIME type. Upload `data:text/html;base64,…` → script runs on the API origin. | Session theft / phishing from our own domain |
| S2 | **Public blob URLs** — no auth, no expiry. | Core enabler of "free hosting"; leaks customer artwork if a key leaks |
| S3 | **IDOR on draft delete** — `DELETE /artwork/drafts/{id}` is anonymous and IDs are sequential (`art-<n>`). | Anyone can delete other customers' drafts |
| S4 | **IDOR on cart attach / checkout** — `artworkIds` in add-to-cart are not validated; `reassignOwner` doesn't require a draft owner. | Attach (and *move*) someone else's artwork, even from another order, into my order |
| S5 | **Shared draft session** — UI uses the constant `draft-session-ui`. | Per-session limits are meaningless; all anonymous drafts share one owner |

### Storage-management gaps

| # | Gap |
|---|---|
| G1 | No per-user / per-session / per-order / global quotas; only a per-blob 50 MiB cap |
| G2 | No content validation (type allowlist, magic bytes, preview size, decompression sanity) |
| G3 | No retention: drafts, abandoned carts, cancelled & completed orders, superseded revisions live forever |
| G4 | No blob ledger: we cannot answer "how many bytes does X own?" without scanning; orphans (blob stored, DB save failed; best-effort deletes that failed) are invisible |
| G5 | Unlimited revisions per artwork; each revision may add 2 blobs |
| G6 | Memory DoS: 80 MB JSON body is buffered, base64-decoded and copied (`Chunk`) → several × payload per request in heap |
| G7 | Blob logic duplicated in `StorefrontFacade.assetFile` and `BackofficeFacade` (line ~543) instead of living in the artwork context |

---

## 3. Target model

### 3.1 Ownership states and retention

Every stored file is in exactly one lifecycle state, derived from its artwork owner and the owner's outcome.
Retention is a **deadline (`retainUntil`)** recomputed on every state transition; a sweeper purges past-deadline files.

| State | Trigger | Proposed default retention of **original files** | Notes |
|---|---|---|---|
| `DraftUnattached` | draft upload, not in any cart | **24 h** | Most abuse lands here; keep it short |
| `DraftInCart` | added to a cart line | cart TTL: **14 d anonymous / 30 d signed-in** (sliding on cart activity) | Removing the cart line → back to `DraftUnattached` |
| `OrderOpen` | order placed, not terminal | **no expiry** | Needed for production |
| `Superseded` | a newer revision was uploaded / approved | **30 d** after supersession | Keep only the approved/latest revision long-term |
| `Rejected` | operator `reject` | **30 d** | |
| `OrderCancelled` | `OrderCancelled` event | **30 d** after cancel | Allows "reinstate order" / dispute window |
| `OrderCompleted` | `Completed` | **180 d** (configurable), then originals purged | Reprints/complaints. Previews (small) kept up to **24 months** (CZ consumer-claim period) |
| `LegalHold` | staff flag (dispute, complaint) | until hold is lifted | Overrides every rule above |

On purge we delete **bytes only**. The artwork row and revision metadata stay as a *tombstone*
(`file.purgedAt`, `purgeReason`) so the audit trail, order detail and backoffice timeline remain intact
and the UI can show "file expired — re-upload to reorder".

Account deletion (GDPR erasure) purges all non-`OrderOpen` files immediately; artwork may contain personal
data, which is also why unbounded retention is a compliance risk, not just a cost.

### 3.2 Limits & quotas (code-level settings, values below)

| Limit | Default | Enforced at |
|---|---|---|
| Max original file size | 50 MiB now (JSON/base64 transport); 500 MiB after direct uploads (§5 phase 3) | ingest |
| Max preview size | 2 MiB, image types only (`image/png`, `image/jpeg`, `image/webp`) | ingest |
| Allowed original types | PDF, TIFF, PNG, JPEG, (EPS/AI/PSD if production wants them); **no** HTML/SVG/JS/archives | ingest — **sniffed from magic bytes**, client MIME ignored |
| Drafts per anonymous session | 20 files / 200 MiB live | ingest (ledger sum) |
| Drafts per signed-in customer | 50 files / 1 GiB live | ingest |
| Revisions per artwork | 10 (uploads beyond → `TooManyRevisions`, staff can lift) | `ArtworkSubmission.addRevision` |
| Artworks per order line component | 1 live submission (already the case) | facade |
| Upload rate | 10 uploads / 10 min per IP + per session/customer | HTTP layer |
| Global storage watermark | alert at 70 %, refuse anonymous drafts at 90 % of configured capacity | ingest + metrics |

B2B customers may get higher quotas — natural place is a field on the customer tier / agreement, read by the
storefront facade when computing the quota (no cross-core dependency needed).

### 3.3 Access to stored files

- Replace public `GET /api/v1/blobs/<key>` with **short-lived signed URLs**: `/api/v1/blobs/<key>?exp=<ts>&sig=<HMAC(key|exp)>`
  (15 min for customers, 24 h for staff/production). Facades mint them when returning `ArtworkSubmissionView`;
  the stored `downloadUrl` becomes a derived field, never persisted. S3/R2 presigned URLs drop in later with the same shape.
- Serve with `Content-Disposition: attachment`, `X-Content-Type-Options: nosniff`,
  `Content-Security-Policy: sandbox`, and the **sniffed** MIME type. Long-term: a separate cookieless domain for files.
- Unsigned / expired → `404` (don't reveal existence).

With signed, expiring, attachment-only URLs the platform is useless as a hosting service even before
retention kicks in — this is the single highest-leverage control.

### 3.4 Draft ownership

> **Implemented differently (2026-11-30):** every storefront client now holds one server-issued session
> (guest until sign-in, see [backend-persistence-and-http-api.md](../backend-persistence-and-http-api.md)).
> Drafts are owned by the session's `Shopper` (`ArtworkOwner.Draft(Guest(guestId) | Customer(customerId))`);
> signing in moves the guest's drafts to the customer. Quotas count per `Shopper`. The original proposal:

Bind drafts to something the server issued, not a client string:

- Preferred: owner = the **cart** (`ArtworkOwner.DraftSession` keyed by `CartId`; carts are already server-side
  and get the TTL above). Upload requires a valid `cartId` (+ the session token when signed in).
- Delete / attach-to-cart / checkout verify `artwork.owner == DraftSession(thatCart)`;
  `reassignOwner` only accepts `DraftSession → OrderLineRef` (fixes S3, S4, S5).
- Use non-sequential artwork IDs or rely on the ownership check (ownership check is mandatory either way).

---

## 4. Implementation design

### 4.1 Move blob handling into the artwork context

`backend/shared` already holds the `BlobStorage` port, so `ArtworkServiceLive.make(repo, eventBus, blobs, policy)`
is allowed by the "core depends only on shared" rule. The artwork context then owns ingest, validation,
quota checks, ledger rows, URL signing input and purge — removing the duplicated `assetFile` logic from both
facades (G7). The facades keep only orchestration (who is the owner, which quota tier applies).

### 4.2 Blob ledger (added to `V1__artwork.sql`; nothing is deployed, so migrations are edited in place)

```sql
CREATE TABLE artwork.blobs (
    storage_key     TEXT        PRIMARY KEY,
    artwork_id      TEXT        REFERENCES artwork.submissions(id),  -- NULL = orphan candidate
    revision_number INT,
    role            TEXT        NOT NULL CHECK (role IN ('original', 'preview')),
    owner_kind      TEXT        NOT NULL,   -- DraftSession | OrderLineRef (denormalised for quota sums)
    owner_ref       TEXT        NOT NULL,
    customer_id     TEXT,                   -- for per-customer quotas
    size_bytes      BIGINT      NOT NULL,
    sha256          TEXT        NOT NULL,
    mime_type       TEXT        NOT NULL,   -- sniffed
    state           TEXT        NOT NULL,   -- lifecycle state from §3.1
    retain_until    TIMESTAMPTZ,            -- NULL = keep
    legal_hold      BOOLEAN     NOT NULL DEFAULT false,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    purged_at       TIMESTAMPTZ
);
CREATE INDEX blobs_sweep_idx ON artwork.blobs (retain_until) WHERE purged_at IS NULL AND NOT legal_hold;
CREATE INDEX blobs_owner_idx ON artwork.blobs (owner_kind, owner_ref) WHERE purged_at IS NULL;
CREATE INDEX blobs_customer_idx ON artwork.blobs (customer_id) WHERE purged_at IS NULL;
```

- Ledger row is written **before** `BlobStorage.put` (state `Pending`), flipped to live after the artwork row is saved.
  A crash in between leaves a `Pending` row the sweeper deletes after 1 h → no invisible orphans (G4).
- Quotas = `SUM(size_bytes) / COUNT(*) WHERE owner … AND purged_at IS NULL` — cheap with the partial indexes.
- In-memory adapter mirrors it with an `AtomicRef[Map]`; covered by the existing in-memory/Postgres contract spec pattern.

### 4.3 Retention policy (pure, in artwork core)

```scala
final case class ArtworkRetentionPolicy(
    draftUnattached: Duration, draftInCartAnonymous: Duration, draftInCartCustomer: Duration,
    superseded: Duration, rejected: Duration, cancelled: Duration,
    completedOriginals: Duration, completedPreviews: Duration,
)
object ArtworkRetention:
  def retainUntil(state: BlobLifecycle, role: BlobRole, at: Instant, p: ArtworkRetentionPolicy): Option[Instant]
```

Pure function → trivially unit-testable on JVM and JS.

### 4.4 Feeding lifecycle transitions

Artwork core cannot see ordering, so transitions arrive via a new inbound method
`artworkService.ownerOutcome(owner, OwnerOutcome.{InCart, RemovedFromCart, Placed, Cancelled, Completed}, at)`:

- `StorefrontFacade` calls it on add/remove cart line and checkout (it already calls `reassignOwner` there).
- An app-level subscriber on the `EventBus` maps `OrderCancelled` / completion events → `ownerOutcome`
  (also covers cancellations done from the backoffice).
- `uploadRevision` / `approve` / `reject` mark previous revisions `Superseded` / `Rejected` internally.
- Cart expiry: the cart TTL sweep (if/when carts get one) emits `RemovedFromCart` for its lines; until then the
  sweeper treats `DraftInCart` rows whose cart hasn't been touched for the TTL as expired.

### 4.5 Sweeper

- `ArtworkRetentionSweeper` fiber started by `mpbuilder.app.Main` (Postgres mode), every 15 min:
  `SELECT … WHERE retain_until < now() AND purged_at IS NULL AND NOT legal_hold LIMIT 500 FOR UPDATE SKIP LOCKED`,
  `BlobStorage.delete`, set `purged_at`, write revision tombstone, publish `ArtworkFilesPurged` event.
- Single runner via `pg_try_advisory_lock` (same mechanism `Migrations` uses); idempotent (delete-if-exists).
- Also reconciles: files on disk/bucket without a ledger row older than 24 h → delete (catches legacy & bugs).
- `--sweeper-dry-run` flag + metrics (bytes purged, rows, failures) logged per run.
- Backstop once on S3/R2: bucket lifecycle rule expiring `tmp/` and `drafts/` prefixes after 7 days. For that to be
  safe, keys must reflect state → on checkout **copy** draft blobs to `orders/<orderId>/…` (or use neutral keys
  `art/<artworkId>/r<n>/original` + object tags), rather than relying on today's `drafts/` prefix that persists after placement.

### 4.6 Backoffice

- Order detail: show per-file state, retention deadline, "expired" tombstones, **Legal hold** toggle (Manager/Admin).
- Settings (next to Store Delivery/Bank Settings): editable retention policy & quotas (Admin).
- Small storage dashboard: total bytes by state, top 10 owners by bytes, purged last 7 days.
- EN + CS copy in `AdminTranslations`.

---

## 5. Phased rollout

| Phase | Scope | Effort |
|---|---|---|
| **0 — Security quick wins** | S1: sniff + allowlist types, serve with `attachment` + `nosniff` + sandbox CSP; S3/S4: ownership checks on delete, attach-to-cart, checkout and `reassignOwner`; preview cap 2 MiB; revisions cap; per-IP rate limit on `/artwork/drafts`; make limits configurable | ~2–3 days |
| **1 — Ownership, ledger, quotas** | Draft owner = cart (S5); blobs move into artwork context (G7); `artwork.blobs` ledger + contract specs; quotas per session/customer; signed expiring download URLs (S2) | ~1 week |
| **2 — Retention** | `ArtworkRetentionPolicy`, `ownerOutcome`, event subscriber, sweeper with advisory lock & dry-run, tombstones in views/UI, legal hold, backoffice settings & dashboard, one-off backfill of existing files into the ledger (start in dry-run) | ~1–1.5 weeks |
| **3 — Scale** | GCS / on-prem adapter with presigned **direct** uploads (removes base64/80 MB JSON — G6 — and lets the file limit go to 500 MiB), bucket lifecycle backstop, optional content-addressed dedup (sha256 + refcount), Design Studio asset uploads under the same ledger & quotas | later |

Phase 0 alone removes the "free CDN" value (no executable content, no stable public links after phase 1);
phase 2 caps the long-tail disk growth.

---

## 6. Open questions for the business

1. Completed-order retention: is 180 days of originals enough for reprints, or do we offer "reorder from history"
   (→ longer for signed-in customers, maybe B2B-only)?
2. Which professional formats must be accepted (EPS, AI, PSD, ZIP of fonts)? Archives are the riskiest for abuse.
3. Should customers get an email before their completed-order files are purged?
4. Do B2B agreements get larger quotas / longer retention (contractual)?
5. Target storage capacity for the 70/90 % watermarks.

## 7. Design Studio note

Design assets (`AssetStorage.DeviceOnly` → `Uploaded(storageKey)`) will become a second ingress. They should reuse
the same ledger, quotas and lifecycle (owner = design project, which becomes `OrderOpen` on submit), and
`DesignOps` already knows `usedAssetIds`, so unreferenced uploaded assets can be marked `Superseded` on save.
