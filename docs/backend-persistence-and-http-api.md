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
 SampleShowcaseRuntime.storefront   HttpStorefrontFacade /
   / BackofficeClient.fromFacade     BackofficeClient.fromFacade(HttpBackofficeFacade)
                                         │  JSON over HTTP (kyo-schema); fetch in the browser,
                                         │  kyo-http client on the JVM
                                         ▼
                                 <bff>/02-i-http kyo-http routes, mounted by backend/app
                                 (kyo-http server, OpenAPI at /openapi.json, Swagger UI at /docs)
                                         │
                                 backend/app   --storage=memory | --storage=postgres
                                         │
                     StorefrontFacade & BackofficeFacade (Kyo effects)
                                         │
                    context services ── *Repository ports (private[ctx])
                          ├─ in-memory adapters (backend/sample, AtomicRef)
                          └─ PostgreSQL adapters (backend/<ctx>/02-o-db, kyo-sql)
```

Storefront UI talks directly to `StorefrontFacade`, while backoffice still uses `BackofficeClient.fromFacade`. The HTTP clients **implement the same facade
traits**, so the JVM test-suite drives the real server through the very same client code the browser
uses (only the raw transport differs).

## 2. Module map

| Module | Platform | Purpose |
|---|---|---|
| `backend/json` | JVM + JS | kyo-schema `Schema`s for every public domain type (shared by JSONB rows and the HTTP wire). Opaque types decode through their validating smart constructors (`JsonSupport.validated`); id/enum-keyed maps encode as JSON objects. |
| `backend/platform` | JVM | `Database` (kyo-sql `SqlClient` pool, native PostgreSQL wire driver), `Migrations` (per-schema, advisory-locked runner), `PostgresIdSequence`, `LocalFileBlobStorage`. Test fixture `PostgresTestSupport` (kyo-pod container or `TEST_DATABASE_URL`). |
| `backend/<ctx>/02-o-db` | JVM | PostgreSQL repositories for `identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork` + their migrations (`db/migration/<ctx>/V*.sql`). |
| `backend/api-kernel` | JVM + JS | `mpbuilder.api`: error envelope `ApiError`, status mapping (`ApiConventions.statusOf`), health payload, shared schemas. JVM-only `src/main/scala-jvm`: kyo-http helpers (`ApiServer`: bearer extraction, opaque path codecs, OpenAPI docs helper). |
| `backend/storefront/01-i-http-api` | JVM + JS | `mpbuilder.storefront.http.api`: request DTOs, `StorefrontApiCodecs`, URL layout `StorefrontApi`. |
| `backend/storefront/02-i-http` | JVM | `StorefrontRoutes` — kyo-http `HttpRoute`s + handlers bound to `StorefrontFacade` (31 routes). |
| `backend/backoffice/01-i-http-api` | JVM + JS | `mpbuilder.backoffice.http.api`: request DTOs, `BackofficeApiCodecs`, URL layout `BackofficeApi`. |
| `backend/backoffice/02-i-http` | JVM | `BackofficeRoutes` — kyo-http routes bound to `BackofficeFacade` (69 routes, grouped per area). |
| `backend/app` | JVM | Composition root (`KyoApp`): config, per-context Postgres wiring (`mpbuilder.<ctx>.wiring`), DB seeder, server assembly (`mpbuilder.app.http.ApiHttpServer`: both BFFs + system routes, OpenAPI, CORS). |
| `modules/ui-http-client` | JVM + JS | `ApiCaller`, `HttpStorefrontFacade`, `HttpBackofficeFacade`, `HttpClients`; transport `PlatformHttpTransport` = kyo-http client (`scala-jvm`) / `window.fetch` (`scala-js`). |

Manufacturing stays in-memory in both modes (deferred to its own chapter, per the roadmap).

## 3. Running

> Step-by-step instructions: [running-the-platform.md](running-the-platform.md).

```bash
# Mode B with in-memory storage (no database needed)
./mill backend.app.run --storage=memory --port=8080

# Mode B with PostgreSQL
docker compose up -d postgres
DATABASE_URL=postgresql://localhost:5432/printcraft ./mill backend.app.run --storage=postgres

