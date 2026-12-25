# PrintCraft backend — Rust port

A Cargo workspace re-implementing the Scala 3 / ZIO JVM backend (`modules/`, `platform/`, `apps/runtime/`,
`apps/server/`) in Rust (tokio, axum 0.8, sqlx, serde). The Scala.js frontend (`ui/`, `apps/web/`) is unchanged: it
talks to this server over the same `/api/v1` HTTP/JSON wire format, byte-compatible with the Scala server.
Conventions for working on the code: [`CONVENTIONS.md`](CONVENTIONS.md); every crate has its own `README.md`.

## Build, run, test

Rust 1.88+ (edition 2024, let-chains; developed on 1.100). `cargo` may live at `~/.cargo/bin/cargo`. Run cargo from `rust/`.

```bash
cargo build -p mp-server                      # → target/debug/mp-server (add --release for production)

# Zero-DB demo runtime (Scala MemoryMain): seed + demo data in memory, offline company registry
COMPANY_REGISTRY=sample cargo run -p mp-server -- dev-memory

# Local PostgreSQL with demo seeding (Scala DevPostgresMain; defaults match the root docker-compose.yml)
docker compose up -d postgres && cargo run -p mp-server -- dev-postgres

# Production (Scala ProdMain): Postgres + configured blobs + ARES, catalog/pricing bootstrap only
DATABASE_URL=postgresql://localhost:5432/printcraft cargo run -p mp-server -- prod

cargo test --workspace                        # all tests; Postgres ones need Docker/colima or TEST_DATABASE_URL
cargo clippy --workspace --all-targets        # no warnings
cargo fmt --all
```

`mp-server <prod|dev-memory|dev-postgres> [--host H] [--port P] [--no-throttle] [--upload-limit p,g,w,trust]
[--session-limit p,g,w,trust]` — configuration comes from the environment; flags override the listening address
(`--port 0` = any free port) and the rate limits. On startup it prints `Listening on http://<addr>` on stdout (logs:
stderr, `RUST_LOG`); SIGINT/SIGTERM shut it down gracefully. Point the frontend at it like at the Scala server
(`./scripts/dev.scala frontend-api` expects the API on `http://localhost:8080`).

Docker: [`deploy/Dockerfile.backend-rust`](../deploy/Dockerfile.backend-rust) builds the binary from source and runs
`mp-server prod` with the same port, variables, `/data/blobs` volume and `/readyz` health check as
`deploy/Dockerfile.backend` (the Scala image is unchanged): `docker build -f deploy/Dockerfile.backend-rust .`.

### Environment variables

The same names, defaults and error messages as the Scala `ConfigReaders` (full table in
[`crates/server/README.md`](crates/server/README.md)): `HOST`, `PORT`, `CORS_ORIGINS`; `DATABASE_URL`,
`DATABASE_USER`, `DATABASE_PASSWORD`, `DATABASE_POOL_SIZE`; `BLOB_STORAGE` (`file` | `gcs`), `BLOB_DIR`, `GCS_*`;
`MAIL` (`log` | `smtp`, dev also `file`), `MAIL_DIR`, `SMTP_*`, `MAIL_FROM`, `MAIL_FROM_NAME`, `MAIL_REPLY_TO`,
`MAIL_ALLOW_SUFFIXES`; `STOREFRONT_URL`; `COMPANY_REGISTRY` (dev: `ares` | `sample`); `SEED_DEMO_DATA` (dev-postgres);
`PDF_*` (parsed only). Tests: `TEST_DATABASE_URL` (an existing PostgreSQL with `CREATEDB`, instead of
Testcontainers), `GCS_TEST_ENDPOINT` (run the GCS blob contract against `fake-gcs-server`).

## Crates ↔ Scala modules

| Crate | Scala source |
|---|---|
| `mp-shared` | `modules/shared` (+ shared codecs of `modules/json`) |
| `mp-platform-config` / `-db` / `-blob` / `-mail` / `-pdf` | `platform/config`, `platform/db`, `platform/blob`, `platform/mail`, `platform/pdf` (config types only) |
| `mp-catalog`, `mp-pricing`, `mp-customers`, `mp-identity`, `mp-artwork`, `mp-ordering`, `mp-manufacturing`, `mp-design`, `mp-notifications` | `modules/<ctx>/01-c-core` + `02-o-memory` + `02-o-db` (+ `customers/02-o-ares`, `notifications/02-o-templates`, `02-o-email`) + `modules/json/<Ctx>Codecs` |
| `mp-notifications-events` | `modules/notifications/02-i-events` |
| `mp-api-kernel` | `modules/api-kernel` |
| `mp-storefront`, `mp-backoffice` | the BFFs: `01-c-api` + `01-c-core` + `01-i-http-api` + `02-i-http` |
| `mp-seed`, `mp-demo-data` | `apps/runtime/seed`, `apps/runtime/demo-data` (data exported from Scala as JSON) |
| `mp-wiring` | `apps/runtime/wiring` + `apps/runtime/showcase` + the runtimes/seeders of `apps/server/{prod,dev}` |
| `mp-server` (bin `mp-server`) | `apps/server/{core,dev,prod}` |

Not ported: the manufacturing PDF pipeline (`modules/design/02-o-pdf`, PDFBox/Chromium/Ghostscript — a stub renderer
is used), the zio-schema / OpenAPI generation (`/openapi.json` serves the Scala-exported document as a static
snapshot), the Scala.js-only code.

## Parity strategy

1. **Golden fixtures** (`fixtures/`, `crates/seed/data`, `crates/demo-data/data`) — exported from the Scala codecs
   and the real zio-http server by `ExportRustFixtures` (see [`fixtures/README.md`](fixtures/README.md)): ~3000
   values of 394 types, every error message and HTTP status, facade results, and 391 recorded HTTP exchanges. Every
   crate round-trips the fixtures of its types (decode → encode → same JSON) and checks its error messages.
2. **Ported specs** — the Scala ZIO Test specs of each module, scenario by scenario (domain, contract specs run
   against both the in-memory and the PostgreSQL adapter, full-graph facade specs in `mp-wiring`, server specs in
   `mp-server`).
3. **Transcript replays** — the recorded exchanges are replayed against the Rust routers and compared on status,
   headers and body: storefront 201/201, backoffice 176/176 (the CORS preflights are replayed by `mp-server`),
   system 11/11, api-kernel malformed-input cases.
4. **`PlatformE2ESpec` against the Rust binary** — the existing Scala end-to-end spec
   (`apps/server/dev/src/test/scala/mpbuilder/app/dev/PlatformE2ESpec.scala`) drives a server only through the Scala
   HTTP clients the SPAs use (`ui/http-client`). With `RUST_SERVER_BIN` set it spawns this binary (`dev-memory`, or
   `dev-postgres` against the spec's test database and blob directory, on port 0 with the scenario's rate limits)
   instead of the in-process zio-http server; unset, it behaves exactly as before:

   ```bash
   cargo build -p mp-server            # in rust/
   RUST_SERVER_BIN=$PWD/rust/target/debug/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec
   ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec   # the Scala server
   ```

   (from the repository root; Docker/colima must run for the Postgres scenario; after changing the environment run
   `./mill shutdown` so the Mill daemon picks it up.) All 7 scenarios pass in both modes.
