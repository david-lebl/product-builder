# mp-server

Rust port of `apps/server/{core,dev,prod}`: the HTTP server assembly, the environment configuration, the runtimes
built from it, the server lifecycle and the **`mp-server` binary** (Scala `ProdMain`, `MemoryMain`,
`DevPostgresMain` as subcommands).

| Rust | Scala |
|---|---|
| `http::{routes, app, bind, system_routes, docs_routes, serve_blob, serving_headers, max_request_bytes}` | `ApiHttpServer`, `SystemRoutes` |
| `http::{HttpConfig, Throttles, REQUEST_HEADROOM, API_TITLE, API_VERSION, BLOB_CSP, SWAGGER_UI}` | `HttpConfig`, `Throttles`, `ApiHttpServer.RequestHeadroom` |
| `config::{ConfigReaders, BlobConfig, BlobStorageMode, MailConfig}` | `ConfigReaders` (+ `BlobConfig`, `MailConfig`) |
| `config::{ProdConfig, ProdMailMode}` | `ProdConfig` |
| `config::{MemoryConfig, DevPostgresConfig, DevMailMode, CompanyRegistryMode, DevConfigReaders}` | `DevConfig.scala` |
| `app::{memory_runtime, dev_postgres_runtime, prod_runtime, company_registry, dev_notification_sender}` | `DevRuntime`, `PostgresRuntime.prod` |
| `app::{AppServer::{start, run}, RunningServer}` | `AppServer.run`, `ApiHttpServer.start` |
| `cli` + `main.rs` | the three `ZIOAppDefault` mains |

The service graphs themselves (`AppAssembly`, `SampleShowcaseRuntime`, `PostgresRuntime`, `DemoSeeder`,
`BackgroundTasks`, …) live in `mp-wiring`; this crate only turns configuration into them and serves them.

## Binary

```
mp-server prod | dev-memory | dev-postgres [--host H] [--port P] [--no-throttle]
          [--upload-limit <perClient>,<global>,<windowSeconds>[,<trustProxyHeaders>]] [--session-limit …]
```

- Configuration comes from the **same environment variables, defaults and error messages as Scala** (below).
  Flags only override the listening address (`--port 0` = a free port; the `PORT` variable accepts 1..65535 like
  Scala) and the two rate-limit budgets (defaults `RateLimit.uploads` 200/6000/600 s and `RateLimit.guestSessions`
  30/3000/600 s, proxy headers untrusted) — what `PlatformE2ESpec`'s `Throttles` need.
- On startup it prints **`Listening on http://<addr>`** on stdout (one line, flushed); logs go to stderr
  (`tracing`, `RUST_LOG` filter, default `info`). Config errors exit with status 1 (bad arguments: 2).
- `SIGINT` / `SIGTERM`: graceful shutdown — axum stops accepting, in-flight requests finish, then the background
  loops (housekeeping hourly, notification dispatcher every 2 s, PDF worker every 1 s) finish their round.

| Variable | Default | Used by |
|---|---|---|
| `HOST`, `PORT`, `CORS_ORIGINS` (`*` or exactly one origin) | `0.0.0.0`, `8080`, `*` | all |
| `DATABASE_URL` (`postgresql://…` or `jdbc:postgresql://…`), `DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE` | required for `prod`; `postgresql://localhost:5432/printcraft` for `dev-postgres`; `printcraft` / `printcraft` / `10` | prod, dev-postgres |
| `BLOB_STORAGE` (`file` \| `gcs`), `BLOB_DIR` | `file`, `./data/blobs` | prod, dev-postgres |
| `GCS_BUCKET` (required with `gcs`), `GCS_PROJECT_ID`, `GCS_KEY_PREFIX`, `GCS_CREDENTIALS_FILE` \| `GCS_CREDENTIALS_JSON`, `GCS_ENDPOINT` | — | prod, dev-postgres |
| `MAIL` (`log` \| `smtp`; dev also `file`), `MAIL_DIR` (dev `file`) | `log`, `./data/mail` | all |
| `SMTP_HOST` (required with `smtp`), `SMTP_SECURITY` (`starttls` \| `tls`/`smtps` \| `plain`), `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD` | `starttls`, 587 / 465 / 25 | all |
| `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`, `MAIL_ALLOW_SUFFIXES` | `orders@printcraft.demo`, `PrintCraft Studio` | all |
| `STOREFRONT_URL` (order links in e-mails) | none (prod), `http://localhost:3000/` (dev) | all |
| `COMPANY_REGISTRY` (`ares` \| `sample`) | `ares` (prod: always cached ARES) | dev-memory, dev-postgres |
| `SEED_DEMO_DATA` | `true` | dev-postgres |
| `PDF_RENDERER`, `CHROME_BIN`, `GS_BIN`, `PDF_ICC_DIR`, `PDF_FONTS_DIR`, `PDF_REQUIRE_GHOSTSCRIPT`, `PDF_ALLOW_REMOTE_FONTS`, `PDF_TIMEOUT_SECONDS` | `auto`, …, `60` | parsed and validated only (the Rust server always uses the stub PDF renderer) |

