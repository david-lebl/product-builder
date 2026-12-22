# Backend Persistence, HTTP API & Artwork Blob Storage

PostgreSQL persistence (postgres.js, plain SQL), the Fastify HTTP API driven by endpoint contracts, and the
`BlobStorage` port for uploaded files.

## 1. Two modes, two sets of bundles, zero UI changes

```
              Solid UI (ui/storefront · ui/backoffice · ui/calculator)
                         │  StorefrontFacade / BackofficeFacade
          ┌──────────────┴───────────────┐
 Static demo (GitHub Pages)        Production (Docker image)
 apps/web/demo, demo-calculator     apps/web/storefront, backoffice, calculator
 createShowcaseRuntime() facades    HttpClients.storefront / .backoffice (API = page origin,
                                         │  or window.__API_BASE_URL__ for another origin)
                                         │  JSON over fetch, typed by the endpoint contract
                                         ▼
                                 <bff>/02-i-http Fastify routes, mounted by apps/server/core
                                 (OpenAPI at /openapi.json, Swagger UI at /docs)
                                         │
                                 apps/server/prod (main.ts, PostgreSQL) | apps/server/dev (memory-main.ts, postgres-main.ts)
                                         │
                     StorefrontFacade & BackofficeFacade
                                         │
                     assembleApp (apps/runtime/wiring) over one ContextAdapters family
                                         │
                    context services ── repository ports (@mpb/<ctx>-core/ports)
                          ├─ in-memory adapters (modules/<ctx>/02-o-memory) — createMemoryAdapters
                          └─ PostgreSQL adapters (modules/<ctx>/02-o-db) — createPostgresAdapters
```

Each mode is its own bundle (one `apps/web` folder per app × mode), so a production bundle cannot contain the
in-memory runtime and the demo cannot contain the HTTP client.

The facades are plain objects of async methods returning `Result`. The HTTP clients **implement the same facade
types**, so the test suites drive the real server through the very client code the browser uses.

## 2. Module map

