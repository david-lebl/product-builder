# Rust backend — conventions

This Cargo workspace is a **rewrite of the Scala/ZIO JVM backend** (`modules/`, `platform/`, `apps/runtime/`,
`apps/server/`) in Rust. The Scala.js frontend (`ui/`, `apps/web/`) stays and talks to this server over `/api/v1`,
so the **HTTP/JSON wire format must stay byte-compatible** with the Scala server. The Scala code is the
specification: port behaviour faithfully (same rules, same error cases, same ordering of results, same messages),
not "something similar". When in doubt, read the Scala source and its tests.

The production PDF pipeline (`modules/design/02-o-pdf`, `platform/pdf` PDFBox/Chromium/Ghostscript) is **out of
scope for now**: the Rust `mp-design` uses a stub renderer (the Scala `StubPdfRenderer`), and `mp-platform-pdf` only
holds the config types the server needs.

## Toolchain & building

- `cargo` lives at `~/.cargo/bin/cargo` (not on `PATH` in every shell). Run cargo from `rust/`.
- Several agents build in parallel: **always set your own target dir**, e.g.
  `CARGO_TARGET_DIR=target-<yourname> ~/.cargo/bin/cargo test -p mp-catalog`.
  Use `-p <crate>` — never build/test/fmt the whole workspace unless you are the integrator.
- Format only your crates: `cargo fmt -p mp-catalog`. Keep `cargo clippy -p <crate>` reasonably clean.
- Only edit **your own crates** (directories under `crates/` you were assigned). Do not edit the root `Cargo.toml`
  or other crates. If you need a third-party crate that is not in `[workspace.dependencies]`, add it to *your* crate's
  `Cargo.toml` with an explicit version. Remove deps from your `Cargo.toml` that you don't use.
- Don't commit; the orchestrator does.
- PostgreSQL tests use Testcontainers via colima/Docker (running), or `TEST_DATABASE_URL` if set
  (`mp_platform_db::testing`). They must pass, not be skipped.

## Crate map (Scala source → Rust crate)

| Rust crate | Scala source |
|---|---|
| `mp-shared` | `modules/shared` (+ the shared parts of `modules/json/SharedCodecs.scala`) |
| `mp-platform-config` | `platform/config` |
| `mp-platform-db` | `platform/db` (Database pool, migrations runner, id sequence, test support) |
| `mp-platform-blob` | `platform/blob` (local file + GCS blob storage) |
| `mp-platform-mail` | `platform/mail` |
| `mp-platform-pdf` | `platform/pdf` config types only (PDF pipeline stubbed) |
| `mp-<ctx>` for catalog, pricing, customers, identity, artwork, ordering, manufacturing, design, notifications | `modules/<ctx>/01-c-core` + `02-o-memory` + `02-o-db` (+ `customers/02-o-ares`, `notifications/02-o-templates`, `notifications/02-o-email`) + `modules/json/<Ctx>Codecs.scala` |
| `mp-notifications-events` | `modules/notifications/02-i-events` (ACL: ordering & artwork events → notifications) |
| `mp-api-kernel` | `modules/api-kernel` (error envelope, status mapping, upload wire types, rate limiter, axum helpers) |
| `mp-storefront` / `mp-backoffice` | BFF `01-c-api` + `01-c-core` + `01-i-http-api` + `02-i-http` |
| `mp-seed` | `apps/runtime/seed` (loaded from JSON exported from Scala, see below) |
| `mp-demo-data` | `apps/runtime/demo-data` |
| `mp-wiring` | `apps/runtime/wiring` + the in-memory runtime of `apps/runtime/showcase` |
| `mp-server` (bin) | `apps/server/{core,dev,prod}` |

Dependency rules (Cargo enforces them): a context crate depends only on `mp-shared` and `mp-platform-*`
(never on another context); `mp-notifications-events` may also see `mp-ordering` & `mp-artwork`; the BFF crates see
context crates + `mp-api-kernel`; only `mp-wiring` / `mp-server` see everything.

### Inside a context crate

```
crates/<ctx>/
  migrations/V1__<ctx>.sql   # copied verbatim from modules/<ctx>/02-o-db/src/main/resources/db/migration/<ctx>/
  src/lib.rs                 # pub mod …; pub use of the public API
  src/<model files>.rs       # public types & service traits (Scala 01-c-core root package)
  src/core/…                 # implementation (Scala `core` package): service impls, engines, repository traits
  src/memory.rs              # in-memory repositories + constructors building the services (Scala 02-o-memory)
  src/db.rs / src/db/…       # PostgreSQL repositories + constructors (Scala 02-o-db) + `migrations()`
  tests/…                    # ported specs (unit tests may also live in #[cfg(test)] modules)
```

Repository traits stay `pub(crate)` where possible (Scala `private[ctx]`); the **constructors** in `memory` / `db`
that return `Arc<dyn XService>` are `pub` (wiring uses them). Seed data comes in as plain parameters, exactly like
the Scala `XMemory.service(...)` signatures.

