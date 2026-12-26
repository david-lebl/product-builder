---
name: zio-backend-and-persistence
description: >
  Conventions and pitfalls for ZIO 2 effects, jsoniter-scala + zio-schema codecs,
  Magnum PostgreSQL persistence, zio-http endpoints, and ZIO Test specs across
  modules/*, platform/*, and apps/server/*. Use when writing or modifying backend
  services, repositories, SQL migrations, HTTP endpoints, or persistence contract tests.
---

# ZIO Backend, Persistence & HTTP Routes

> For deciding *which* layer a file belongs in (`01-c-core` vs `02-*` vs `platform/*`), see `.agents/skills/platform-and-adapters/SKILL.md`.

## 1. ZIO Effects & Domain Style

- **Plain constructors, no `ZLayer`s:** Services return `UIO[A]` or `IO[E, A]` and wire via plain factories (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`). Server mains extend `ZIOAppDefault`. Use helpers in `mpbuilder.shared.Effects`.
- **Never nest or discard an effect:** `.map(x => zioEffect)` compiles to `ZIO[…, ZIO[…]]` whose inner effect **silently never runs** (`-Wvalue-discard` does not catch nesting). Use `flatMap` / `for`-comprehensions. To audit for accidental nesting, add `-Vprint:typer` to `out/scalac-extra`, compile, grep for `ZIO[…, ZIO[`, then remove the file.
- **Defects vs typed errors:** `.either` and `.catchAll` do not catch defects. Background loops that must survive unexpected failures must use `.exit` or `.catchAllCause`. Domain error ADTs are not `Throwable`, so use `.orDieWith` (not `.orDie`).
- **Opaque types & `Money`:** Validate IDs and value objects via `zio.prelude.Validation[E, A]` (`.unsafe` only in tests/seed fixtures; non-empty collections use `zio.NonEmptyChunk`). `Money` wraps `BigDecimal` (`HALF_UP`); never use `Double`.
- **Server-side pricing authority:** Never accept client-supplied prices or `CartLine` price snapshots on checkout/quick-order endpoints; accept configuration inputs and re-configure/re-price server-side in the facade.
- **IDs & blobs:** Draw IDs from `IdSequence`. Stream artwork bytes through staged uploads into `BlobStorage`; aggregates store `StoredFile` keys, never URLs (`BlobLinks` resolves root-relative `/api/v1/blobs/...` against `apiBaseUrl`).

## 2. JSON (`jsoniter-scala`) & OpenAPI (`zio-schema`)

- **Always import givens:** `import mpbuilder.json.JsonSupport.{*, given}` (`*` alone misses givens).
- **Explicit `given` for every enum, sealed trait, and opaque type:**
  - A nested enum/sealed trait without its own `given` is derived with the enclosing type's config.
  - Opaque types are dealiased by default in jsoniter-scala — a missing `given` silently bypasses the smart constructor!
  - Name collection/nested givens explicitly (e.g., `given orderViewList: JsonValueCodec[List[OrderView]]`) so exports do not clash.
- **OpenAPI schemas (`zio-schema`, JVM only):** New public types need both a jsoniter codec and a `Schema` (`*Schemas` / `*ApiSchemas` in `01-i-http-api/src/main/scala-jvm`). For enums with constructor parameters, use `SchemaSupport.enumByName` (`DeriveSchema.gen` fails to round-trip them).
- **Prevent silent Schema-JSON fallback in `zio-http`:** Route modules MUST `import ApiServer.given` (our jsoniter-backed `HttpContentCodec`); without it, `zio-http` silently falls back to `HttpContentCodec.fromSchema`. Always run `EndpointCodecsSpec`.

## 3. PostgreSQL Persistence (Magnum + HikariCP)

- **Repository visibility:** Keep repository ports `private[<ctx>]` in `01-c-core`.
- **Relational for transactional data:** Map tables to private `*Row` case classes (`derives DbCodec`, columns by position) using Magnum's `sql"…".query[Row].run()` inside `db.run` / `db.tx`. Bind domain types with `SqlColumns` / `SharedColumns` (`DbCodec` givens).
- **Magnum `sql"…"` escape pitfall:** Magnum processes Scala string escapes in `sql"…"`, so `'\s+'` reaches PostgreSQL as `'s+'`. Double-escape backslashes (`'\\s+'`) or pass regexes as bound parameters.
- **SQL-side search:** List/search ports take filters (`search(OrderFilter)`) evaluated in SQL; contract specs verify parity with `02-o-memory`.
- **JSONB only for documents & frozen snapshots:** Use `SqlColumns.json[A]` (jsoniter-scala) only for document-shaped config (catalog, pricelists, agreements, cost sheets) and immutable snapshots read back whole (`ProductSnapshot`, `LocalizedString`).
- **Migrations:** Put SQL files under `modules/<ctx>/02-o-db/src/main/resources/db/migration/<ctx>/` **and** register them in `MigrationSet`. Pre-production, migrations may be edited/squashed directly (reset local DBs with `docker compose down -v`).

## 4. HTTP Routes (`zio-http`)

- **Binary streaming uploads:** Never use `.inStream[Byte]` — `zio-http` validates element-by-element (~1-byte chunks, ~37 s for 16 MiB). Always use `.inStream[Chunk[Byte]](using octets, summon)` with our `application/octet-stream` codec.
- **CORS:** `Middleware.cors` matches `Access-Control-Request-Headers` case-sensitively while browsers send lowercase; list allowed headers in both cases.
- **Plain route path decoding:** Failing a `PathCodec` on a plain `Routes` route produces a 500 defect; capture `PathCodec.string` and decode via `ApiServer.pathSegment`.

## 5. Testing

- All test suites MUST extend `mpbuilder.testkit.ZSpec` as an **`object`** (a `class` spec is silently ignored by ZIO Test discovery).
- **No `sleep`:** Use latches/promises for concurrency and `ManualClock` for time-dependent tests.
- DB tests (`02-o-db`, `platform.db`, `apps.server.*`) need Docker/Podman (Testcontainers) or `TEST_DATABASE_URL` with `CREATEDB`.

```bash
./mill verifyDeps
./mill 'modules.<ctx>.01-c-core.jvm.test'
./mill 'modules.<ctx>.02-o-db.test'
./mill apps.runtime.showcase.jvm.test
./mill apps.server.prod.test
```
