# Backend Persistence, HTTP API & Artwork Blob Storage

> Phases 3, 4 and 5.1 of [archive/platform-roadmap.md](../archive/platform-roadmap.md):
> PostgreSQL persistence (**Magnum** over JDBC + HikariCP), the HTTP API (**zio-http** Endpoint API) with frontend
> network wiring, and the `BlobStorage` port for artwork files. The whole backend runs on **ZIO 2**; the Kyo UI calls
> the ZIO facades through kyo-zio — see [§8 ZIO conventions](#8-zio-conventions).

## 1. Two modes, two sets of bundles, zero UI changes

```
              Kyo UI (ui/storefront · ui/backoffice · ui/calculator)
                         │  StorefrontFacade / BackofficeFacade
          ┌──────────────┴───────────────┐
 Static demo (GitHub Pages)        Production (Docker image)
 apps/web/demo, demo-calculator     apps/web/storefront, backoffice, calculator
 SampleShowcaseRuntime facades      HttpStorefrontFacade / HttpBackofficeFacade (API = page origin,
                                         │  or window.__API_BASE_URL__ for another origin)
                                         │  JSON over HTTP (jsoniter-scala); fetch in the browser,
                                         │  zio-http client on the JVM
                                         ▼
                                 <bff>/02-i-http zio-http Endpoint routes, mounted by apps/server/prod
                                 (zio-http/Netty server, OpenAPI at /openapi.json, Swagger UI at /docs)
                                         │
                                 apps/server/prod (ProdMain, Postgres) | apps/server/dev (MemoryMain, DevPostgresMain)
                                         │
                     StorefrontFacade & BackofficeFacade (ZIO effects)
                                         │
                     AppAssembly (apps/runtime/wiring) over one ContextAdapters family
                                         │
                    context services ── *Repository ports (private[ctx])
                          ├─ in-memory adapters (modules/<ctx>/02-o-memory, ZIO Ref) — MemoryAdapters
                          └─ PostgreSQL adapters (modules/<ctx>/02-o-db, Magnum) — PostgresAdapters
```

Each mode is its own Scala.js bundle (one `apps/web` module per app × mode), so a production bundle cannot link the
in-memory runtime and the demo cannot link the HTTP client.

The facades return ZIO effects (`IO[E, A]`); the Kyo UI calls them directly through kyo-zio (`ZIOs.get(facade.call(…))`
turns one into `A < (Async & Abort[E])`), so the storefront UI uses `StorefrontFacade` and the
backoffice UI uses `BackofficeFacade` directly (the static demo additionally hands `StorefrontState.init` its OTP
inbox lookup). The HTTP clients **implement the same facade
traits**, so the JVM test-suite drives the real server through the very same client code the browser
uses (only the raw transport differs).

## 2. Module map

| Module | Platform | Purpose |
|---|---|---|
| `modules/json` | JVM + JS | jsoniter-scala codecs for every public domain type (shared by JSONB rows, the HTTP wire and browser storage), plus JVM-only zio-schema `Schema`s describing the same JSON for OpenAPI. Opaque types decode through their validating smart constructors. |
| `platform/db`, `platform/blob` | JVM | `Database` (HikariCP pool + Magnum `TransactorZIO` over the PostgreSQL JDBC driver), `Migrations` (per-schema, advisory-locked runner), `PostgresIdSequence`; `LocalFileBlobStorage` / `GcsBlobStorage`. Test fixture `PostgresTestSupport` (Testcontainers container or `TEST_DATABASE_URL`). |
| `modules/customers/02-o-ares` | JVM + JS | `AresCompanyRegistry` — the `CompanyRegistry` port over the Czech ARES REST API (IČO autofill); transport = zio-http `Client` (`scala-jvm`) / `window.fetch` (`scala-js`, ARES allows any origin). See [company-registry-autofill.md](../features/company-registry-autofill.md). |
| `modules/<ctx>/02-o-db` | JVM | PostgreSQL repositories for `identity`, `customers`, `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications` + their migrations (`db/migration/<ctx>/V*.sql`). |
| `modules/api-kernel` | JVM + JS | `mpbuilder.api`: error envelope `ApiError`, status mapping (`ApiConventions.statusOf`), health payload, shared schemas. JVM-only `src/main/scala-jvm`: zio-http helpers (`ApiServer`: bearer extraction, opaque path segments, the per-status `Failure[E]` envelopes, `RouteRegistry` (implements endpoints and collects them for OpenAPI), `octets` binary bodies, downloads, `.doc`; `RateLimiter` `HandlerAspect`). |
| `modules/storefront/01-i-http-api` | JVM + JS | `mpbuilder.storefront.http.api`: request DTOs, `StorefrontApiCodecs`, URL layout `StorefrontApi`. |
| `modules/storefront/02-i-http` | JVM | `StorefrontRoutes` — zio-http `Endpoint`s + handlers bound to `StorefrontFacade` (55 operations). |
| `modules/backoffice/01-i-http-api` | JVM + JS | `mpbuilder.backoffice.http.api`: request DTOs, `BackofficeApiCodecs`, URL layout `BackofficeApi`. |
| `modules/backoffice/02-i-http` | JVM | `BackofficeRoutes` — zio-http `Endpoint`s bound to `BackofficeFacade` (76 operations, grouped per area). |
| `apps/server/{core,prod,dev}` | JVM | `core`: `ApiHttpServer` (both BFFs + system routes, OpenAPI, CORS), `AppRuntime`, `AppServer.run`. `prod`: `ProdMain`, `ConfigReaders`, `PostgresAdapters`, `PostgresRuntime`. `dev`: `MemoryMain`, `DevPostgresMain`, demo seeders. |
| `ui/http-client` | JVM + JS | `ApiCaller`, `HttpStorefrontFacade`, `HttpBackofficeFacade`, `HttpClients`; transport `PlatformHttpTransport` (bodies: `RequestBody.Text` JSON / `RequestBody.Bytes`) = zio-http `Client` (`scala-jvm`) / `window.fetch` (`scala-js`); the default transport is counted in `HttpClients.activity` (drives the top progress bar, see [ui-design-system.md](ui-design-system.md#loading-indicators--skeletons)). Uploads: `HttpUploadTransport` (`HttpClients.storefrontUploads` / `backofficeUploads`) over the `BinaryUpload` port = `XMLHttpRequest` with byte progress (`scala-js`) / zio-http (`scala-jvm`), not counted in `activity`; `HttpClients.blobLinks` = API origin + `BlobPaths.download(key)`. |

Manufacturing stays in-memory in both modes (deferred to its own chapter, per the roadmap).

## 3. Running

> Step-by-step instructions: [HOW_TO_RUN.md](../../HOW_TO_RUN.md).

```bash
# API with in-memory storage (no database needed)
PORT=8080 ./mill apps.server.dev.run

# API with PostgreSQL
docker compose up -d postgres
./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain

# The production bundles (apps.web.storefront / backoffice / calculator) call the page's origin; for an API on
# another origin (e.g. a dev server on :3000), set this before loading main.js — or use ./scripts/dev.scala frontend-api
<script>window.__API_BASE_URL__ = "http://localhost:8080";</script>
# …or for the calculator widget: MPCalculator.mount("#calc", { apiBaseUrl: "http://localhost:8080" })
```

Configuration is environment-only; see the full table in [HOW_TO_RUN.md](../../HOW_TO_RUN.md#server-environment-variables).

Endpoints: `GET /healthz`, `GET /readyz` (checks the DB), `GET /openapi.json` (generated by zio-http's
`OpenAPIGen` from the endpoints), `GET /docs` (Swagger UI), `/api/v1/storefront/**` (55 operations),
`/api/v1/admin/**` (76 operations, bearer token), `GET /api/v1/blobs/<key>`.

Demo logins are the same as the static demo (`admin@printshop.cz` / `staff1234`,
`jan@printshoppro.cz` / `demo1234`). In server mode OTP codes are delivered directly through the configured
`MAIL=log|file|smtp` transport (default `log` writes them to the server log).

## 4. Persistence design (Magnum)

* **JDBC through Magnum.** `Database.make(config, migrationSets)` opens a HikariCP pool (closed with the `Scope`),
  runs the migrations and wraps Magnum's `TransactorZIO`. Adapters write direct-style Magnum inside
  `db.run { … }` / `db.tx { … }` (`sql"… $value".query[Row].run()`, `.update.run()`; blocking calls run on ZIO's
  blocking pool). Repository ports are `UIO`, so unexpected SQL errors become defects; `db.attempt` surfaces typed
  `DbError`s (SQLState `23505` → `UniqueViolation`). Magnum's `sql""` interpolator processes escapes, so a regex
  `\s` in SQL is written `\\s`.
* **Schema per bounded context.** Each context owns a PostgreSQL schema (`identity`, `customers`,
  `catalog`, `pricing`, `ordering`, `artwork`, `design`, `notifications`, plus `platform`) with its **own history table**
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
  Adapters read rows into private `*Row` case classes (`derives DbCodec`; columns are read by position, so the
  `SELECT` list follows the field order) and assemble aggregates with one query per child table
  (`WHERE parent_id = ANY($ids)`, ids bound as a `text[]`); `save` upserts the parent and replaces mutable child rows in one
  transaction. Domain value types bind directly as columns via `mpbuilder.platform.db.SqlColumns` /
  `SharedColumns` (reads go through the validating smart constructors; a corrupt value is a defect).
* **JSONB only for document-shaped data.** The `catalog` (catalog + ruleset) and `pricing`
  (pricelists, customer agreements, cost sheets) configuration aggregates stay `doc JSONB` columns
  (`SqlColumns.json[A]`, jsoniter-scala) beside indexed key columns; in `ordering`, a line's frozen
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
  (`Ref` + `Promise`; single-flight load; a failed load is never cached). Every save/delete through the same service drops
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
  its deterministic demo tokens, `IdentityMemory`'s `SequentialTokenGenerator`).
* **DB seeder.** On an empty database the app seeds the `apps/runtime/seed` bootstrap data (catalog, rules,
  pricelists, agreements, promo codes, cost sheets) and, in dev, the `apps/runtime/demo-data` fixtures (customers, delivery settings, demo orders &
  artwork, demo credentials). Every step is idempotent.

> **Upgrading an existing dev database:** the ZIO rewrite changed the JSON codecs (kyo-schema → zio-schema), so
> JSONB documents written before it may not decode. Recreate local databases created before it:
> `docker compose down -v && docker compose up -d postgres`.

### Contract tests

Each `02-o-db` module runs **the same behavioural suite against the in-memory adapter and
PostgreSQL**, e.g. `./mill 'modules.ordering.02-o-db.test'`. By default `PostgresTestSupport` starts one
`postgres:17-alpine` container per test JVM with **Testcontainers** (Docker or Podman must be running; the build
points Testcontainers at the active Docker context's socket, so colima works too) and creates
a fresh, migrated database per test (dropped on exit). Set `TEST_DATABASE_URL`
(`postgresql://user:pw@host:port/postgres`, a role allowed to `CREATE DATABASE`) to use an existing
server instead (CI, or a Docker VM that cannot forward published ports).

## 5. HTTP API design (zio-http)

* **Each BFF owns its API**: `01-i-http-api` (cross-compiled DTOs, schemas, URL layout) and `02-i-http`
  (JVM zio-http routes). The two BFFs compile independently and cannot import each other; route
  constructors are `private[<bff>]` with a public `apply` for the composition root.
* **Routes are typed zio-http `Endpoint`s**: `Endpoint(Method.POST / base / "orders" / cap[OrderId]("orderId"))`
  (path segments decoded through the smart constructor), `.header(authorizationHeader)`, `.in[T]` / `.out[T]`,
  `.apiErrors` (the error envelopes) and `.doc(tag, summary)`. `RouteRegistry.route(endpoint)(handler)` implements
  each one and records it, so `/openapi.json` is generated from exactly the served endpoints. Binary part bodies
  are `inStream[Chunk[Byte]](using octets)` — never `inStream[Byte]`, which zio-http validates byte by byte.
  Downloads (blobs, PDFs) are plain `Routes` built with `ApiServer.download`.
* **Wire format** = jsoniter-scala JSON from `modules/json` (`JsonSupport.derived`): case classes as objects
  (`None` fields left out, empty collections written), enums whose cases are all objects as strings (`"CZK"`), other
  sum types as `{"Variant": {...}}`, `BigDecimal`/`Money` as JSON strings (no precision loss), id/enum-keyed maps as
  objects. zio-http's Endpoint API takes a codec per body (`ApiServer.jsonContent`, imported with `ApiServer.given`):
  jsoniter reads and writes the bytes, the zio-schema `Schema` (`*Schemas`, JVM only) describes the type in
  `/openapi.json`. `JsonSchemaContractSpec` checks the two agree on the fixture data and `EndpointCodecsSpec` that no
  endpoint fell back to zio-http's own Schema-based codec.
* **Errors** are `<status> {"message": "...", "error": {<typed StorefrontError|BackofficeError>}}`.
  Status is derived from the error case (`ApiConventions.statusOf`): 401 (unauthenticated / invalid
  credentials), 403 (forbidden / not owned / wrong principal kind), 404 (`*NotFound`), 409 (already exists /
  in use), else 400. Each status has its own envelope case class (`ApiServer.Failure.BadRequest`, `Unauthorized`, …,
  combined with `HttpCodec.enumeration`) with that same wire shape, so OpenAPI documents every status. Clients decode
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
* **CORS** is zio-http's `Middleware.cors` on all routes (preflights answered for every route); one origin or `*`.
  Allowed request headers are listed in both canonical and lowercase spelling, because zio-http matches the
  preflight's `Access-Control-Request-Headers` case-sensitively and browsers send them lowercased.
* **Prices are never accepted from the client.** Requests carry configurations (`ConfigureProductCmd`)
  and IDs; the server prices them. Cart lines are priced at add-to-cart time; a quick-order checkout
  (`CheckoutSource.QuickSingleLine(QuickOrderItem)`) is re-configured and re-priced on every
  options / preview / submit call.
* **Browser transport.** The SPAs use a tiny `window.fetch` transport (bridged into ZIO with `ZIO.fromFuture`) (`ui/http-client/src/main/scala-js`); request building, error decoding
  and JSON are shared (`ApiCaller`).
* **Upload client.** `HttpUploadTransport` (the `UploadTransport` of `ui/shared`) announces the file, then
  follows the `UploadInstruction` generically: `parts` → each part sliced with the host's `FileSlicer` and `PUT`
  to `url + n` (root-relative URLs resolved against the API base) until `complete`; `single` → the whole file in one
  request with the given method / URL / headers. The bearer token is sent only to API URLs, never to another host
  (presigned store URLs). Bytes go through the `BinaryUpload` port: in the browser `XMLHttpRequest`
  (`xhr.upload.onprogress` → `TransferProgress` = completed parts + current part's sent bytes; interrupting the
  uploading fiber interrupts the request's Kyo promise, whose hook calls `xhr.abort()`), on the JVM zio-http's
  `Client` (progress once per request). A request that fails in transit is re-sent once (the server accepts the previous
  part again); error envelopes map to `UploadIssue` (`UploadIssue.fromStorefront` / `UploadIssue.fromBackoffice`),
  anything else to `UploadIssue.Failed`. The HTTP facades' own `beginUpload` / `receiveUpload` map the instruction
  back to an `UploadTicket` and send a part as a binary `RequestBody.Bytes`.

## 6. Artwork blob storage & staged uploads

* `mpbuilder.shared.BlobStorage` is a streaming port (`put(key, type, ByteStream)` / `stat` / `open` / `copy` /
  `move` / `delete`, `IO[BlobError, A]`; `ByteStream = ZStream[Any, BlobError, Byte]`): `BlobStorage.inMemory` (cross-platform), the JVM
  `LocalFileBlobStorage` (atomic writes) and `GcsBlobStorage`. No adapter holds a whole object in memory.
* **Files arrive as staged uploads, independent of where the bytes travel:**
  1. `POST <bff>/uploads` `{purpose: Original|Preview, fileName, sizeBytes}` → `201` `UploadInstruction`, a
     flat object tagged by `kind`. The exact size is checked against the caller's limit before a byte is sent.
     Today it is always `{"kind": "parts", uploadId, url: "<bff>/uploads/<id>/parts/", partSize, headers,
     expiresAt}`; a store offering `DirectUploads` (e.g. GCS signed URLs) would answer `{"kind": "single",
     uploadId, method: "PUT"|"POST", url, headers, expiresAt}` instead — one request with the whole file. Clients
     run whichever transfer they are told. The transfer mode is recorded on the upload (`UploadTransfer`), so parts
     sent for a direct upload are refused (`409 UploadTransferMismatch`). An owner may have at most
     `ArtworkStoragePolicy.maxOpenUploads` (20) unexpired uploads open (`429 TooManyOpenUploads`).
  2. **Parts** (`UploadParts`): `PUT {url}{n}` for `n = 0 until ceil(sizeBytes / partSize)`, each body exactly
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
     `StoredFile(key, format, size, sha256)` — never a URL. A claim first reserves its uploads (`Received` →
     `Claiming`, compare-and-set, so a concurrent second claim fails), then moves the bytes and records the
     artwork; if either fails the bytes are moved back and the uploads released (retryable), and only then are the
     records deleted. A direct upload is verified at claim time: its object is first moved from the client's URL
     key `staging/<id>` to `staging/<id>.claimed` (which no presigned request names), verified there and promoted
     from there, so bytes re-sent to the URL after verification are never promoted. `DirectUploads` adapters must
     sign create-only requests (GCS `x-goog-if-generation-match: 0`). Download links are derived at read time
     (`BlobPaths.download(key)` = `/api/v1/blobs/<key>`).
  `<bff>` is `/api/v1/storefront` or `/api/v1/admin` (staff: any staff role, staff limits, no revision cap).
* Unclaimed uploads expire after `ArtworkStoragePolicy.uploadTtl` (24 h); the server's housekeeping
  (`AppRuntime.housekeeping`, run by `AppServer.run` at start-up and hourly) purges them — whatever their state —
  with every key that may hold their bytes (`staging/<id>`, `staging/<id>.claimed`, all parts), next to the
  ended-session purge. **Backstop on GCS:** a bucket lifecycle rule deleting objects with prefix `staging/` older
  than 2 days (`{"action": {"type": "Delete"}, "condition": {"age": 2, "matchesPrefix": ["staging/"]}}`) catches
  anything a failed delete or a crash leaves behind.
* Errors map to statuses in `ApiConventions.statusOf`: announced/streamed size over the limit `413`,
  unsupported format `415`, unsafe content (scripted SVG) `422`, size mismatch / empty `400`, unknown or foreign
  upload `404`, expired `410`, not yet received / already received / out-of-order part / lost race / wrong
  purpose / wrong transfer mode `409`, too many open uploads `429`, storage failure `503`. The UI maps each to its
  own translated `UploadIssue` (never the server's English message).
* Discarding a draft artwork deletes its stored files; copying a draft copies them server-side.

### Upload limits & abuse protection

Plain Scala settings, changed by editing and redeploying: `ArtworkStoragePolicy.default` (artwork core, shared by
the API server and the static demo) and `RateLimit.uploads` / `RateLimit.guestSessions` (api-kernel). A file-based app config (JSON /
HOCON) can come later for the whole app. See
[archive/artwork-storage-limits.md](../archive/artwork-storage-limits.md) for the full plan.

* **Formats are detected from the bytes** (`FileFormat.sniff`: PDF, TIFF, PNG, JPEG, WebP, SVG, EPS, PSD) and
  must be listed in `allowedFormats` (`previewFormats` for a separate preview). Archives are not a known
  format, so they can never be enabled. The stored and served MIME type is the detected one, never the
  client's claim. SVGs with scripts, event handlers, `javascript:` URLs, entities or embedded documents are
  rejected.
* **Size limits per tier:** `standard` (anonymous / individuals) and `b2b` (active Business / Agency
  customers) each set `maxFileBytes` and `maxRevisionsPerArtwork`; previews have `maxPreviewBytes`. Staff
  uploads get the larger file limit and no revision cap. A capped revision is refused before any upload is
  claimed. The HTTP body limit is one upload part plus 1 MiB (`uploadPartSize` = 8 MiB, so 9 MiB): the server runs with
  request streaming disabled (`Server.Config.disableRequestStreaming(max)`), so Netty buffers each body and answers
  `413` above the limit before routing — which is why files travel in parts. When a
  part is refused mid-stream the route reads and drops the rest of its body, up to one part
  (`ApiServer.consumingBody`), so the client can read the answer.
* **Draft ownership:** a draft belongs to the session's shopper (`ArtworkOwner.Draft(shopper)`). Only that
  shopper can delete it or attach it to a cart line / quick order; checkout fails before the order is placed
  if an attached artwork is not an unclaimed draft. `ArtworkService.reassignOwner` only moves drafts.
* **Rate limit:** the upload routes (`POST /api/v1/{storefront,admin}/uploads` and every
  `PUT …/uploads/{id}/parts/{n}`) share a global budget (`RateLimit.uploads`: 6000 requests / 10 min) and, when `trustProxyHeaders` is on (only behind a proxy that sets `X-Real-IP` /
  `X-Forwarded-For`), a per-client budget; over budget → `429` with `Retry-After`.
* **Safe serving:** `GET /api/v1/blobs/<key>` streams the object from the store with its stored (verified) type,
  sends `X-Content-Type-Options: nosniff`, serves only `FileFormat.inlineSafe` types inline (everything else,
  SVG included, as an attachment named after the key's last segment) and adds a sandboxing CSP to everything
  except PDF. Streamed responses are chunked, so there is no `Content-Length`. Keys under `staging/` (unverified
  upload bytes; matched case-insensitively, `StagingArea.contains`) are never served (`404`), and no key segment
  may start with `.` (adapters' temp files are unaddressable).

## 7. Known limitations / follow-ups

* Password hashing is salted SHA-256 (unchanged from the identity core) — switch to Argon2/bcrypt
  before production.
* Blob downloads are still public (no signed/expiring URLs yet) and stored artwork never expires (only unclaimed uploads do) — artwork storage
  phases 1–2 in [archive/artwork-storage-limits.md](../archive/artwork-storage-limits.md).
* Upload parts through the API are buffered by the server, one part (≤ 8 MiB) per request. Direct-to-store uploads (`DirectUploads`, e.g. GCS signed URLs) remove the bytes from the API
  server entirely; clients already handle their `"single"` instruction.
* The generated `/openapi.json` (~0.4 MB) documents streamed bodies as arrays (zio-http's `OpenAPIGen`), so the
  binary part bodies show as `application/octet-stream` arrays rather than `format: binary` strings.
* CORS allows a single origin (or `*`); there is no allow-list yet.
* Transport failures in the HTTP client surface as defects (UI "unexpected error"), not typed errors.
* Manufacturing has no tables yet; its in-memory state resets on restart.
* The catalog/pricing configuration caches are per process; running several API instances against one
  database needs a version-checked cache or `LISTEN/NOTIFY` invalidation first.

## 8. ZIO conventions

* **Effect types.** Services return `UIO[A]` (infallible) or `IO[E, A]`; in-memory adapters keep state in `Ref`s.
  No `ZLayer` in production wiring — constructors (`XServiceLive.make`, `XMemory.service`, `AppAssembly.assemble`,
  `SampleShowcaseRuntime.make`) wire services explicitly; the server mains are `ZIOAppDefault`s and the HTTP server
  and pools live in the app's `Scope`. Specs may provide services through the ZIO environment (`ShowcaseTestEnv`).
* **Shared helpers** (`mpbuilder.shared.Effects`): `opt.orFail(e)`, `either.orAbort`, `.toIO`, `.orNone`,
  `.orDieAny` (die on a non-`Throwable` error), `Effects.traverse` / `foreachDiscard` / `when`,
  `Effects.failWhen/failUnless`, `Effects.describe(cause)(show)`, `Effects.now` (`Clock.instant`).
* **Validation.** Smart constructors and the configuration engine use `zio.prelude.Validation[E, A]` (all errors at
  once) and `zio.NonEmptyChunk`.
* **Never nest or discard an effect.** `map` with a function returning a `ZIO` yields `ZIO[…, ZIO[…]]`, whose inner
  effect never runs — use `flatMap`. The build enables `-Wvalue-discard`. To scan for nested effects, write
  `-Vprint:typer` to `out/scalac-extra` (read by every module's `scalacOptions`), compile, look for
  `ZIO[…, ZIO[` in the output, and delete the file.
* **Defects vs. failures.** `.either` / `.catchAll` only see typed failures; code that must also survive defects
  (background loops, notification delivery, PDF rendering) uses `.exit`, `catchAllCause` or `foldCauseZIO`.
* **The UI stays on Kyo.** `ui/*` and `apps/web/*` call facades through kyo-zio (`ZIOs.get`) and run Kyo code
  from ZIO with `ZIOs.run` (e.g. the Kyo `UploadTransport` in server E2E specs).
* **Tests** extend `mpbuilder.testkit.ZSpec` (modules/testkit), a ZIO Test veneer keeping the
  `"group" - { "case" in { … } }` layout with a throwing `assert(…)` that shows the failing expression and both
  sides of `==`/`!=`. Specs are `object`s (ZIO Test discovers only objects) and run sequentially on the live clock;
  time-dependent specs use `ManualClock`.