Runtimes: `dev-memory` = `SampleShowcaseRuntime` (in-memory blobs, demo data, notifications inline);
`dev-postgres` = Postgres + migrations + `DemoSeeder` (or catalog & pricing only with `SEED_DEMO_DATA=false`);
`prod` = Postgres + migrations + configured blobs + cached ARES + catalog/pricing bootstrap only (never demo users,
staff, customers, orders or artwork). Postgres runtimes dispatch notifications in the background.

## HTTP assembly

`http::routes(storefront, backoffice, blobs, storage_label, readiness, &throttles, &policy)` merges the storefront
and backoffice routers (sharing **one** upload limiter and one guest-session limiter), the system routes and the docs,
with zio-http's routing misses (`api_fallbacks`: empty 404 for unknown paths *and* unsupported methods).
`http::app(routes, &http, &policy)` adds, on an outer router so they run before routing:

- the request body limit `upload_part_size + 1 MiB` (413, empty, before routing for `Content-Length` bodies);
- **CORS = zio-http `Middleware.cors`** with the Scala config: an `OPTIONS` request carrying `Origin` and
  `Access-Control-Request-Method` from an allowed origin → 204 with `access-control-allow-origin` (`*`, or the echoed
  origin when `CORS_ORIGINS` names one), `-allow-methods: *`, `-allow-credentials: false` and `-allow-headers`
  = the requested names (in request order, de-duplicated) that are in `Content-Type, Authorization, X-Order-Key`
  or their lower-case spellings (compared case-sensitively, like zio-http); any other `OPTIONS` → empty 404. Route
  responses to a request with an allowed `Origin` get the same three headers plus `access-control-expose-headers: *`.

System routes (Scala `SystemRoutes`): `GET /healthz` → `{"status":"ok","storage":…,"version":"1.0.0"}`;
`GET /readyz` → `ready` (200) / `unavailable` (503); `GET /api/v1/blobs/<key…>` streams a stored object (stored
content type, `inline` for PDF/PNG/JPEG/WebP else `attachment`, sanitized file name, `nosniff`,
`cross-origin-resource-policy: cross-origin`, `cache-control: private, max-age=3600`, sandbox CSP except on PDFs),
refusing invalid keys and the `staging/`, `designs/`, `production/` areas (case-insensitive) with an empty 404; a
store failure is logged and answers 503. `GET /openapi.json` and `GET /docs` (Swagger UI from the CDN, identical page).

## Tests (`cargo test -p mp-server`; Docker/colima or `TEST_DATABASE_URL` for the Postgres ones)

- `tests/config.rs` — `ConfigReadersSpec`, `ProdConfigSpec`, `DevConfigSpec` (all scenarios; exact Scala messages
  asserted where the Scala spec only checked for the key), plus `HttpConfig` reading.
- `tests/upload_routes.rs` — `UploadRoutesSpec` (6 scenarios: 12-part upload beyond the body limit → claim →
  streamed download, staged bytes never downloadable, 413/404/400/401/415 (also chunked)/409/400 refusals, 429
  `TooManyOpenUploads`, upload throttle, `Expect: 100-continue` 413 before the body) and `UploadLimitsSpec` (2).
- `tests/design_production_routes.rs` — `DesignProductionRoutesSpec` (guest design + photo dedup → login transfer →
  blocked/ok checkout → queued RasterLink PDF → staff downloads, GoSign split, customer/public isolation).
- `tests/system_transcripts.rs` — replays all 11 `rust/fixtures/http/system/*` transcripts exactly (status, every
  recorded header incl. `content-length`, body / SHA-256; the OpenAPI body equals the snapshot), the 3 CORS
  preflights (`storefront/178`, `179`, `backoffice/162`) and the CORS headers of `storefront/180`; CORS refusals and
  a specific origin; `/readyz` 503; **the binary** (`dev-memory --port 0`: prints its address, serves, exits 0 on
  SIGTERM).
- `tests/runtimes.rs` — `AppServer::start`/`stop` over the memory runtime; the prod runtime bootstraps catalog &
  pricing only (no demo staff, `ProdRuntimeSpec`); the dev Postgres runtime seeds once and survives a restart.
- `src/cli.rs` unit tests.

`apps/server/dev/src/test/scala/mpbuilder/app/dev/PlatformE2ESpec.scala` runs against this binary when
`RUST_SERVER_BIN` is set (see `rust/README.md`).

## Deviations

- **OpenAPI**: `/openapi.json` serves the Scala-generated document `rust/fixtures/http/openapi.json` (embedded,
  compacted at first use — byte length identical to the Scala answer) as a **static snapshot**; it is not generated
  from the Rust routes. Regenerate the fixtures when routes change.
- `EndpointCodecsSpec` (zio-http codec plumbing) has no Rust counterpart: the BFF transcript replays prove the wire.
- `HttpConfig.port` is a `u16` and may be `0` (CLI only). `Throttles` holds `Option<Arc<RateLimiter>>` (Scala
  `HandlerAspect`s); `None` = off.
- The PDF pipeline config is parsed but the stub renderer is always used (see `mp-platform-pdf`).
- Graceful shutdown on SIGINT/SIGTERM instead of ZIO scope interruption.
- CORS headers are added to route responses only, as in zio-http: 404s from routing misses (unknown paths, and
  known paths with an unsupported method — axum's `allow` header is removed from those) and the 413 of the body
  limit carry none. A preflight whose requested headers are all refused omits `access-control-allow-headers`
  (zio-http sends it empty).