## Rust style

- Edition 2024, stable. `async-trait` for every trait used as `dyn` (services, repositories, ports):
  `#[async_trait] pub trait CatalogService: Send + Sync { async fn get_catalog(&self) -> ProductCatalog; … }`.
  Services are shared as `Arc<dyn CatalogService>`. Constructors are plain functions (`CatalogServiceLive::new(…)`,
  `memory::service(…)`, `db::service(…)`) — no DI framework.
- Method names: Scala camelCase → Rust snake_case (`getCatalog` → `get_catalog`). Type names stay identical.
- ZIO `UIO[A]` → `async fn … -> A`; `IO[E, A]` → `async fn … -> Result<A, E>`. Pure Scala functions stay sync.
  A Scala defect (`orDie`, `die`) → `panic!`/`expect` only where Scala treats it as a defect; infrastructure failures
  inside adapters that Scala turns into defects may be `expect(...)`-ed with a clear message.
- ZIO `Ref` → `std::sync::Mutex`/`RwLock` (never hold a std lock across `.await`) or `tokio::sync::Mutex`.
  Atomic multi-step updates in Scala (`Ref.modify`) must stay atomic.
- Error enums: `#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, thiserror::Error)]`, with a
  `pub fn message(&self) -> String` (and `Display`) reproducing the Scala `message` text exactly.
- Validation: Scala smart constructors returning `Validation[String, A]` → `fn new(raw) -> Result<A, String>`
  (accumulating variants → `Result<A, Vec<String>>`), plus `fn unchecked(raw) -> A` for fixtures/tests (Scala
  `.unsafe`). Opaque types → newtypes with private fields and accessor `value()`.
- `Money`/`BigDecimal` → `rust_decimal::Decimal` (never `f64` for money). Keep the Scala rounding (`HALF_UP` →
  `RoundingStrategy::MidpointAwayFromZero`) and scales. Java `MathContext.DECIMAL128` divisions → plain `Decimal`
  division (28 digits); results are rounded before they matter.
- Time: `mp_shared::time` gives `Instant` (= `chrono::DateTime<Utc>`) and an ambient clock: `time::now()` reads the
  current task's clock (system by default); tests pin/advance it with `ManualClock` (port of the Scala
  `ManualClock`). Never call `Utc::now()` directly in domain/service code.
- Logging: `tracing`. No `println!` outside binaries/tests.
- IDs drawn by facades come from `mp_shared::IdSequence`.

## Wire format (must match `modules/json/JsonSupport.scala` — jsoniter-scala)

The same serde representation is used for HTTP bodies and JSONB columns. Rules:

1. **Case class** → struct with `#[serde(rename_all = "camelCase")]` (Rust snake_case fields → Scala camelCase
   names; check the Scala field name when the conversion is ambiguous, use `#[serde(rename = "…")]` if needed).
   **Every field is written**, empty collections included. `None` is **left out**: put
   `#[serde_with::skip_serializing_none]` above the `#[derive]` of structs with `Option` fields (it also makes them
   default to `None` when missing). Collection fields get `#[serde(default)]` (a missing array decodes as empty).
   Scala fields with default values get `#[serde(default = "…")]` producing that default.
2. **Enum whose cases are all singletons** (`enum Currency { case CZK, EUR }`) → a JSON string `"CZK"`: a plain
   Rust enum of unit variants named exactly like the Scala cases.
3. **Any other enum / sealed trait** → wrapped `{"Case": {…fields…}}`, singleton cases as `{"Case": {}}`.
   In Rust: an externally tagged enum (serde default) with `#[serde(rename_all_fields = "camelCase")]`, **struct
   variants** for cases with fields, and **empty struct variants `Case {}`** for singleton cases (a unit variant
   would serialize as a bare string — wrong). A sealed trait whose cases are separate case classes may use newtype
   variants wrapping those structs (`Case(CaseStruct)` → `{"Case": {…}}`). `@named("x")` → `#[serde(rename = "x")]`.
   Watch nested sealed hierarchies and custom codecs in `modules/json/*Codecs.scala` (e.g. `enumByName`
   encodes an enum with constructor parameters as a plain string — implement such cases by hand).
4. **Decimals** (`BigDecimal`, `Money`, `Percentage`, `TaxRate`, measurements) → JSON **strings** in plain
   notation (`"12.50"`, scale preserved). `rust_decimal`'s serde does this; newtypes delegate with
   `#[serde(try_from = "Decimal", into = "Decimal")]` or hand-written impls that validate.
5. **Opaque strings/ints** → JSON string/number, validated on decode (`#[serde(try_from = "String", into = "String")]`).
   A rejected value is a decode error.
6. **Maps keyed by ids/enums** → JSON objects (`BTreeMap<Key, V>`; the key type serializes as a string).
   `LocalizedString` → `{"En": "...", "Cs": "..."}`. Sets → arrays. Tuples → arrays. `NonEmptyChunk` → non-empty
   array (`mp_shared::NonEmptyVec`).
