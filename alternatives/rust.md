# Rust Backend Stack (`rust`)

| | |
|---|---|
| **Branch** | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) (PR [#341](https://github.com/david-lebl/product-builder/pull/341), based on `zio` @ `6ccba283`) |
| **Scope** | **Backend only** (`rust/` Cargo workspace; Scala.js frontend `ui/` + `apps/web/` stays unchanged and talks to `mp-server` over `/api/v1`) |
| **Status** | Alternative (backend): **complete (PDF pipeline stubbed), 593/593 Rust tests green, Scala `PlatformE2ESpec` 7/7 green against `mp-server` in memory & Postgres modes** |
| **PR** | [#341](https://github.com/david-lebl/product-builder/pull/341) (`docs/analyse-rust-backend-rewrite` → `rust`) |
| **Library findings** | [findings/rust-ecosystem-findings.md](findings/rust-ecosystem-findings.md) |

## Stack

The entire JVM backend — all 9 bounded contexts (in-memory + PostgreSQL adapters), both BFFs (133 routes),
platform infrastructure, seed/demo data, wiring, and server CLI — is re-implemented in **Rust 1.100 (edition 2024)**
as a 23-crate Cargo workspace (`rust/`), while keeping the **Scala.js frontend unchanged** as a drop-in `/api/v1`
wire-compatible replacement.

| Concern | Library |
|---|---|
| Language & workspace | **Rust 1.100.1** (edition 2024, MSRV 1.88+), Cargo workspace (23 crates, 380 resolved packages in `Cargo.lock`) |
| Async runtime & lifecycles | **tokio 1.55** + `tokio-util` 0.7 (background housekeeping/notification/PDF dispatchers, graceful SIGINT/SIGTERM shutdown), `async-trait` 0.1 (`Arc<dyn Service>` ports) |
| HTTP server & middleware | **axum 0.8.9** + `tower` 0.5.3 + custom CORS, request body-limit, and rate-limiter middleware; `/openapi.json` serves a static Scala-exported snapshot (0.88 MB) + Swagger UI at `/docs` |
| JSON & wire format | **serde 1.0** + `serde_json` 1.0 (`preserve_order`) + `serde_with` 3 + `indexmap` 2 + `rust_decimal` 1.43 + `chrono` 0.4 — byte-compatible with Scala `jsoniter-scala` |
| Persistence | **sqlx 0.8.6** (`postgres`, `tls-rustls`, runtime queries — no compile-time DB required) + custom scale-preserving `Numeric` codec + verbatim Scala `V*.sql` migrations embedded via `include_str!` |
| Blob storage & mail | Local filesystem (`tokio::fs`) + GCS REST (`reqwest` 0.12, `rustls-tls`) in `mp-platform-blob`; **lettre 0.11** (async tokio SMTP, `rustls-tls`) + `FileDrop` / `Filtered` wrappers in `mp-platform-mail` |
| External integrations | Czech ARES company registry over `reqwest` 0.12 |
| PDF pipeline | **Stubbed** (`StubPdfRenderer`, byte-identical to Scala stub; `PDF_*` env vars parsed only; Chromium/Ghostscript/PDFBox pipeline not ported) |
| Frontend | **Unchanged Scala.js frontend** (`ui/` + `apps/web/` from `zio`); no browser bundles or UI tests in Rust |
| Tests | `#[tokio::test]` + `pretty_assertions` + **testcontainers 0.23** (PostgreSQL 17) + golden JSON fixtures (394 types) + 391 recorded Scala HTTP exchange replays + Scala `PlatformE2ESpec` over HTTP |
| Binary & container | Single native binary `mp-server` (`prod` \| `dev-memory` \| `dev-postgres`), **34.3 MB** release binary, `deploy/Dockerfile.backend-rust` (`debian:trixie-slim`, no JRE) |

## What was achieved

- **Full backend parity (except PDF):** **23 crates, 85,764 lines of Rust** (52,100 main lines across 199 files +
  33,664 test lines across 82 test files and inline `#[cfg(test)]` modules), compared to ~36.7 k main / 13.6 k test
  Scala backend lines (of which ~1.8 k main is the unported PDF pipeline).
- **Verified wire compatibility:**
  - Golden JSON fixtures exported from Scala for all **394 codec'd types** round-trip cleanly in every crate.
  - **391 recorded Scala HTTP exchanges** replay verbatim against the Rust routers (201 storefront, 176 backoffice,
    11 system, 3 CORS preflights at server level).
  - `cargo test --workspace` passes **593/593** (including PostgreSQL contract tests on real containers via colima),
    and `cargo clippy --workspace --all-targets` reports zero warnings.
  - The unchanged Scala `PlatformE2ESpec` (driving the server exclusively through `ui/http-client`) passes **7/7**
    against `mp-server` in both `dev-memory` and `dev-postgres` modes.
- **Fastest server on every measured endpoint, lowest memory by an order of magnitude, near-instant startup**
  (measured 2026-12-22 alongside all four Scala stacks in one alternating 3-round Gatling 3.16 session; details in
  [benchmarks.md](benchmarks.md)):
  - **`GET /healthz`:** **186.3 k req/s** (p99 **0.29 ms**, 15.7 µs CPU/req) — fastest of all five stacks (+16 % vs ZIO,
    +22 % vs Kyo, +46 % vs `cats`, +100 % vs `ox`).
  - **`GET /api/v1/storefront/catalog` (~64 KB JSON):** **79.0 k req/s** (p99 **1.32 ms**, 101.1 µs CPU/req) — fastest
    of all five stacks (+15 % vs ZIO, 2.3× `ox`, 2.5× Kyo, 5.8× `cats`).
  - **`POST /api/v1/storefront/builder/preset-quote`:** **123.1 k req/s** (p99 **0.72 ms**, 59.1 µs CPU/req) — fastest
    of all five stacks (+21 % vs ZIO, +40 % vs Kyo, +76 % vs `ox`, 2.2× `cats`).
  - **16 MiB HTTP upload:** **310 MiB/s** (0.052 s best, 0.055 s median) — **1.5× `cats`, 1.6× ZIO/`ox`, 3.6× Kyo**.
  - **Startup → first `/healthz` 200:** **0.03 s** (0.03–0.06 s) — **60×–90× faster** than the JVM stacks (1.79–2.68 s).
  - **Server RSS (idle / after load):** **16 MB / 19 MB** — **22× less idle RAM** and **19×–52× less post-load RAM**
    than the JVM stacks (358–951 MB idle, 358–998 MB post-load).
  - **Release artifact & cold build:** **34.3 MB** native binary (vs 117.2–151.3 MB JVM fat jars, with no JRE needed in
    the container); cold `cargo build --release --locked -p mp-server` takes **41.1 s** (faster than `cats` 54.5 s and
    `ox` 60.3 s assembly builds; slower than ZIO 25.9 s and Kyo 37.3 s).

## Benefits

- **Order-of-magnitude smaller runtime footprint:** 16–19 MB RSS, 30 ms cold start, 34.3 MB binary, and a tiny
  `debian:trixie-slim` runtime image with no JVM warm-up or GC pause tail latencies (p99 on `/healthz` 0.29 ms,
  `preset-quote` 0.72 ms).
- **Top throughput and streaming I/O across all endpoints:** leads every HTTP benchmark, especially streaming uploads
  (310 MiB/s) and JSON/quote workloads once read-heavy ports share `Arc<T>` values.
- **Compile-time module layering:** Cargo's workspace crate DAG natively forbids cyclic or undeclared cross-context
  dependencies — enforcing the same boundaries as `./mill verifyDeps` without a custom build script.
- **Zero-change SQL migration reuse:** all Scala `V*.sql` migrations run verbatim through `sqlx`, and the exact same
  contract test pattern verifies in-memory vs PostgreSQL parity.

## Costs and risks

- **Backend-only creates dual-language maintenance:** the Scala.js frontend (`ui/`, `apps/web/`) and in-browser demo
  (`apps/runtime/showcase`) still depend on the Scala domain cores and codecs (`modules/*/01-c-core`, `modules/json`).
  Keeping both backends alive means duplicating domain changes unless the frontend is also replaced or Rust is compiled
  to WebAssembly.
- **Prepress PDF pipeline not ported:** `modules/design/02-o-pdf` (Apache PDFBox 3.x `/Separation` spot layers, OCGs,
  overprint `ExtGState`, PDF/X-4 `OutputIntent`) has no high-level Rust equivalent ([Rust findings #5](findings/rust-ecosystem-findings.md));
  the Rust server currently always uses `StubPdfRenderer`.
- **Static `/openapi.json` snapshot:** `/openapi.json` serves a static copy exported from Scala (0.88 MB) rather than
  generating from axum routes, so route changes require refreshing the snapshot (or adding `utoipa` annotations).
- **Higher code volume (~1.4×–1.5× main LOC, ~2.5× test LOC):** explicit `Arc`/`Clone`, `#[async_trait]`, serde
  attributes, `FromRow` structs, and error-formatting code are more verbose than Scala 3 case classes and derived codecs.
- **Naive cloning under `Mutex` can make Rust slower than the JVM:** the initial port deep-cloned the catalog and
  active pricelist per request and trailed ZIO; returning `Arc<T>` from read-heavy ports was required to unlock Rust's
  speed ([Rust findings #3](findings/rust-ecosystem-findings.md)).

## Differences visible from outside

- **JSON wire format:** byte-compatible with `zio` (`jsoniter-scala`), verified across 394 types and 391 HTTP exchanges.
- **CORS edge case:** when every requested preflight header is refused, Rust omits `access-control-allow-headers`
  whereas Scala sends it empty.
- **Password hashing:** keeps Scala's salted SHA-256 so existing password hashes work across both servers (moving to
  Argon2id is recommended if Rust becomes the sole backend).
- **PDF rendering:** always uses `StubPdfRenderer` (`PDF_*` variables are parsed and validated, then ignored).
- **OpenAPI:** static 0.88 MB snapshot at `/openapi.json` (Scala-exported).

## Keeping this stack alive

The Rust port lives in `rust/` on top of `zio` (`6ccba283`). After any Scala domain/wire change, re-export golden
fixtures with `./mill apps.server.dev.test.runMain mpbuilder.rustfixtures.ExportRustFixtures rust`, update the affected
crates, and verify parity with `cargo test --workspace` and
`RUST_SERVER_BIN=$PWD/rust/target/debug/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec`.
