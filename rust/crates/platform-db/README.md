# mp-platform-db

Rust port of `platform/db` (Magnum + HikariCP → sqlx `PgPool`).

| Rust | Scala |
|---|---|
| `DbConfig { url, user, password, max_pool_size }` (`DbConfig::new(url, user, pw)` = pool 10, `jdbc()`, `connect_options()`, redacting `Display`/`Debug`) | `DbConfig` |
| `DbError::{UniqueViolation, MigrationFailed, Unexpected}(String)` + `message()` | `DbError` |
| `Database::connect(&config, &sets)` (pool + platform set + `sets` migrated) | `Database.make` |
| `db.run(async \|c\| …)`, `db.tx(async \|c\| …)` (panic on SQL errors = `orDie`), `db.attempt(async \|c\| …) -> Result<A, DbError>`, `db.begin()`, `db.pool()`, `db.block_count()` | `run` / `tx` / `attempt` / `blockCount` |
| `MigrationSet::new(schema, [(file, sql)])`, `migration_set!("ctx", ["V1__ctx.sql"])`, `migrations::run`, `migrations::platform()` | `MigrationSet`, `Migrations` |
| `PostgresIdSequence::new(db)` (`impl mp_shared::IdSequence`) | `PostgresIdSequence` |
| `Frag` (+ `Frag::lit`, `Frag::bind`, `+`, `into_builder`/`push_to` a sqlx `QueryBuilder`), `SqlWhere::{all, any_of, contains, contains_any}` | `Frags`, `SqlWhere` |
| `columns::{decoded, corrupt, enum_name}` | reading side of `SqlColumns` |
| `Numeric` (scale-preserving `NUMERIC` ↔ `Decimal` codec, `Numeric::opt` / `Numeric::unwrap_opt`) | `BigDecimal` columns of `SqlColumns` / JDBC |
| `testing::{fresh_database, fresh_database_config, server, Server}` | `PostgresTestSupport` (test sources in Scala; a public module here so every context crate's tests can use it) |

## Migrations

Same semantics and on-disk format as `Migrations.scala`, so both servers accept each other's databases: one
PostgreSQL schema per set, a `<schema>.schema_migrations (version, script, checksum, applied_at)` history table, a
per-schema advisory lock (same key), SHA-256 hex checksums of the script text, each pending script in its own
transaction, and `MigrationFailed("[schema] applied migration V1__x.sql was modified after it ran")` when an applied
script changed. Scripts are embedded at compile time from the context crate's `migrations/` directory:

```rust
pub fn migrations() -> mp_platform_db::MigrationSet {
    mp_platform_db::migration_set!("catalog", ["V1__catalog.sql"])
}
```

## `NUMERIC` columns: always `Numeric`, never a bare `Decimal`

sqlx 0.8's `Decimal` codec drops the **scale of a zero** in both directions (`sqlx-postgres` `types/rust_decimal.rs`):
encoding sends any zero as `PgNumeric::ZERO` (dscale 0), so PostgreSQL stores `0` for `0.00`; decoding returns
`Decimal::ZERO` as soon as the value has no digits, ignoring the dscale PostgreSQL sends, so even a stored `0.00` (or a
zero in a `NUMERIC(12,2)` column) reads back as `0`. Non-zero values keep their scale. Since decimals go on the wire in
plain notation with their scale (`"0.00"`, like Scala's `BigDecimal` over JDBC), a bare `Decimal` column makes the JSON
after a PostgreSQL round trip differ from the in-memory adapter and from the Scala server.

`mp_platform_db::Numeric(pub Decimal)` implements `sqlx::Type/Encode/Decode<Postgres>` (+ arrays): it writes and reads
the binary header of a zero itself (dscale = the scale) and delegates every other value to sqlx; the text format already
keeps the scale. NaN / infinities are rejected (not read as zero). PostgreSQL has no negative zero (`-0.00` reads back
as `0.00`, as with Java's `BigDecimal`), a zero read with a scale above 28 is clamped to 28, and a typed `NUMERIC(p, s)`
column rounds every value to scale `s` (PostgreSQL semantics). Use it for every `NUMERIC` column:

```rust
#[derive(sqlx::FromRow)]
struct Row { amount: Numeric, limit: Option<Numeric> }
// read:  Money::new(row.amount.0), Numeric::unwrap_opt(row.limit)
// write: .bind(Numeric(money.value())), .bind(Numeric::opt(maybe_decimal))
```

JSONB columns need nothing: `sqlx::types::Json<T>` stores the serde wire JSON, where decimals are strings.
`tests/numeric_spec.rs` pins the sqlx behaviour and checks `Numeric` against a real PostgreSQL; every context crate
with `NUMERIC` columns (customers, pricing, artwork, ordering) has a contract test that a zero with scale round-trips.

## Test fixture (`mp_platform_db::testing`)

`fresh_database([ctx::db::migrations()]).await` creates a brand-new database (named `printcraft_test_<run>_<n>`) with
the platform set and the given sets migrated, and returns a `Database` whose pool belongs to the calling test's
runtime. The server is either `TEST_DATABASE_URL` (`postgresql://user:pw@host:port/postgres`, a role with `CREATEDB`;
the created databases are dropped at process exit) or ONE `postgres:17-alpine` Testcontainers container per test
process, started lazily on a dedicated thread + tokio runtime (so it never depends on a finished test runtime) and
removed by an `atexit` hook.

Docker: `DOCKER_HOST` when set; otherwise Testcontainers' default sockets; otherwise the active Docker CLI context's
endpoint (`docker context inspect`) — colima works without any variable. Testcontainers-rs has no Ryuk, so
`TESTCONTAINERS_RYUK_DISABLED` is not needed. A killed test process can leave a container behind:
`docker rm -f $(docker ps -aq --filter label=mp-platform-db=test)`.

## Deviations / left out

- Blocks are async closures over `&mut PgConnection` instead of Magnum's direct-style `DbCon ?=>` blocks.
- `SqlColumns` / `SharedColumns` (Magnum `DbCodec` givens) are not ported: the orphan rule prevents implementing sqlx
  traits for `mp_shared` types here. Row structs hold primitive columns and adapters convert them with the domain
  smart constructors, using `columns::decoded` for the "corrupt column" panic; JSONB columns use
  `sqlx::types::Json<T>` with the serde wire format.
- Migration scripts are compiled in (`include_str!`), so the Scala "missing classpath resource" error cannot occur.