# Point a static SPA at the API: set this before loading main.js
<script>window.__API_BASE_URL__ = "http://localhost:8080";</script>
# …or for the calculator widget: MPCalculator.mount("#calc", { apiBaseUrl: "http://localhost:8080" })
```

| Setting | Flag | Env | Default |
|---|---|---|---|
| Storage | `--storage=memory\|postgres` | `STORAGE` | `memory` |
| Bind | `--host`, `--port` | `HOST`, `PORT` | `0.0.0.0`, `8080` |
| CORS origin | `--cors=https://shop.example` | `CORS_ORIGINS` | `*` (or exactly one origin) |
| Blob directory | `--blob-dir` | `BLOB_DIR` | `./data/blobs` |
| Blob URL prefix | `--blob-public-base-url` | `BLOB_PUBLIC_BASE_URL` | `/api/v1/blobs` |
| Skip seeding | `--no-seed` | — | seeding on |
| Database | — | `DATABASE_URL` (`postgresql://host:port/db`; a legacy `jdbc:postgresql://…` URL is accepted), `DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE` | user/pass `printcraft` |

Endpoints: `GET /healthz`, `GET /readyz` (checks the DB), `GET /openapi.json` (generated by kyo-http
from the routes), `GET /docs` (Swagger UI), `/api/v1/storefront/**` (31 routes),
`/api/v1/admin/**` (69 routes, bearer token), `GET /api/v1/blobs/<key>`.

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
  columns guarded by `CHECK` constraints (e.g. `identity.sessions` `subject_kind` `Guest` | `Customer` | `Employee`
  with nullable principal columns for guests, `payment_terms` + `credit_*`, `delivery_kind` +
  `pickup_location_id` / `courier_service_id`, order `status` + `status_reason`, and `ordering.carts`
  keyed by `(owner_kind, owner_ref)` for `Guest` | `Customer` with a unique index on
  `ordering.cart_line_artworks(artwork_id)`), and collections in
  child tables keyed by `(parent_id, position|seq)` (or `(owner_kind, owner_ref, line_id|position)` for carts)
  with `ON DELETE CASCADE` (shipping addresses,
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
* **Catalog versioning.** `catalog.documents` holds the active catalog/ruleset;
  `catalog.document_history` keeps every published version.
* **Atomic promo redemption.** `incrementUsage` is a single `UPDATE … SET current_uses = current_uses + 1`
  (no read-modify-write).
* **Restart-safe IDs.** Facades draw `ord-N`, `art-N`, `line-N`, `ORD-YYYY-N` numbers from the
  `IdSequence` port: in-memory in the static demo, `platform.id_sequence` (starts at 10000) in Postgres.
* **Secure tokens & guest sessions.** Postgres mode wires a `SecureRandom` token generator (the sample runtime keeps
  its deterministic demo tokens). `IdentityService.startGuestSession` issues guest sessions (`30` day TTL, vs
  `24` hours for authenticated sessions), and `Main` runs `IdentityService.purgeEndedSessions` on startup
  and then hourly in a scoped background fiber to prune expired and revoked sessions.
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
* **Auth** is `Authorization: Bearer <SessionToken>`.
  * **Storefront sessions & single cart**: `POST /api/v1/storefront/session` starts an anonymous guest session (`ShopperSession`, `Shopper.Guest`) or resumes a valid shopper session (and re-issues a fresh guest if missing/expired/invalid); `GET /api/v1/storefront/session` requires a shopper bearer token. Pricing/catalog/delivery endpoints accept an optional shopper token (for B2B pricing/eligibility), while all stateful endpoints (`/cart/**`, `/checkout/**`, `/artwork/drafts/**`, `/me/**`) require a valid shopper token (`401` when missing/invalid, `403` `NotAShopperSession` for staff tokens). Draft artworks are owned by the session's `Shopper` (`Shopper.Guest` or `Shopper.Customer`) and checked on read, re-upload, delete, add-to-cart, and checkout. Each `Shopper` owns at most one non-empty cart exposed at `/api/v1/storefront/cart/**` (`GET /cart` -> `CartResponse`, `DELETE /cart/lines` -> `204 No Content`, `OrderError.ArtworkAlreadyInCart` -> `409 Conflict` when attaching a draft already in a cart). `POST /api/v1/storefront/auth/login` and `/auth/otp/verify` accept the active guest token in `Authorization`, verify credentials before upgrading, transfer owned draft artworks (`ArtworkService.transferDrafts`), move or same-currency merge the guest's cart (`CartService.transferCart`, reporting `droppedCartLines` in `SignedIn` when currencies differ), revoke the superseded guest token, and return `SignedIn`; `POST /api/v1/storefront/auth/logout` revokes the current token and returns a fresh guest `AuthSession`. `/me/**` requires an authenticated customer session.
  * **Backoffice**: bearer token required on all `/admin/**` routes except login (`Operator` / `Prepress` / `Manager` / `Admin` RBAC).
* **CORS** is kyo-http's server-wide policy (preflights answered for every route); one origin or `*`.
* **Prices are never accepted from the client.** Requests carry configurations (`ConfigureProductCmd`)
  and IDs; the server prices them. Cart lines are priced at add-to-cart time; a quick-order checkout
  (`CheckoutSource.QuickSingleLine(QuickOrderItem)`) is re-configured and re-priced on every
  options / preview / submit call.
* **Browser transport.** kyo-http's Scala.js client targets Node sockets, so the SPAs use a tiny
  `window.fetch` transport (`modules/ui-http-client/src/main/scala-js`); request building, error decoding
  and JSON are shared (`ApiCaller`).

## 6. Artwork blob storage & upload safety

* `mpbuilder.shared.BlobStorage` port (`put` / `get` / `delete`, `A < (Async & Abort[BlobError])`) with a
  cross-platform in-memory adapter and the JVM `LocalFileBlobStorage` (atomic writes, `.meta` sidecar,
  strict key validation against path traversal). S3/R2 adapters only need to implement the same trait.
* `mpbuilder.shared.FileFormat` (`Pdf`, `Png`, `Jpeg`, `Webp`, `Tiff`, `Svg`, `Eps`, `Psd`) detects the real
  format from magic bytes (scanning the first 1 KiB for `%PDF-`) and validates SVG safety (rejecting `<script>`,
  custom XML entities / `DOCTYPE`, `<iframe>`/`<embed>`/`<object>`, inline `on*=` handlers, and
  `javascript:`/`data:text/` URLs).
* `ArtworkServiceLive` owns `BlobStorage` and `ArtworkStoragePolicy` (neither facade touches `BlobStorage`
  directly). Every upload is checked before decoding/storing:
  * Only `data:` URLs are accepted; `blob:` and external `http(s):` links are rejected.
  * Estimated decoded size is checked before base64 decoding.
  * Size & revision caps depend on `Uploader`: `Standard` (50 MiB, 10 revisions), `B2b` via `CustomerView.isActiveB2b`
    (100 MiB, 25 revisions), and `Staff` (100 MiB, uncapped `Option[Int] = None`).
  * Detected MIME type is stored on `AssetFileMetadata` (client-claimed MIME is ignored), with `SHA-256` checksum
    under `artwork/<id>/r<rev>-<sanitized>` (preview under `<key>.preview`).
* Failed previews delete the already-stored original, failed repository writes clean up stored blobs via
  `Effects.onAbort`, and deleting a draft removes all of its revision blobs.
* `GET /api/v1/blobs/<key>` re-detects `FileFormat` from bytes on every download, sets
  `X-Content-Type-Options: nosniff`, serves `inline` only for PDF and inline-safe raster images (PNG, JPEG, WebP) and
  `attachment; filename="..."` otherwise (including SVG), and sends `Content-Security-Policy: default-src 'none'; sandbox`
  on every response except PDF.

## 7. Known limitations / follow-ups

* Password hashing is salted SHA-256 (unchanged from the identity core) — switch to Argon2/bcrypt
  before production.
* Blob downloads are not access-controlled (keys are unguessable-ish but not secret); draft artwork
  mutations (`GET`/`POST`/`DELETE /artwork/drafts/{id}`) require the owning shopper session.
* Uploads travel as base64 inside JSON (HTTP max content length derived from `ArtworkStoragePolicy.default.maxHttpRequestBytes`);
  a multipart or presigned upload endpoint is the next step for larger print files.
* The generated `/openapi.json` inlines every body/error schema per route (~9 MB); Swagger UI loads it,
  but slowly.
* CORS allows a single origin (or `*`): kyo-http's server-wide policy has no allow-list.
* Transport failures in the HTTP client surface as panics (UI "unexpected error"), not typed errors.
* Manufacturing has no tables yet; its in-memory state resets on restart.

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
