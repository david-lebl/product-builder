---
name: kyo-backend-and-persistence
description: >
  Conventions and pitfalls for Kyo effects, PostgreSQL (kyo-sql) persistence,
  kyo-http routes, JSON codecs, and backend tests across modules/*, platform/*,
  and apps/server/*. Use when writing or modifying backend services, repositories,
  SQL migrations, HTTP routes, or persistence contract tests.
---

# Kyo Backend, Persistence & HTTP Routes

> For deciding *which* layer a file belongs in (`01-c-core` vs `02-*` vs `platform/*`), see `.agents/skills/platform-and-adapters/SKILL.md`.

## 1. Kyo Effects & Domain Style

- **Plain constructors, no `Layer`s:** Services return `A < Async` or `A < (Async & Abort[E])` and wire via plain factories (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`). Use `mpbuilder.shared.Effects` (`orFail`, `someOrFail`, `.either`, `.as`, `ref.update`, `Effects.traverse`) and `kyo-combinators` (`mapAbort`, `orPanic`, `*>`).
- **Never discard an effect (`-Wvalue-discard`):** A Kyo computation is a value. Writing `def save(x: T): Unit < Async = ref.updateAndGet(_ + …)` compiles via value discarding and **silently never runs**. Use `ref.update(f)` or append `.unit`. Treat `-Wvalue-discard` warnings as errors.
- **Mixed pure/effect branches:** In a `for`-comprehension, `x <- if cond then pure else Abort.fail(e)` fails to compile (`value flatMap is not a member of A | Nothing < Abort[E]`). Ascribe the branch expression: `(if cond then pure else Abort.fail(e)): A < Abort[E]`.
- **Opaque types & `Money`:** Validate IDs and value objects via `mpbuilder.shared.Validation[E, A]` (use `.unsafe` only in tests/seed fixtures). `Money` wraps `BigDecimal` (`HALF_UP`); never use `Double` for money.
- **Server-side pricing authority:** Never accept client-supplied prices or `CartLine` price snapshots on checkout/quick-order routes; accept configuration inputs and re-configure/re-price server-side in the facade.
- **IDs & blobs:** Facades draw IDs from `IdSequence` (never an in-memory counter). Artwork bytes stream to `BlobStorage` via staged uploads (`beginUpload` → `PUT` parts → `FileUpload`); aggregates store `StoredFile` keys, never URLs (`BlobLinks` resolves root-relative `/api/v1/blobs/...` against `apiBaseUrl` for cross-origin SPAs).

## 2. PostgreSQL Persistence (`02-o-db` & `02-o-memory`)

- **Repository visibility:** Keep repository ports `private[<ctx>]` in `01-c-core`.
- **Relational for transactional data:** Use one column per scalar field, flattened value objects (`billing_*`, `shipping_*`), ADTs as discriminator + nullable payload columns with `CHECK` constraints, and collections in child tables (`ON DELETE CASCADE`). Read via private snake_case `*Row` case classes (`given SqlNaming = SqlNaming.SnakeCase`) and bind domain types with `SqlColumns` / `SharedColumns`.
- **SQL-side search:** List/search ports take a filter (`search(OrderFilter)`); Postgres evaluates it in SQL, while the reference semantics live in core and contract specs verify parity.
- **JSONB only for documents & frozen snapshots:** Use `Sql.jsonColumn` (with `Schema` from `modules/json`) only for document-shaped config (catalog, pricelists, agreements, cost sheets) and immutable snapshots read back whole (`ProductSnapshot`, `LocalizedString`).
- **Migrations:** Put SQL files under `modules/<ctx>/02-o-db/src/main/resources/db/migration/<ctx>/` **and** register them in the context's `MigrationSet`. Pre-production, migrations may be edited/squashed directly (reset local DBs with `docker compose down -v`).
- **Contract specs & wiring:** Every persistence change must keep both `02-o-memory` and `02-o-db` contract tests green. Wire new runtime-wide services once in `apps/runtime/wiring` (`AppAssembly` + `ContextAdapters` for both `MemoryAdapters` and `PostgresAdapters`).

## 3. HTTP Routes (`kyo-http`) & Codecs (`modules/json`)

- **Concrete error envelopes (`ConcreteTag`):** kyo-http's `.error[T]` rejects generic types. Declare non-generic per-BFF error envelope case classes (e.g., `StorefrontRoutes.NotFound(message, error: StorefrontError)`) and register one per HTTP status.
- **Avoid the JVM 64 KB `<init>` limit:** `bodyJson[T]` and `.error[…]` are inline macros. Split large route tables into focused helper methods concatenated with `++` (`authRoutes ++ ordersRoutes ++ …`).
- **DTOs & codecs:** Wire DTOs and URL layouts live in `modules/<bff>/01-i-http-api`; shared domain `Schema`s live in `modules/json` (opaque types decode via `JsonSupport.validated`). Keep `ui/http-client` in lockstep when changing routes or DTOs.

## 4. Testing

- Use `kyo-test` (`class XSpec extends Test[Any]`).
- **Never use `sleep` for synchronization:** Use latches/promises (`Promise.init` / `Latch.init`) for concurrent coordination.
- **DB tests** (`02-o-db`, `platform.db`, `apps.server.*`) require Docker/Podman (`kyo-pod`) or `TEST_DATABASE_URL` pointing to a Postgres role with `CREATEDB`.

```bash
./mill verifyDeps
./mill 'modules.<ctx>.01-c-core.jvm.test'
./mill 'modules.<ctx>.02-o-db.test'
./mill apps.runtime.showcase.jvm.test
./mill apps.server.prod.test
```
