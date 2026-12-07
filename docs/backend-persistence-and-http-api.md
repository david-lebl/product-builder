# Backend Persistence, HTTP API & Artwork Blob Storage

> Phases 3, 4 and 5.1 of [docs_roadmap/platform_roadmap.md](../docs_roadmap/platform_roadmap.md):
> PostgreSQL persistence (**kyo-sql**), the HTTP API (**kyo-http**) with frontend network wiring,
> and the `BlobStorage` port for artwork files. The whole backend runs on **Kyo** — see
> [§8 Kyo conventions](#8-kyo-conventions).

## 1. Two runtime modes, zero UI changes

```
              Kyo UI (ui / ui-admin / ui-calculator)
                         │  StorefrontFacade / BackofficeClient
          ┌──────────────┴───────────────┐
 Mode A: static (default)        Mode B: window.__API_BASE_URL__ set
 SampleShowcaseRuntime facades      HttpStorefrontFacade / HttpBackofficeFacade
                                         │  JSON over HTTP (kyo-schema); fetch in the browser,
                                         │  kyo-http client on the JVM
                                         ▼
                                 <bff>/02-i-http kyo-http routes, mounted by backend/app
                                 (kyo-http server, OpenAPI at /openapi.json, Swagger UI at /docs)
                                         │
                                 backend/app (ProdMain, Postgres) | backend/app-dev (MemoryMain, DevPostgresMain)
                                         │
                     StorefrontFacade & BackofficeFacade (Kyo effects)
                                         │
                    context services ── *Repository ports (private[ctx])
                          ├─ in-memory adapters (backend/sample, AtomicRef)
                          └─ PostgreSQL adapters (backend/<ctx>/02-o-db, kyo-sql)
```

The facades already speak Kyo (`A < (Async & Abort[E])`), so the storefront UI uses `StorefrontFacade` directly
(the static demo additionally hands `StorefrontState.init` its OTP inbox lookup) and `BackofficeClient.fromFacade`
is a plain pass-through. The HTTP clients **implement the same facade
traits**, so the JVM test-suite drives the real server through the very same client code the browser
uses (only the raw transport differs).

## 2. Module map

| Module | Platform | Purpose |
|---|---|---|
| `backend/json` | JVM + JS | kyo-schema `Schema`s for every public domain type (shared by JSONB rows and the HTTP wire). Opaque types decode through their validating smart constructors (`JsonSupport.validated`); id/enum-keyed maps encode as JSON objects. |
| `backend/platform` | JVM | `Database` (kyo-sql `SqlClient` pool, native PostgreSQL wire driver), `Migrations` (per-schema, advisory-locked runner), `PostgresIdSequence`, `LocalFileBlobStorage`. Test fixture `PostgresTestSupport` (kyo-pod container or `TEST_DATABASE_URL`). |
| `backend/customers/02-o-ares` | JVM + JS | `AresCompanyRegistry` — the `CompanyRegistry` port over the Czech ARES REST API (IČO autofill); transport = kyo-http client (`scala-jvm`) / `window.fetch` (`scala-js`, ARES allows any origin). See [company-registry-autofill.md](company-registry-autofill.md). |
| `backend/<ctx>/02-o-db` | JVM | PostgreSQL repositories for `identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork` + their migrations (`db/migration/<ctx>/V*.sql`). |
| `backend/api-kernel` | JVM + JS | `mpbuilder.api`: error envelope `ApiError`, status mapping (`ApiConventions.statusOf`), health payload, shared schemas. JVM-only `src/main/scala-jvm`: kyo-http helpers (`ApiServer`: bearer extraction, opaque path codecs, OpenAPI docs helper). |
| `backend/storefront/01-i-http-api` | JVM + JS | `mpbuilder.storefront.http.api`: request DTOs, `StorefrontApiCodecs`, URL layout `StorefrontApi`. |
| `backend/storefront/02-i-http` | JVM | `StorefrontRoutes` — kyo-http `HttpRoute`s + handlers bound to `StorefrontFacade` (32 routes). |
| `backend/backoffice/01-i-http-api` | JVM + JS | `mpbuilder.backoffice.http.api`: request DTOs, `BackofficeApiCodecs`, URL layout `BackofficeApi`. |
| `backend/backoffice/02-i-http` | JVM | `BackofficeRoutes` — kyo-http routes bound to `BackofficeFacade` (70 routes, grouped per area). |
| `backend/app` | JVM | Composition root (`KyoApp`): config, per-context Postgres wiring (`mpbuilder.<ctx>.wiring`), DB seeder, server assembly (`mpbuilder.app.http.ApiHttpServer`: both BFFs + system routes, OpenAPI, CORS). |
| `modules/ui-http-client` | JVM + JS | Shared transport (`ApiCaller`, `HttpTransport`, `PlatformHttpTransport` = kyo-http client on `scala-jvm` / `window.fetch` on `scala-js`) plus decoupled `storefront` (`HttpStorefrontFacade`, `StorefrontHttpClients`) and `backoffice` (`HttpBackofficeFacade`, `BackofficeHttpClients`) submodules; the default transport is counted in `HttpTransport.activity` (re-exported on `*HttpClients.activity`, driving the top progress bar, see [ui-loading-indicators.md](ui-loading-indicators.md)). |

Manufacturing stays in-memory in both modes (deferred to its own chapter, per the roadmap).

## 3. Running

> Step-by-step instructions: [running-the-platform.md](running-the-platform.md).

```bash
# Mode B with in-memory storage (no database needed)
PORT=8080 ./mill backend.app-dev.run

# Mode B with PostgreSQL
docker compose up -d postgres
./mill backend.app-dev.runMain mpbuilder.app.dev.DevPostgresMain

# Point a static SPA at the API: set this before loading main.js
<script>window.__API_BASE_URL__ = "http://localhost:8080";</script>
# …or for the calculator widget: MPCalculator.mount("#calc", { apiBaseUrl: "http://localhost:8080" })
```

Configuration is environment-only; see the full table in [running-the-platform.md §4](running-the-platform.md#4-server-options).

Endpoints: `GET /healthz`, `GET /readyz` (checks the DB), `GET /openapi.json` (generated by kyo-http
from the routes), `GET /docs` (Swagger UI), `/api/v1/storefront/**` (32 routes),
`/api/v1/admin/**` (70 routes, bearer token), `GET /api/v1/blobs/<key>`.

Demo logins are the same as the static demo (`admin@printshop.cz` / `staff1234`,
`jan@printshoppro.cz` / `demo1234`). In server mode OTP codes are written to the server log
(`[DEV OTP DELIVERY]`) until transactional e-mail exists.

## 4. Persistence design (kyo-sql)

* **Native driver, no JDBC.** `kyo-sql-postgres` speaks the PostgreSQL wire protocol on kyo-net with its
  own pool; `Database.run` / `tx` / `attempt` wrap `DB.run(client)` (+ `DB.transaction`). Repository
  ports are `A < Async`, so unexpected SQL errors become panics; `attempt` surfaces typed `DbError`s.
* **Schema per bounded context.** Each context owns a PostgreSQL schema (`identity`, `customers`,
  `catalog`, `pricing`, `ordering`, `artwork`, plus `platform`) with its **own history table**
  (`<schema>.schema_migrations`), so contexts migrate independently. `Migrations` applies the scripts a
  `MigrationSet` lists (in order, each in its own transaction, under a PostgreSQL advisory lock) and
  refuses to start if an applied script's SHA-256 changed. Never edit an applied script — add `V<n+1>__*.sql`
  and append it to the context's `MigrationSet`.
* **Relational tables for transactional data.** `identity`, `customers`, `ordering`, `artwork` and
  `pricing.promo_codes` are fully relational: one column per scalar field, value objects flattened into column groups
  (`billing_*`, `principal_*`, `shipping_*`), ADTs as a discriminator column plus nullable payload
  columns guarded by `CHECK` constraints (e.g. `payment_terms` + `credit_*`, `delivery_kind` +
  `pickup_location_id` / `courier_service_id`, order `status` + `status_reason`), and collections in
  child tables keyed by `(parent_id, position|seq)` with `ON DELETE CASCADE` (shipping addresses,
  contacts, notes, audit log, cart/order lines, line artwork links, revisions, preflight checks).
  Adapters read rows into private `*Row` case classes (`given SqlNaming = SqlNaming.SnakeCase` maps
  `camelCase` fields to `snake_case` columns) and assemble aggregates with one query per child table
  (`WHERE parent_id = ANY($ids)`); `save` upserts the parent and replaces mutable child rows in one
  transaction. Domain value types bind directly as columns via `mpbuilder.platform.db.SqlColumns` /
  `SharedColumns` (reads go through the validating smart constructors; a corrupt value is a defect).
* **JSONB only for document-shaped data.** The `catalog` (catalog + ruleset) and `pricing`
  (pricelists, customer agreements, cost sheets) configuration aggregates stay `doc JSONB` columns
  (`Sql.jsonColumn`, kyo-schema) beside indexed key columns; in `ordering`, a line's frozen
  `ProductSnapshot` (`product JSONB`, it mirrors the catalog configuration model and is only read back
  whole) and localized delivery-option texts (`{"En": …, "Cs": …}`) are JSONB too.
* **Search runs in SQL.** `OrderRepository.search(OrderFilter)` and `CustomerRepository.search(CustomerFilter)`
  replace `listAll` + in-Scala filtering: status / payment status / customer / segment / tier become
  `WHERE` conditions and the free-text query a case-insensitive substring match
  (`strpos(lower(col), $needle) > 0`, so `%`/`_` need no escaping) over the order number, customer name,
  e-mail, company and IČO (orders) or id, primary & additional contacts, company, IČO, DIČ and tags
  (customers, via `EXISTS` sub-queries). Results come back newest first. The reference semantics live in
  the core (`OrderSearch` / `CustomerSearch`), which the in-memory adapters apply directly; the contract
  specs check that Postgres returns exactly the same ids in the same order for a battery of filters.
  `mpbuilder.platform.db.SqlWhere` builds the dynamic clauses with every value bound as a parameter.
  Case-folding of non-ASCII text (`Ň`, `Š`, …) relies on a UTF-8 database locale (the default of the
  `postgres` image).
* **Append-only audit trails.** `ordering.order_status_events` (source of truth for
  `Order.statusHistory`) and `customers.audit_log` are insert-only; `save` appends only unseen entries
  (`ON CONFLICT DO NOTHING`).
* **Configuration documents are cached in memory.** `CatalogDb.service` wraps its repository in
  `CatalogRepository.cached` and `PricingDb.service` wraps pricelists, customer agreements and cost
  sheets in `CachedPricingRepositories` — read-through copies built on `mpbuilder.shared.CachedValue`
  (`AtomicRef` + `Promise`; single-flight load; a failed load is never cached). Every save/delete through the same service drops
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
* **Secure tokens.** Postgres mode wires a `SecureRandom` token generator (the sample runtime keeps
  its deterministic demo tokens).
* **DB seeder.** On an empty database the app seeds the `backend/sample` fixtures (catalog, rules,
  pricelists, agreements, promo codes, cost sheets, customers, delivery settings, demo orders &
  artwork, demo credentials). Every step is idempotent.

> **Upgrading an existing dev database:** the Kyo rewrite changed both the migration history table
> (Flyway → `schema_migrations`) and the JSONB document format (jsoniter → kyo-schema). Recreate local
> databases created before it: `docker compose down -v && docker compose up -d postgres`.

### Contract tests

Each `02-o-db` module runs **the same behavioural suite against the in-memory adapter and
PostgreSQL**, e.g. `./mill 'backend.ordering.02-o-db.test'`. By default `PostgresTestSupport` starts one
`postgres:17-alpine` container per test JVM with **kyo-pod** (Docker or Podman must be running) and creates
a fresh, migrated database per test (dropped on exit). Set `TEST_DATABASE_URL`
(`postgresql://user:pw@host:port/postgres`, a role allowed to `CREATE DATABASE`) to use an existing
server instead (CI, or a Docker VM that cannot forward published ports).

## 5. HTTP API design (kyo-http)

* **Each BFF owns its API**: `01-i-http-api` (cross-compiled DTOs, schemas, URL layout) and `02-i-http`
  (JVM kyo-http routes). The two BFFs compile independently and cannot import each other; route
  constructors are `private[<bff>]` with a public `apply` for the composition root.
* **Routes are typed kyo-http `HttpRoute`s**: path captures (`Capture[OrderId]("orderId")`, decoded through
  the smart constructor), `headerOpt("authorization")`, `bodyJson[T]` / `.response(_.bodyJson[T])`,
  `.metadata(tag, summary)`; the server generates `/openapi.json` from them.
* **Wire format** = kyo-schema JSON from `backend/json`: case classes as objects, sum types as
  `{"Variant": {...}}`, `BigDecimal`/`Money` as JSON strings (no precision loss), id/enum-keyed maps as objects.
* **Errors** are `<status> {"message": "...", "error": {<typed StorefrontError|BackofficeError>}}`.
  Status is derived from the error case (`ApiConventions.statusOf`): 401 (unauthenticated / invalid
  credentials), 403 (forbidden / not owned / wrong principal kind), 404 (`*NotFound`), 409 (already exists /
  in use), else 400. kyo-http maps one concrete error type to one status, so each route module declares one
  envelope case class per status (`BadRequest`, `Unauthorized`, …) with that same wire shape. Clients decode
  the typed error back, so UI error handling is identical in both modes.
* **Sessions.** Every storefront client holds exactly one session, sent as `Authorization: Bearer <SessionToken>`.
  `POST /storefront/session` starts a **guest** session (identity `SessionSubject.Guest(guestId)`, 30-day TTL);
  `POST /auth/login` and `/auth/otp/verify` take the caller's session and **replace** it with a customer session
  (24 h), moving the guest's draft artwork and cart to the customer and revoking the guest token (they answer
  `SignedIn(session, droppedCartLines)`; only customers can sign in here, staff credentials get 403 and the
  caller keeps their session); `POST /auth/logout`
  revokes it and returns a fresh guest session; `GET /session` resolves it (401 once expired → start a new one).
  The session is **required** on everything that reads or writes shopper state (drafts, cart, checkout,
  `/me/**`); catalog and pricing routes take it optionally (B2B prices). Staff sessions are rejected by the
  storefront (`NotAShopperSession`, 403) and required on all `/admin/**` except login. The owner of shopper
  state is the shared-kernel `Shopper` (`Guest(GuestId)` | `Customer(CustomerId)`), derived server-side from
  the session — clients never send owner ids. `POST /session` is rate-limited (`RateLimit.guestSessions`), and
  the API server purges revoked and expired sessions at start-up and hourly.
* **Cart = the session shopper's cart** (`/storefront/cart`, `/cart/lines[/{lineId}]`, `/cart/promo`). Each
  shopper has at most one (`ordering.carts` keyed by `owner_kind, owner_ref`), and it exists only while it has
  lines: the first add creates it in the line's currency, removing the last line, `DELETE /cart/lines` (204) or a
  `FromCart` checkout ends it. `GET /cart`, line removal and promo removal answer `CartResponse(cart: Option)`.
  An artwork backs at most one cart line (409 otherwise). On sign-in a guest's cart moves to the customer or
  merges into their existing cart; lines in another currency are reported back (`droppedCartLines`) instead of
  kept, and carried-over lines keep their guest prices.
* **CORS** is kyo-http's server-wide policy (preflights answered for every route); one origin or `*`.
* **Prices are never accepted from the client.** Requests carry configurations (`ConfigureProductCmd`)
  and IDs; the server prices them. Cart lines are priced at add-to-cart time; a quick-order checkout
  (`CheckoutSource.QuickSingleLine(QuickOrderItem)`) is re-configured and re-priced on every
  options / preview / submit call.
* **Browser transport.** kyo-http's Scala.js client targets Node sockets, so the SPAs use a tiny
  `window.fetch` transport (`modules/ui-http-client/src/main/scala-js`); request building, error decoding
  and JSON are shared (`ApiCaller`).

## 6. Artwork blob storage (Phase 5.1)

* `mpbuilder.shared.BlobStorage` port (`put` / `get` / `delete`, `A < (Async & Abort[BlobError])`) with a
  cross-platform in-memory adapter and the JVM `LocalFileBlobStorage` (atomic writes, `.meta` sidecar,
  strict key validation against path traversal). S3/R2 adapters only need to implement the same trait.
* `ArtworkService` owns uploads: commands carry the raw `FileUpload` and the `Uploader` (`Standard`, `B2b`,
  `Staff`), and the service runs `BlobIngest`, so inline `data:` URLs are decoded and stored under
  `artwork/<id>/r<revision>-<file>` (preview under `<key>.preview`). A refused file is
  `ArtworkError.FileRejected(BlobError)`; a failed domain write deletes the stored files again. `sizeBytes` and the
  **SHA-256 checksum** (pure cross-platform implementation) are recorded on `AssetFileMetadata`.
  When the adapter serves files (server mode), the stored URL becomes `/api/v1/blobs/<key>` so large
  payloads never land in database rows; the static browser mode keeps its data URL.
* Discarding a draft artwork also deletes its stored files.

### Upload limits & abuse protection

Plain Scala settings, changed by editing and redeploying: `ArtworkStoragePolicy.default` (artwork core, shared by
the API server and the static demo) and `RateLimit.uploads` / `RateLimit.guestSessions` (api-kernel). A file-based app config (JSON /
HOCON) can come later for the whole app. See
[analysis/artwork-storage-limits.md](analysis/artwork-storage-limits.md) for the full plan.

* **Formats are detected from the bytes** (`FileFormat.sniff`: PDF, TIFF, PNG, JPEG, WebP, SVG, EPS, PSD) and
  must be listed in `allowedFormats` (`previewFormats` for a separate preview). Archives are not a known
  format, so they can never be enabled. The stored and served MIME type is the detected one, never the
  client's claim. SVGs with scripts, event handlers, `javascript:` URLs, entities or embedded documents are
  rejected.
* **Size limits per tier:** `standard` (anonymous / individuals) and `b2b` (active Business / Agency
  customers) each set `maxFileBytes` and `maxRevisionsPerArtwork`; previews have `maxPreviewBytes`. Staff
  uploads get the larger file limit and no revision cap. A capped revision is refused before anything is
  stored. The HTTP body limit is derived from the policy the server runs with.
* **Only uploaded bytes are accepted:** `data:` URLs are stored, `blob:` URLs pass through, any other URL
  (`https:` …) is rejected.
* **Draft ownership:** a draft belongs to the session's shopper (`ArtworkOwner.Draft(shopper)`). Only that
  shopper can delete it or attach it to a cart line / quick order; checkout fails before the order is placed
  if an attached artwork is not an unclaimed draft. `ArtworkService.reassignOwner` only moves drafts.
* **Rate limit:** the upload routes (`POST /artwork/drafts`, `/me/orders/{id}/artwork`, `…/revisions`) share
  a global budget and, when `trustProxyHeaders` is on (only behind a proxy that sets `X-Real-IP` /
  `X-Forwarded-For`), a per-client budget; over budget → `429` with `Retry-After`.
* **Safe serving:** `GET /api/v1/blobs/<key>` re-detects the type, sends `X-Content-Type-Options: nosniff`,
  serves only raster images and PDF inline (everything else as an attachment) and adds a sandboxing CSP to
  everything except PDF.

## 7. Known limitations / follow-ups

* Password hashing is salted SHA-256 (unchanged from the identity core) — switch to Argon2/bcrypt
  before production.
* Blob downloads are still public (no signed/expiring URLs yet) and nothing expires — artwork storage
  phases 1–2 in [analysis/artwork-storage-limits.md](analysis/artwork-storage-limits.md).
* Uploads travel as base64 inside JSON (limit derived from the artwork policy); a multipart or presigned upload
  endpoint is the next step for large print files.
* The generated `/openapi.json` inlines every body/error schema per route (~9 MB); Swagger UI loads it,
  but slowly.
* CORS allows a single origin (or `*`): kyo-http's server-wide policy has no allow-list.
* Transport failures in the HTTP client surface as panics (UI "unexpected error"), not typed errors.
* Manufacturing has no tables yet; its in-memory state resets on restart.
* The catalog/pricing configuration caches are per process; running several API instances against one
  database needs a version-checked cache or `LISTEN/NOTIFY` invalidation first.

## 8. Kyo conventions

* **Effect rows.** Services return `A < Async` (infallible) or `A < (Async & Abort[E])`; in-memory
  adapters (`AtomicRef`) are `Sync`, which widens to `Async`. No `Env`/`Layer` in production wiring —
  constructors (`XServiceLive.make`, `XSampleWiring.service`, `SampleShowcaseRuntime.make`) wire services
  explicitly; specs may provide services through `Env` (`ShowcaseTestEnv`).
* **Shared helpers** (`mpbuilder.shared.Effects`): `opt.orFail(e)`, `either.orAbort`, `effect.someOrFail(e)`,
  `.either`, `.orNone`, `.ignore`, `.as(x)`, `ref.update(f)` / `ref.modify(f)`, `Effects.traverse`,
  `Effects.failWhen/failUnless`, `Effects.now`. kyo-combinators adds `mapAbort`, `recover`, `orPanic`, `*>`.
* **Validation.** Kyo has no accumulating validation, so `mpbuilder.shared.Validation[E, A]` /
  `NonEmptyChunk` keep the smart-constructor & configuration-engine semantics (all errors at once);
  bridge with `.toAbort` / `.toResult`.
* **Never discard an effect.** A Kyo computation is a value: `def save(...): Unit < Async = ref.updateAndGet(f)`
  compiles via value-discarding and **never runs**. The build enables `-Wvalue-discard`; use `.unit` /
  `ref.update`.
* **Branches.** An `if`/`match` mixing a pure value and an effect needs an ascription
  (`(… ): A < (Async & Abort[E])`) before `.map`/`<-`.
* **Tests** use kyo-test (`class XSpec extends Test[Any]`, `"group" - { "case" in { … } }`, `assert(…)`);
  time-dependent specs use `Clock.withTimeControl`.
