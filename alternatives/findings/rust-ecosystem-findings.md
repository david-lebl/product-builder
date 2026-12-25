# Rust Backend Ecosystem Findings

Bugs, footguns, gaps, and ergonomic notes encountered while porting the full JVM backend to **Rust 1.100 (edition
2024)**, **tokio 1.55**, **axum 0.8.9**, **sqlx 0.8.6**, **serde 1.0**, **rust_decimal 1.43**, **lettre 0.11**, and
**testcontainers 0.23** (branch [`rust`](../rust.md), PR [#341](https://github.com/david-lebl/product-builder/pull/341)).

---

## 1. `sqlx` 0.8 drops the scale of zero `NUMERIC` values in both directions (`Bug`)

- **Impact:** High — silent wire/data mismatch on money and decimal columns (`"0.00"` round-trips as `"0"`).
- **Details:** In `sqlx-postgres/src/types/rust_decimal.rs` (verified still present on upstream `launchbadge/sqlx`
  `main`, latest release 0.9.1):
  - `From<&Decimal> for PgNumeric` short-circuits `if Decimal::is_zero(decimal) { return PgNumeric::ZERO; }`
    (`dscale = 0`), discarding the `Decimal`'s scale.
  - `TryFrom<PgNumeric> for Decimal` short-circuits `if digits.is_empty() { return Ok(Decimal::ZERO); }`, ignoring
    PostgreSQL's `dscale` header even when the database stores `0.00`.
  - Non-zero values are unaffected because their scale travels in `dscale`.
- **Where it bit us:** PostgreSQL contract tests for customers, pricing, artwork, and ordering failed equality checks
  when zero `Money` / discount / tax amounts lost their two decimal places after a DB round trip.
- **Workaround:** Added a shared `mp_platform_db::Numeric` newtype (`rust/crates/platform-db/src/numeric.rs`) that
  encodes and decodes the PostgreSQL binary `NUMERIC` header for zero values itself (`ndigits = 0`, `weight = 0`,
  positive sign, `dscale = decimal.scale()`) and delegates non-zero values to `sqlx`. Used for every `NUMERIC` column
  with regression tests in each context.
- **Upstream suggestion:** Preserve `dscale` when encoding `Decimal::is_zero` and call `Decimal::new(0, scale)` when
  decoding `digits.is_empty()` in `sqlx-postgres`.

## 2. `testcontainers-rs` 0.23 ignores Docker CLI contexts (`Gap`)

- **Impact:** Medium — `cargo test --workspace` fails out of the box on macOS with colima / OrbStack / Podman unless
  `DOCKER_HOST` is manually exported.
- **Details:** Unlike Testcontainers Java, `testcontainers-rs` checks `DOCKER_HOST` and `/var/run/docker.sock` but does
  not consult the active Docker CLI context (`docker context inspect`).
- **Workaround:** `mp_platform_db::testing` probes `docker context inspect` once when `DOCKER_HOST` is unset and
  populates `DOCKER_HOST` before spawning the PostgreSQL container (or honors `TEST_DATABASE_URL` to target an existing
  server).
- **Upstream suggestion:** Read `~/.docker/config.json` / active Docker context endpoint when `DOCKER_HOST` is unset.

## 3. Naive cloning under `Mutex` silently erases Rust's throughput advantage (`Perf` / `Footgun`)

- **Impact:** High — the first Rust build trailed ZIO on both `catalog` and `preset-quote`.
- **Details:** On the JVM, reading an immutable `ProductCatalog` or `Pricelist` from a ZIO `Ref` returns a cheap
  reference. Porting those repositories naively to `std::sync::Mutex<T>` returning an owned `T` deep-cloned the entire
  catalog / active pricelist on every HTTP request while holding the lock, serializing tokio worker threads.
- **Workaround:** Changed read-heavy repository and service ports (`mp-catalog`, `mp-pricing`) to return
  `Arc<ProductCatalog>` / `Arc<Pricelist>` so concurrent readers share immutable snapshots lock-free after a refcount
  increment. `catalog` jumped to **79.0 k req/s** and `preset-quote` to **123.1 k req/s**, leading all five stacks.

## 4. `serde` + `serde_json` wire-compatibility friction against Scala `jsoniter-scala` (`DX` / `Footgun`)

- **Impact:** Medium — easy to introduce subtle JSON diffs across 394 wire types without golden tests.
- **Details:**
  - Mixed Rust enums serialize unit variants as bare JSON strings (`"Case"`), whereas Scala sealed traits / mixed enums
    encode singleton cases as `{"Case": {}}`. Every singleton case in a mixed enum must be written as an empty struct
    variant `Case {}`.
  - `Option::None` fields serialize as `null` by default unless `#[serde_with::skip_serializing_none]` is placed above
    `#[derive(Serialize)]` on every struct with optional fields.
  - `serde_json::Map` sorts keys alphabetically unless the `preserve_order` feature (`indexmap`) is enabled.
  - Matching `jsoniter-scala`'s byte-offset malformed-JSON error messages required a ~230-line translator
    (`crates/api-kernel/src/server/malformed.rs`) mapping `serde_json::Error` line/column back to byte offsets.
- **Workaround:** Exported ~3,000 golden JSON fixtures for all 394 types plus 391 recorded HTTP exchanges from Scala
  and asserted exact round-trip equality in every crate's test suite.

## 5. No mature pure-Rust equivalent to Apache PDFBox 3.x for prepress PDF/X-4 (`Gap`)

- **Impact:** High — blocked porting `modules/design/02-o-pdf` (~1.8 k LOC of Scala).
- **Details:** The Chromium HTML→PDF and Ghostscript CMYK/ICC subprocess stages port trivially via
  `tokio::process::Command`, but the PDFBox stamping stage (importing existing pages as Form XObjects, `/Separation`
  spot color spaces, `ExtGState` overprint `OP=true`, OCG layers, `MediaBox`/`BleedBox`/`TrimBox`, PDF/X-4
  `OutputIntent` + XMP) has no high-level Rust equivalent. Low-level crates like `lopdf` can manipulate COS objects
  but require hand-writing raw PDF content-stream operators and resource dictionaries.
- **Workaround:** Stubbed with `StubPdfRenderer` (byte-identical to the Scala stub); production prepress in Rust would
  require either a `lopdf` stamper or a small PDF helper sidecar.

## 6. Dynamic-dispatch async traits still require `async-trait` (`DX`)

- **Impact:** Low–Medium — boilerplate and heap-boxed futures across hexagonal boundaries (~455 `Arc<dyn ...>` sites).
- **Details:** Even on Rust 1.100 (edition 2024), native `async fn` in traits (RPITIT) is not `dyn`-compatible, so
  hexagonal port traits (`CatalogService`, `StorefrontFacade`, repositories, `BlobStorage`, `MailClient`) still depend
  on the `#[async_trait]` proc-macro and `Arc<dyn Trait>`.
- **Note:** Boxing overhead was negligible in practice compared to JSON serialization and business logic (Rust still
  led every endpoint in throughput and CPU µs/req).

## 7. No single-source-of-truth OpenAPI generation in `axum` without heavy annotation (`Gap` / `DX`)

- **Impact:** Medium — `/openapi.json` is served as a static Scala-exported snapshot (0.88 MB) rather than generated.
- **Details:** Unlike Tapir (`cats`, `ox`) or `zio-http` (`zio`), `axum` routes do not carry OpenAPI metadata.
  Libraries like `utoipa` require parallel `#[utoipa::path]` and `#[derive(ToSchema)]` annotations across all 133
  routes and 394 types, which can drift from custom `serde` wire representations.

## 8. Rust edition 2024 makes `std::env::set_var` `unsafe` (`DX`)

- **Impact:** Low — minor friction in test harnesses that configure process environment variables.
- **Details:** Edition 2024 marks `std::env::set_var` / `remove_var` as `unsafe` because POSIX `setenv` is not
  thread-safe. Test helpers that auto-detect `DOCKER_HOST` for Testcontainers must serialize initialization behind
  `OnceLock` with an explicit `unsafe` block.

---

## What worked particularly well

- **Cargo workspace DAG = compile-time `verifyDeps`:** Cargo natively enforces the exact bounded-context dependency
  graph across all 23 crates (context crates cannot depend on each other; BFFs see contexts; only `mp-wiring` /
  `mp-server` see everything) with zero custom build-script verification.
- **`axum` 0.8 + `tokio` 1.55 throughput & streaming I/O:** fastest on every measured endpoint — **186.3 k req/s**
  `/healthz`, **79.0 k req/s** catalog, **123.1 k req/s** preset-quote, and **310 MiB/s** streaming 16 MiB uploads
  (1.5×–3.6× the JVM stacks) with tight p99 latencies (0.29–1.32 ms) and zero GC spikes.
- **Tiny footprint & instant startup:** **0.03 s** to first `/healthz` 200, **16 MB** idle RSS, **19 MB** post-load
  RSS, and a **34.3 MB** release binary in a minimal `debian:trixie-slim` container (no JRE).
- **`sqlx` 0.8 runtime queries + verbatim Scala migrations:** every PostgreSQL contract test ran against the exact
  unchanged `V*.sql` files embedded with `include_str!`, with no compile-time database required.
- **Golden fixtures + HTTP transcript replays:** exporting 394 types and 391 HTTP exchanges from Scala eliminated wire
  guesswork; once every crate passed its fixtures and replays, Scala's unchanged `PlatformE2ESpec` passed 7/7 against
  `mp-server` immediately.
- **Tooling & release build speed:** `cargo clippy --workspace --all-targets` caught subtle issues with zero warnings
  across 85.8 k LOC, and a cold release build (`41.1 s`) beat both `cats` (`54.5 s`) and `ox` (`60.3 s`) Scala assembly
  builds.