| Module | Purpose |
|---|---|
| `platform/db` | `Database` (postgres.js pool: `run`, `tx`, `attempt`), `migrate` / `migrationSet` (per-schema, advisory-locked runner), `postgresIdSequence`. Test support `@mpb/platform-db/testing`: `testDatabase` (Testcontainers or `TEST_DATABASE_URL`). |
| `platform/blob` | `createLocalFileBlobStorage`, `openGcsBlobStorage` |
| `modules/<ctx>/02-o-db` | PostgreSQL repositories of `identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications`, each with its `migrations/V*.sql` |
| `modules/customers/02-o-ares` | `createAresCompanyRegistry` — the `CompanyRegistry` port over the Czech ARES REST API, on `fetch` (Node and browsers; ARES allows any origin). See [company-registry-autofill.md](../features/company-registry-autofill.md). |
| `modules/api-kernel` | Contracts (`endpoint`, `endpointGroup`, `defineApi`), `createApiClient`, the `ApiError` envelope, `statusOf`, `BlobPaths`, upload wire types. `@mpb/api-kernel/server`: `registerApi`, `openApiDocument`, `RateLimiter`. |
| `modules/storefront/01-i-http-api`, `02-i-http` | `StorefrontApi`: request schemas and 56 endpoints · `registerStorefrontRoutes`: handlers calling `StorefrontFacade` |
| `modules/backoffice/01-i-http-api`, `02-i-http` | `BackofficeApi`: request schemas and 77 endpoints · `registerBackofficeRoutes` |
| `apps/server/{core,prod,dev}` | `core`: `createApiServer` (both BFFs + system routes, OpenAPI, CORS), `AppRuntime`, `runServer`. `prod`: `main.ts`, `ConfigReaders`, `createPostgresAdapters`, `openPostgresRuntime`. `dev`: `memory-main.ts`, `postgres-main.ts`, demo seeder. |
| `ui/http-client` | `HttpClients` (`storefront`, `backoffice`, `storefrontUploads`, `backofficeUploads`, `blobLinks`), `trackedFetch` (counts requests for the [progress bar](ui-design-system.md#loading-indicators--skeletons)), `xhrBinaryUpload` (`XMLHttpRequest`, for byte progress; not counted) |

Manufacturing stays in memory in both modes.

## 3. Running

Commands: [HOW_TO_RUN.md](../../HOW_TO_RUN.md); configuration is environment-only, see
[its table](../../HOW_TO_RUN.md#server-environment-variables).

Endpoints: `GET /healthz`, `GET /readyz` (checks the database), `GET /openapi.json`, `GET /docs` (Swagger UI),
`/api/v1/storefront/**`, `/api/v1/admin/**` (bearer token), `GET /api/v1/blobs/<key>`.

Demo logins are the same as in the static demo. In server mode OTP codes go through the configured `MAIL` transport
(default `log` writes them to the server log).

## 4. Persistence design

* **Plain SQL through postgres.js.** `Database.open(config, migrationSets)` opens the pool and runs the migrations.
  Adapters write tagged templates inside `db.run(sql => …)` (auto-commit) or `db.tx(sql => …)` (transaction); values
  are always bound as parameters. Repository methods return plain promises: an unexpected SQL error is a defect and
  throws. `db.attempt` turns a unique violation (SQLSTATE `23505`) into a typed `DbError`.
* **Schema per bounded context.** Each context owns a PostgreSQL schema (`identity`, `customers`,
  `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications`, plus `platform`) with its **own history table**
  (`<schema>.schema_migrations`), so contexts migrate independently. `migrate` applies the scripts a
  `MigrationSet` lists (in order, each in its own transaction, under a PostgreSQL advisory lock) and
  refuses to start if an applied script's SHA-256 changed. Never edit an applied script — add `V<n+1>__*.sql`
  and append it to the context's `MigrationSet`.
* **Relational tables for transactional data.** `identity`, `customers`, `ordering`, `artwork` and
  `pricing.promo_codes` are fully relational: one column per scalar field, value objects flattened into column groups
  (`billing_*`, `principal_*`, `shipping_*`), unions as a discriminator column plus nullable payload
  columns guarded by `CHECK` constraints (e.g. `payment_terms` + `credit_*`, `delivery_kind` +
  `pickup_location_id` / `courier_service_id`, order `status` + `status_reason`), and collections in
  child tables keyed by `(parent_id, position|seq)` with `ON DELETE CASCADE` (shipping addresses,
  contacts, notes, audit log, cart/order lines, line artwork links, revisions, preflight checks).
  Adapters assemble aggregates with one query per child table (`WHERE parent_id = ANY(${ids})`) and decode them
  through the domain's Zod schemas, so a corrupt value is a defect; `save` upserts the parent and replaces mutable
  child rows in one transaction. `numeric` columns travel as strings, never as `number`.
* **JSONB only for document-shaped data.** The `catalog` (catalog + ruleset) and `pricing`
  (pricelists, customer agreements, cost sheets) configuration aggregates stay `doc JSONB` columns (written with
  `sql.json`, read through the Zod schema) beside indexed key columns; in `ordering`, a line's frozen
  `ProductSnapshot` (`product JSONB`, it mirrors the catalog configuration model and is only read back
  whole) and localized delivery-option texts (`{"En": …, "Cs": …}`) are JSONB too.
* **Search runs in SQL.** `OrderRepository.search(OrderFilter)` and `CustomerRepository.search(CustomerFilter)`
  filter in the database: status / payment status / customer / segment / tier become
  `WHERE` conditions and the free-text query a case-insensitive substring match
  (`strpos(lower(col), $needle) > 0`, so `%`/`_` need no escaping) over the order number, customer name,
  e-mail, company and IČO (orders) or id, primary & additional contacts, company, IČO, DIČ and tags
  (customers, via `EXISTS` sub-queries). Results come back newest first. The reference semantics live in
  the core (`OrderSearch` / `CustomerSearch`), which the in-memory adapters apply directly; the contract
  specs check that Postgres returns exactly the same ids in the same order for a battery of filters.
  Case-folding of non-ASCII text (`Ň`, `Š`, …) relies on a UTF-8 database locale (the default of the
  `postgres` image).
* **Append-only audit trails.** `ordering.order_status_events` (source of truth for
  `Order.statusHistory`) and `customers.audit_log` are insert-only; `save` appends only unseen entries
  (`ON CONFLICT DO NOTHING`).
* **Configuration documents are cached in memory.** `createPostgresCatalogService` wraps its repository in
  `cachedCatalogRepository` and `createPostgresPricingService` wraps pricelists, customer agreements and cost
  sheets in `createCached*Repository` — read-through copies built on `CachedValue` of `@mpb/shared`
  (single-flight load; a failed load is never cached). Every save/delete through the same service drops
  the copy, so the next read sees the write; a load still running when a write lands answers its waiters
  but is never cached. Promo codes (usage counters) are always read from the database. **Assumption:** one
  application instance per database — writes from another instance or manual SQL are only seen after a
  restart. With the caches, a 12-quantity price matrix costs one DB round trip (its quote-ID draw).
* **Catalog versioning.** `catalog.documents` holds the active catalog/ruleset;
  `catalog.document_history` keeps every published version.
* **Atomic promo redemption.** `incrementUsage` is a single `UPDATE … SET current_uses = current_uses + 1`
  (no read-modify-write).
* **Restart-safe IDs.** Facades draw `ord-N`, `art-N`, `line-N`, `ORD-YYYY-N` numbers from the
  `IdSequence` port: in-memory in the static demo, `platform.id_sequence` (starts at 10000) in Postgres.
* **Secure tokens.** PostgreSQL mode wires `createSecureTokenGenerator` (the in-memory runtime keeps
  its deterministic demo tokens).
* **DB seeder.** On an empty database the app seeds the `apps/runtime/seed` bootstrap data (catalog, rules,
  pricelists, agreements, promo codes, cost sheets) and, in dev, the `apps/runtime/demo-data` fixtures (customers, delivery settings, demo orders &
  artwork, demo credentials). Every step is idempotent.

### Contract tests

Each `02-o-db` package runs **the same behavioural suite against the in-memory adapter and PostgreSQL**, e.g.
`pnpm vitest run modules/ordering/02-o-db`. `testDatabase` starts one `postgres:17-alpine` container per test process
with **Testcontainers** (Docker or Podman must be running; colima's socket is found automatically) and creates a
fresh, migrated database per suite. Set `TEST_DATABASE_URL` (`postgresql://user:pw@host:port/postgres`, a role allowed
to `CREATE DATABASE`) to use an existing server instead.

## 5. HTTP API design

* **One contract per BFF.** `StorefrontApi` / `BackofficeApi` (`01-i-http-api`) declare every endpoint once: method,
  path, authentication, Zod schemas of path, query, headers, body and response. `registerApi` turns the contract into
  Fastify routes, `createApiClient` into a typed `fetch` client, and `openApiDocument` into `/openapi.json`. The handler
  objects in `02-i-http` are typed by the contract, so a missing or mistyped handler does not compile. The two BFFs
  cannot import each other.
* **Bodies.** JSON requests are parsed by the endpoint's Zod schema (anything malformed: `400 {name, message}`).
  An `octets` body (upload parts) is streamed to the handler; a `download` response streams a file with its
  `Content-Length`.
* **Wire format** = `JSON.stringify` of the domain value: absent fields left out, string enums as strings (`"CZK"`),
  unions as `{"_tag": "Variant", …fields}`, decimals and `Money` as JSON strings (no precision loss), maps as objects.
  The same schemas decode JSONB documents. The golden files in `fixtures/golden` pin the format.
* **Errors** are `<status> {"message": "...", "error": {<typed StorefrontError|BackofficeError>}}`.
  Status is derived from the error case (`statusOf` in `@mpb/api-kernel`): 401 (unauthenticated / invalid
  credentials), 403 (forbidden / not owned / wrong principal kind), 404 (`*NotFound`), 409 (already exists /
  in use), else 400. Clients decode
  the typed error back, so UI error handling is identical in both modes; anything else a server answers (or no answer)
  is thrown as `ApiTransportError`.
* **Sessions.** Every storefront client holds exactly one session, sent as `Authorization: Bearer <SessionToken>`.
  `POST /storefront/session` starts a **guest** session (identity a `Guest` subject, 30-day TTL);
  `POST /auth/login` and `/auth/otp/verify` take the caller's session and **replace** it with a customer session
  (24 h), moving the guest's draft artwork and cart to the customer and revoking the guest token (they answer
  `SignedIn(session, droppedCartLines)`; only customers can sign in here, staff credentials get 403 and the
  caller keeps their session); `POST /auth/logout`
  revokes it and returns a fresh guest session; `GET /session` resolves it (401 once expired → start a new one).
  The session is **required** on everything that reads or writes shopper state (drafts, cart, checkout,
  `/me/**`); catalog and pricing routes take it optionally (B2B prices). Staff sessions are rejected by the
  storefront (`NotAShopperSession`, 403) and required on all `/admin/**` except login. The owner of shopper
  state is the shared-kernel `Shopper` (`Guest` | `Customer`), derived server-side from
  the session — clients never send owner ids. `POST /session` is rate-limited (`RateLimits.guestSessions`), and
  the API server purges revoked and expired sessions at start-up and hourly.
* **Cart = the session shopper's cart** (`/storefront/cart`, `/cart/lines[/{lineId}]`, `/cart/promo`). Each
  shopper has at most one (`ordering.carts` keyed by `owner_kind, owner_ref`), and it exists only while it has
  lines: the first add creates it in the line's currency, removing the last line, `DELETE /cart/lines` (204) or a
  `FromCart` checkout ends it. `GET /cart`, line removal and promo removal answer `CartResponse` (`cart` absent when there is none).
  An artwork backs at most one cart line (409 otherwise). On sign-in a guest's cart moves to the customer or
  merges into their existing cart; lines in another currency are reported back (`droppedCartLines`) instead of
  kept, and carried-over lines keep their guest prices.
* **CORS** (`installCors`) covers every route, unknown ones included; one origin or `*`.
* **Prices are never accepted from the client.** Requests carry configurations (`ConfigureProductCmd`)
  and IDs; the server prices them. Cart lines are priced at add-to-cart time; a quick-order checkout
  (`CheckoutSource` `QuickSingleLine`) is re-configured and re-priced on every
  options / preview / submit call.
* **Upload client.** The transport of `HttpClients.storefrontUploads` / `backofficeUploads` (the `UploadTransport` port of
  `ui/files`) announces the file, then follows the `UploadInstruction` generically: `parts` → each part sliced with the
  host's `FileSlicer` and `PUT` to `url + n` (root-relative URLs resolved against the API base) until `complete`;
  `single` → the whole file in one request with the given method / URL / headers. The bearer token is sent only to API
  URLs, never to another host (presigned store URLs). Bytes go through the `BinaryUpload` port, in the browser
  `XMLHttpRequest` (`xhr.upload.onprogress` → `TransferProgress` = completed parts + current part's sent bytes; an
  `AbortSignal` stops the transfer). A request that fails in transit is re-sent once (the server accepts the previous
  part again); error envelopes map to `UploadIssue` (`UploadIssue.fromStorefront` / `.fromBackoffice`), anything else
  to `Failed`.

## 6. Artwork blob storage & staged uploads

* `BlobStorage` (`@mpb/shared`) is a streaming port (`put` / `stat` / `open` / `copy` / `move` / `delete`, each an
  `AsyncResult<…, BlobError>`; `ByteStream = AsyncIterable<Uint8Array>`) with three adapters: `inMemoryBlobStorage`
  (isomorphic), `createLocalFileBlobStorage` (atomic writes) and `openGcsBlobStorage`. The last two never hold a whole
  object in memory.
* **Files arrive as staged uploads, independent of where the bytes travel:**
  1. `POST <bff>/uploads` `{purpose: Original|Preview, fileName, sizeBytes}` → `201` `UploadInstruction`, a
     flat object tagged by `kind`. The exact size is checked against the caller's limit before a byte is sent.
     Today it is always `{"kind": "parts", uploadId, url: "<bff>/uploads/<id>/parts/", partSize, headers,
     expiresAt}`; a store offering `DirectUploads` (e.g. GCS signed URLs) would answer `{"kind": "single",
     uploadId, method: "PUT"|"POST", url, headers, expiresAt}` instead — one request with the whole file. Clients
     run whichever transfer they are told. The transfer mode is recorded on the upload (`UploadTransfer`), so parts
     sent for a direct upload are refused (`409 UploadTransferMismatch`). An owner may have at most
     `ArtworkStoragePolicy.maxOpenUploads` (20) unexpired uploads open (`429 TooManyOpenUploads`).
  2. **Parts** (`UploadParts`): `PUT {url}{n}` for `n = 0 … ceil(sizeBytes / partSize) - 1`, each body exactly
     `partSize` raw bytes (never multipart) of the file from offset `n * partSize`, the last one the non-empty rest
     → `200` `UploadReceipt`: `{"kind": "partStored", uploadId, nextPart}` or, for the last part,
     `{"kind": "complete", uploadId, fileName, sizeBytes, sha256, format}`. Parts are accepted in order (the next one, or
     the previous one again as a retry; otherwise `409 UnexpectedPart`), held to their exact size while they
     stream into `staging/<id>.part<n>`, and part 0 is also checked against the format allowlist, so a wrong file
     type is refused after the first part. The last part assembles the parts and runs the full `ContentIngest`
     (size, SHA-256, format, SVG safety) into `staging/<uploadId>`, then deletes the parts. A refused part is
     never kept and may be resent; a refused whole file discards every part and the upload restarts at part 0.
     A one-part upload is fully verified as its part streams in, so its part is simply moved to `staging/<id>`.
     The last part sent again once the upload is complete (its answer was lost) answers the same `complete`
     receipt without storing anything. Every state change is a compare-and-set on the upload record
     (`StagedUploadRepository.transition`, `UPDATE … WHERE state/next_part/verified_* = expected`): a request that
     loses a race fails with a `409` conflict, and a purged or claimed upload is never written back (bytes a late
     part wrote are deleted again). Only the upload's owner (session shopper / staff member) may send or claim it; a guest's unclaimed uploads
     move to the customer on sign-in (`transferDrafts`).
  3. The artwork routes claim uploads by id (`payload.file = {original, preview?}`): the bytes move to
     `artwork/<artworkId>/r<revision>-<uploadId>` typed with the detected format, and the revision stores
     a `StoredFile` (`key`, `format`, `size`, `sha256`) — never a URL. A claim first reserves its uploads (`Received` →
     `Claiming`, compare-and-set, so a concurrent second claim fails), then moves the bytes and records the
     artwork; if either fails the bytes are moved back and the uploads released (retryable), and only then are the
     records deleted. A direct upload is verified at claim time: its object is first moved from the client's URL
     key `staging/<id>` to `staging/<id>.claimed` (which no presigned request names), verified there and promoted
     from there, so bytes re-sent to the URL after verification are never promoted. `DirectUploads` adapters must
     sign create-only requests (GCS `x-goog-if-generation-match: 0`). Download links are derived at read time
     (`BlobPaths.download(key)` = `/api/v1/blobs/<key>`).
  `<bff>` is `/api/v1/storefront` or `/api/v1/admin` (staff: any staff role, staff limits, no revision cap).
* Unclaimed uploads expire after `ArtworkStoragePolicy.uploadTtl` (24 h); the server's housekeeping
  (`AppRuntime.housekeeping`, run by `startAppServer` at start-up and hourly) purges them — whatever their state —
  with every key that may hold their bytes (`staging/<id>`, `staging/<id>.claimed`, all parts), next to the
  ended-session purge. **Backstop on GCS:** a bucket lifecycle rule deleting objects with prefix `staging/` older
  than 2 days (`{"action": {"type": "Delete"}, "condition": {"age": 2, "matchesPrefix": ["staging/"]}}`) catches
  anything a failed delete or a crash leaves behind.
* Errors map to statuses in `statusOf`: announced/streamed size over the limit `413`,
  unsupported format `415`, unsafe content (scripted SVG) `422`, size mismatch / empty `400`, unknown or foreign
  upload `404`, expired `410`, not yet received / already received / out-of-order part / lost race / wrong
  purpose / wrong transfer mode `409`, too many open uploads `429`, storage failure `503`. The UI maps each to its
  own translated `UploadIssue` (never the server's English message).
* Discarding a draft artwork deletes its stored files; copying a draft copies them server-side.

### Upload limits & abuse protection

Plain constants, changed by editing and redeploying: `ArtworkStoragePolicy.default` (artwork core, shared by
the API server and the static demo) and `RateLimits.uploads` / `RateLimits.guestSessions` (api-kernel). See
[archive/artwork-storage-limits.md](../archive/artwork-storage-limits.md) for the full plan.

* **Formats are detected from the bytes** (`FileFormat.sniff`: PDF, TIFF, PNG, JPEG, WebP, SVG, EPS, PSD) and
  must be listed in `allowedFormats` (`previewFormats` for a separate preview). Archives are not a known
  format, so they can never be enabled. The stored and served MIME type is the detected one, never the
  client's claim. SVGs with scripts, event handlers, `javascript:` URLs, entities or embedded documents are
  rejected.
* **Size limits per tier:** `standard` (anonymous / individuals) and `b2b` (active Business / Agency
  customers) each set `maxFileBytes` and `maxRevisionsPerArtwork`; previews have `maxPreviewBytes`. Staff
  uploads get the larger file limit and no revision cap. A capped revision is refused before any upload is
  claimed. The HTTP body limit is one upload part plus 1 MiB (`uploadPartSize` = 8 MiB, so 9 MiB); a larger declared body is
  answered `413` before routing, one of unknown length while it is read. When a part is refused mid-stream the route
  reads and drops the rest of its body, so the client can read the answer.
* **Draft ownership:** a draft belongs to the session's shopper (`ArtworkOwner` `Draft`). Only that
  shopper can delete it or attach it to a cart line / quick order; checkout fails before the order is placed
  if an attached artwork is not an unclaimed draft. `ArtworkService.reassignOwner` only moves drafts.
* **Rate limit:** the upload routes (`POST /api/v1/{storefront,admin}/uploads` and every
  `PUT …/uploads/{id}/parts/{n}`) share a global budget (`RateLimits.uploads`: 6000 requests / 10 min) and, when `trustProxyHeaders` is on (only behind a proxy that sets `X-Real-IP` /
  `X-Forwarded-For`), a per-client budget; over budget → `429` with `Retry-After`.
* **Safe serving:** `GET /api/v1/blobs/<key>` streams the object from the store with its stored (verified) type,
  sends `X-Content-Type-Options: nosniff`, serves only `inlineSafe` formats inline (everything else,
  SVG included, as an attachment named after the key's last segment) and adds a sandboxing CSP to everything
  except PDF. Keys under `staging/` (unverified upload bytes), private Design Studio originals
  and manufacturing PDFs are never served here (`404`; matched case-insensitively), and no key segment
  may start with `.` (adapters' temp files are unaddressable).

## 7. Known limitations / follow-ups

* Password hashing is salted SHA-256 — switch to Argon2/bcrypt before production.
* Blob downloads are still public (no signed/expiring URLs yet) and stored artwork never expires (only unclaimed uploads do) — artwork storage
  phases 1–2 in [archive/artwork-storage-limits.md](../archive/artwork-storage-limits.md).
* Files travel through the API server. Direct-to-store uploads (`DirectUploads`, e.g. GCS signed URLs) would remove the
  bytes from it entirely; clients already handle their `"single"` instruction.
* CORS allows a single origin (or `*`); there is no allow-list yet.
* Transport failures in the HTTP client are thrown (UI "unexpected error"), not typed errors.
* Manufacturing has no tables yet; its in-memory state resets on restart.
* The catalog/pricing configuration caches are per process; running several API instances against one
  database needs a version-checked cache or `LISTEN/NOTIFY` invalidation first.
