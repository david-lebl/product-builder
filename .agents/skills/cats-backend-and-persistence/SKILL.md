---
name: cats-backend-and-persistence
description: >
  Conventions and pitfalls for cats-effect 3 IO/EitherT, fs2, jsoniter-scala,
  Doobie PostgreSQL persistence, Tapir + http4s Ember routes, and CESpec tests
  across modules/*, platform/*, and apps/server/*. Use when writing or modifying
  backend services, repositories, SQL migrations, HTTP endpoints, or persistence
  contract tests.
---

# Typelevel Backend, Persistence & HTTP Routes

> For deciding *which* layer a file belongs in (`01-c-core` vs `02-*` vs `platform/*`), see `.agents/skills/platform-and-adapters/SKILL.md`.

## 1. cats-effect `IO` / `EitherT` & Domain Style

- **Plain constructors & `Resource`:** Services return `IO[A]` or `EitherT[IO, E, A]` and wire via plain factories (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`).
- **Never block a compute worker (`IO.blocking`):** In cats-effect 3.6+, fs2-io sockets (including Ember server connections) register on a compute worker's poller. Calling blocking I/O inside plain `IO { … }` (e.g., `Files.*`, process probes, JDK HTTP client in tests, SMTP test waits) parks that worker and starves every socket on its poller, hanging servers/tests under load. Always wrap blocking calls in `IO.blocking`.
- **Never nest or discard effects:** `.map(x => io)` compiles to `IO[IO[…]]` or `EitherT[IO, E, IO[…]]` whose inner effect **silently never runs**. Use `flatMap` / `for`-comprehensions (`-Wvalue-discard` is an error in backend & UI modules). Mixed pure/effect `if`/`match` branches need `IO.pure` / `IO.unit`.
- **`Ref.modify` tuple order:** `Ref.modify` returns `(newState, result)` — not `(result, newState)`. When both have the same type, swapping them silently compiles with the wrong behavior.
- **Cross-compiled time:** `IO.realTimeInstant` is JVM-only; use `IO.realTime` in cross-compiled code.
- **Opaque types & `Money`:** Validate IDs and value objects via smart constructors (`.unsafe` only in tests/seed fixtures). `Money` wraps `BigDecimal` (`HALF_UP`); never use `Double`.
- **Server-side pricing authority:** Never accept client-supplied prices or `CartLine` price snapshots on checkout/quick-order routes; accept configuration inputs and re-configure/re-price server-side in the facade.
- **IDs & blobs:** Draw IDs from `IdSequence`. Stream artwork bytes through staged uploads into `BlobStorage`; aggregates store `StoredFile` keys, never URLs (`BlobLinks` resolves root-relative `/api/v1/blobs/...` against `apiBaseUrl`).

## 2. JSON (`jsoniter-scala`) & Tapir `Schema`

- **Always import givens:** `import mpbuilder.json.JsonSupport.{*, given}` (`*` alone misses givens).
- **Explicit `given` for every enum, sealed trait, and opaque type:**
  - A nested enum/sealed trait without its own `given` is derived with the enclosing type's config.
  - Opaque types are dealiased by default in jsoniter-scala — a missing `given` silently bypasses the smart constructor!
- **Recursive Tapir `Schema` deadlock (CRITICAL):** Never write `given xSchema: Schema[RecursiveType] = Schema.derived` for recursive ADTs (e.g., `CatalogError` holding `NonEmptyChunk[CatalogError]` or recursive rule predicates). Scala 3 compiles the given to a `lazy val` that **deadlocks forever on first use** with no exception or log. Give recursive types a non-derived named `Schema.anyObject` instead.
- **Cross-compiled Tapir endpoints:** Shared endpoints (`01-i-http-api`) still require `Schema[A]` in scope on Scala.js even when only the client interpreter runs.

## 3. PostgreSQL Persistence (Doobie + HikariCP)

- **Repository visibility:** Keep repository ports `private[<ctx>]` in `01-c-core`.
- **Relational for transactional data:** Map tables to private `*Row` case classes (columns by position, `doobie.generic.auto`) with `sql"…".query[Row]` inside `db.run` / `db.tx`. Bind domain types with `SqlColumns` / `SharedColumns` (Doobie `Meta` givens).
- **SQL-side search:** List/search ports take filters (`search(OrderFilter)`) evaluated in SQL; contract specs verify parity with `02-o-memory`.
- **JSONB only for documents & frozen snapshots:** Use `SqlColumns.json[A]` (jsoniter-scala `JsonValueCodec`) only for document-shaped config (catalog, pricelists, agreements, cost sheets) and immutable snapshots read back whole (`ProductSnapshot`, `LocalizedString`).
- **Migrations:** Put SQL files under `modules/<ctx>/02-o-db/src/main/resources/db/migration/<ctx>/` **and** register them in `MigrationSet`. Pre-production, migrations may be edited/squashed directly (reset local DBs with `docker compose down -v`).

## 4. HTTP Routes (Tapir + http4s Ember)

- **Sized upload requests on Ember client:** Use `.withEntity(bytes)` (sends `Content-Length`) rather than `.withBodyStream(...)` (sends `Transfer-Encoding: chunked`, which hangs until idle timeout when the server refuses early).
- **Drain unread bodies on early refusal (`413`/`422`):** Ember closes the connection if a route responds without reading the request body, causing clients to see `Connection reset` instead of the status. Use `ApiServer.consumingBody` to drain up to a bound before answering.

## 5. Testing

- Tests extend `mpbuilder.testkit.CESpec` (munit + cats-effect-testkit) and bind `Resource`s with `.scoped`. `CESpec` fails a test body that accidentally yields an unrun `IO`.
- **No `sleep`:** Use `Deferred` / latches for concurrent coordination.
- DB tests (`02-o-db`, `platform.db`, `apps.server.*`) need Docker/Podman (Testcontainers) or `TEST_DATABASE_URL` with `CREATEDB`.

```bash
./mill verifyDeps
./mill 'modules.<ctx>.01-c-core.jvm.test'
./mill 'modules.<ctx>.02-o-db.test'
./mill apps.runtime.showcase.jvm.test
./mill apps.server.prod.test
```
