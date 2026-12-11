# 2026-12-11 — Backend to cats-effect (`cats-backend`)

**PR:** [#314](https://github.com/david-lebl/product-builder/pull/314) (branch `refactor/backend-cats-effect` = `cats-backend`)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

The whole backend (context cores, memory and Postgres adapters, BFF facades, HTTP routes and servers, `platform`,
every backend test) is rewritten from Kyo to the Typelevel stack: cats-effect 3 `IO` with `EitherT[IO, E, A]` for
typed errors, fs2, circe, Doobie + HikariCP, Tapir on http4s Ember (server and JVM client), ciris, log4cats, munit +
cats-effect-testkit and Testcontainers. Domain logic, BFF contracts, module layout (`verifyDeps`), URLs, error
semantics and the JSON wire format are unchanged. The Kyo UI stays and calls the facades through a new
`mpbuilder.ui.shared.Cats` bridge. Following [stack-alternatives](../stack-alternatives/README.md), this is an
alternative, not a replacement for `develop`.

## Changes Made

- **build.mill / package.mill**: Typelevel dependency sets (`backendCoreDeps`, `jsonDeps`, `httpDeps`,
  `httpClientDeps`, `dbDeps`, `configDeps`, `dbTestDeps`), munit test framework for backend modules (kyo-test stays
  for `ui/*`), `discarded non-Unit value` as an error in backend modules, Testcontainers pointed at the active Docker
  context.
- **modules/testkit** (new): `CESpec` (nested test layout, `IO` / `EitherT` / `Resource` bodies, `.ok`, `.scoped`,
  `scope`, timeouts, `assert` macro) and `ManualClock` over `TestControl`.
- **modules/shared**: `Effects` (`liftE`, `someOrFail`, `orFail`, `either`, `orPanic`, …), `EventBus`, `CachedValue`,
  `BlobStorage` / `ContentIngest` on `fs2.Stream[IO, Byte]` (`BlobStreamError` carries `BlobError` in a stream),
  `ByteSize`, `Log`.
- **Context cores and `02-o-memory`**: services return `IO` / `EitherT`; in-memory repositories on `Ref`.
- **modules/json** and the `01-i-http-api` codecs: circe `ConfiguredCodec`s configured to keep kyo-schema's wire
  format.
- **platform**: Doobie `Database` (`Resource`), `Migrations`, `SqlColumns` (`Meta`), `SqlWhere` (`Fragment`),
  `PostgresIdSequence`, blob storages, ciris-backed `EnvReader`, mail and PDF on `IO`.
- **`02-o-db` adapters**: Doobie; **`02-o-ares`**: Ember client (JVM) / `fetch` (JS).
- **api-kernel / `02-i-http`**: Tapir endpoints (`StorefrontRoutes`, `BackofficeRoutes`, 137 operations), generated
  Tapir schemas (`ApiSchemas`, `*ApiSchemas`), `ApiServer` helpers (`consumingBody`, `octets`), `RateLimiter` as
  http4s middleware.
- **apps/server**: `ApiHttpServer` on Ember (`Resource`), `SystemRoutes` in Tapir, `IOApp` mains, `Resource`-based
  runtimes.
- **ui**: `Cats.get` / `Cats.run` bridge; `ui/http-client` facades on `EitherT` over an Ember (JVM) / `fetch` (JS)
  transport, upload transport still Kyo; `BrowserBlobStore` implements the CE `BlobStorage`; test fakes adapted.
- **Docs**: branch `CLAUDE.md`, [cats-backend.md](../stack-alternatives/backend/cats-backend.md), tables in the stack
  alternatives READMEs, root `README.md` and `docs/INDEX.md`,
  [typelevel-ecosystem-findings.md](../analysis/typelevel-ecosystem-findings.md) (16 entries).

## Decisions & Rationale

- **`EitherT[IO, E, A]` over cats-mtl `Raise`**: explicit in signatures like Kyo's `Abort[E]`, and works with the
  extension-method helpers; cats-mtl's context functions don't (findings #14).
- **Tapir instead of plain http4s routes**: the OpenAPI document is generated from the same endpoint descriptions,
  as with kyo-http and zio-http.
- **Doobie instead of Skunk**: the existing SQL and JDBC-based migrations port directly; Skunk is listed as a
  candidate.
- **Own Kyo ↔ cats-effect bridge**: kyo-cats isn't published for Kyo 1.0.0-RC7.
- **Wire format unchanged** (enums `{"Case":{}}`, `BigDecimal` as strings), so nothing stored has to be migrated.

## Behaviour Differences

- Over-limit `Expect: 100-continue` uploads answer `413` (Kyo: `417`).
- Request bodies that don't decode answer Tapir's plain-text `400`.
- OpenAPI describes the recursive predicate and error types as plain objects.

## Benchmarks

Same session as Kyo and ZIO + jsoniter ([benchmarks.md](../stack-alternatives/backend/benchmarks.md#session-3-kyo-vs-zio--jsoniter-vs-cats-effect)):
uploads 220 MiB/s (Kyo 84, ZIO 206), idle RSS 370 MB (Kyo 1 000, ZIO 360), start-up 1.9 s; catalog 14.7 k req/s
(Kyo 26.1 k, ZIO + jsoniter 52.6 k) and quotes 52.7 k (Kyo 74.6 k), held back by circe encoding (findings #16).

## Issues Encountered

- A nested effect in `StorefrontFacadeLive.verifyDrafts` (Kyo `map` flattens, cats-effect's doesn't), caught by a test.
- Recursive `lazy given` Tapir schemas deadlocked the first request; Ember closed connections on unread request bodies;
  the Ember client sent upload parts chunked. All in the findings document with workarounds.

## Follow-up Items

- [x] Push the branch as `cats-backend` and open the PR (#314); documented on `develop` in #315.
- [x] Run the [benchmarks](../stack-alternatives/backend/benchmarks.md) and add a cats-effect column (session 3).
- [ ] Encode HTTP responses with jsoniter-scala to close the catalog throughput gap (findings #16).
- [ ] Run the six bundles in a browser.
- [ ] Optionally map Tapir decode failures to the `ApiError` envelope.