7. `java.time.Instant` → ISO-8601 UTC string like `Instant.toString` (`2025-06-15T12:00:00Z`, fractional seconds
   in groups of 3 digits only when non-zero) — `chrono`'s `DateTime<Utc>` serde does exactly that. `LocalDate` →
   `"2025-06-15"` (`chrono::NaiveDate`). Check other `java.time` types against the Scala codecs.
8. `Int` → `i32`, `Long` → `i64`, `Double` → `f64` (only where Scala uses `Double`, e.g. geometry).

**Golden fixtures**: `rust/fixtures/` holds JSON produced by the *Scala* codecs (exported by
`apps/server/dev/src/test/scala/mpbuilder/rustfixtures/ExportRustFixtures.scala`, see `rust/fixtures/README.md`).
Every crate that owns wire types must have round-trip tests over the fixtures that apply to it: decode the
fixture into the Rust type, encode it again, and assert the two `serde_json::Value`s are equal
(`mp_shared::testing::assert_json_roundtrip::<T>(path)`). These tests are the proof of wire compatibility.

## Persistence

- Same schema as Scala: copy the context's `V*.sql` migrations verbatim into `crates/<ctx>/migrations/` and expose
  `pub fn migrations() -> mp_platform_db::MigrationSet` (embedding them with `include_str!`). Migration semantics
  (schema per context, history table, checksums) are those of `platform/db/Migrations.scala`, implemented in
  `mp-platform-db`.
- `sqlx` with **runtime** queries only (`sqlx::query`, `query_as::<_, Row>` + `#[derive(sqlx::FromRow)]` row
  structs) — no `query!` macros (no database at compile time). Same SQL semantics as the Scala Magnum adapters
  (filters evaluated in SQL, transactions where Scala uses `db.tx`, compare-and-set updates kept).
- Relational vs JSONB exactly as in Scala; JSONB columns hold the serde wire JSON (`sqlx::types::Json<T>`).
- **Contract tests**: the Scala `02-o-db` specs run the same scenarios against the in-memory and the PostgreSQL
  adapter. Port them as one generic async test body run twice (memory + `mp_platform_db::testing::fresh_database()`).

## Tests

Port the Scala specs of the code you port (`src/test/scala/...` of the same modules): same scenarios, same
assertions. ZIO Test `"group" - { "case" in { … } }` → `#[tokio::test] async fn group_case()` (or `#[test]` for
pure code). Use `pretty_assertions::assert_eq`. `cargo test -p <crate>` must be green, warnings minimal.

## Done means

- All public types/services/ports of the Scala modules you own are ported with the same behaviour.
- `cargo test -p <your crates>` green (including Postgres contract tests and fixture round-trips).
- A short `README.md` in each of your crates: what it contains, what was intentionally left out and why.

## Foundations already in place (read these before writing code)

- **`crates/shared/README.md`** — the `mp-shared` API and the cheat sheet for modelling Scala types in Rust
  (`string_id!` newtypes, `named_enum!` string enums with `name()`/`from_name()` for TEXT columns, `Money`/`decimal`
  helpers, `LocalizedString`, `NonEmptyVec`, `validate_all!`, `EventBus`/`EventHandler::for_type`, `time::now()` and
  `ManualClock`, `BlobStorage`/`ContentIngest`, `mp_shared::testing::assert_json_roundtrip*`).
- **`crates/platform-db/README.md`** — `Database` (`run`/`tx`/`attempt` with async closures), declaring migrations
  (`mp_platform_db::migration_set!("catalog", ["V1__catalog.sql"])` embeds `crates/<ctx>/migrations/<file>`),
  `columns::decoded` for corrupt-column panics, `Frag`/`SqlWhere`, and `testing::fresh_database([sets]).await`
  for contract tests (Testcontainers via colima works with no env vars; `TEST_DATABASE_URL` optional).
  `mp_platform_db::sqlx` re-exports sqlx.
- **`fixtures/README.md`** + `fixtures/EXPORT_REPORT.md` — the golden fixtures and **15 wire-format quirks** found
  in the Scala codecs (Option[Option], set ordering, `kind`-tagged upload wire types, custom encodings,
  zio-http's own error bodies, …). `fixtures/<ctx>/<Type>.json` = array of samples of that Scala type;
  `fixtures/<ctx>/<Error>.messages.json` = `{value, message, status}` per error case (exact message text and HTTP
  status); `fixtures/{storefront,backoffice}/facade/*.json` = facade outputs; `fixtures/http/**` = recorded HTTP
  exchanges against the Scala server (all 133 BFF routes + system routes) and the Scala `openapi.json`.
- Seed & demo data exported from Scala: `crates/seed/data/*.json`, `crates/demo-data/data/*`.

**Every fixture file in `fixtures/<your ctx>/` must be covered by a round-trip test** (the shared crate's test fails
on fixture files with no mapped Rust type — copy that pattern) and every `*.messages.json` must be checked against
your `message()` texts.
