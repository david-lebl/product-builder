# Ox + Direct-Style Ecosystem Findings

Bugs, footguns, gaps, and ergonomic notes encountered while porting the full platform to **Ox 1.1.3**, **Tapir 1.14.3
Netty Sync**, **sttp client4 4.1.3**, **direct-style Magnum 2.0.0**, and **Scala 3 `boundary`/`break`** on JDK 25
(branch [`ox`](../ox.md), PR [#333](https://github.com/david-lebl/product-builder/pull/333)).

---

## 1. `scala.util.boundary.Break` is caught by `NonFatal` (`Footgun`)

- **Impact:** High — silent error-message corruption or swallowed typed errors.
- **Details:** In Scala 3, `scala.util.boundary.Break` extends `RuntimeException` (with `NoStackTrace`), *not*
  `ControlThrowable`, so `case NonFatal(ex) => ...` inside an `either { ... }` (or `ox.either { ... }`) block catches
  normal short-circuit `Left` breaks and turns them into generic "unexpected exception" failures.
- **Where it bit us:** `ProductionPdfRenderer.render` wrapped Stage 1/2 `.ok` calls inside `try ... catch case NonFatal(ex) => Effects.fail(s"PDF rendering panicked: ...")`. A legitimate `Left("Ghostscript is required ...")` was caught by `NonFatal` and rewritten to `"PDF rendering panicked: null"`.
- **Workaround:** Either keep `try ... catch` *outside* `either { ... }` or explicitly rethrow `case b: scala.util.boundary.Break[?] => throw b` before `case NonFatal(ex)`.
- **Upstream suggestion:** Scala 3 stdlib / Ox docs should highlight `NonFatal` vs `Break` prominently, or `ox.either` could document a lint/helper for catching exceptions safely inside `either` blocks.

## 2. Ox is JVM-only — cross-compiled JVM + Scala.js apps need a pure direct-style core (`Gap`)

- **Impact:** Architectural — affects every full-stack Scala 3 + Scala.js project.
- **Details:** `com.softwaremill.ox::core` requires JDK 21+ virtual threads and has no Scala.js artifact. In a
  cross-compiled modular monolith, importing `ox.*` (even `ox.either`) in `01-c-core` breaks Scala.js compilation.
- **Workaround:** Keep `01-c-core`, `02-o-memory`, and `apps/runtime/*` in plain Scala 3 stdlib (`A` / `Either[E, A]` +
  a 15-line `scala.util.boundary` `either` helper), restrict `ox.*` to JVM-only layers (`platform/*`, `apps/server/*`,
  `scala-jvm` shims like `PlatformClock` / `CachedValue`), and bridge the browser's async `fetch` calls via a thin
  `Future`-based `StorefrontClient` / `BackofficeClient` in `ui/files/src/main/scala-js` (with `fromSync` for the static
  in-memory demo).
- **Upside:** no effect runtime is linked into Scala.js, which gives the smallest Scala browser bundles
  ([benchmarks](../benchmarks.md)).
- **Upstream suggestion:** Publishing a tiny cross-compiled `ox-either` (or `ox-core-common`) artifact containing only
  `either` / `ok` / `fail` would eliminate duplicating the 15-line boundary helper in cross-compiled repos.

## 3. Name clash between local `either` and `ox.either` (`DX`)

- **Impact:** Low — compile error whenever both `import mpbuilder.shared.*` and `import ox.*` are in scope.
- **Details:** Because cross-compiled modules need a local `either` helper (finding #2), JVM-only modules like
  `platform/db/Database.scala` that import both `mpbuilder.shared.*` and `ox.*` hit `Reference to either is ambiguous`.
- **Workaround:** Qualify `mpbuilder.shared.either { ... }` or use selective `import ox.{Ox, supervised, releaseAfterScope}` imports.

## 4. Higher idle RSS and assembly jar size on Tapir Netty Sync (`Perf`)

- **Impact:** Medium — +200 MiB idle RSS and +34 MB fat jar vs `zio` (`zio-http`).
- **Details:** the server idles at 558 MiB RSS (358 MiB on ZIO, 371 MiB on cats-effect); after load all three are close
  (1.5–1.7 GiB). The production jar is 151 MB in 191 jars, pulling in Netty, Tapir, `openapi-circe` (with circe and
  cats-core), sttp4 and Logback.

## 5. Tapir 1.14.3 `CORSConfig` API details (`DX`)

- **Impact:** Low — minor compile-time surprises when porting from `zio-http`.
- **Details:** `CORSConfig.preflightResponseStatusCode` takes `sttp.model.StatusCode` (not `Int`), and
  `CORSConfig.allowHeaders` takes varargs `String*` rather than `Set[String]`/`List[String]`.
- **Workaround:** Pass `StatusCode.NoContent` and `names*`.

## 6. No cooperative cancellation on Scala.js `Future` (`Gap`)

- **Impact:** Low–Medium — UI loaders need explicit staleness guards.
- **Details:** Without ZIO or cats-effect fibers in the browser, `Loaders` cannot interrupt an in-flight `fetch`
  `Future` when a route or filter changes.
- **Workaround:** Each `Loaders.observe` / `latest` / `latestEach` emission gets a child `UiScope` closed on
  supersession; async callbacks check `if !scope.isClosed` before writing to `VarRef`s, and `UiRuntime.runScoped`
  untracks abandoned loads immediately so `Loaders.settled` / `Dom.idle` never hang.

## 7. No Logback configuration means DEBUG logging per request (`Footgun`)

- **Impact:** High until noticed. Tapir's Netty server brings in Logback; without a `logback.xml` its root level is
  `DEBUG`, so Netty and Tapir log every request. One benchmark session wrote 3.1 GB of log and lost about 40 % of
  `/healthz` throughput.
- **Status:** the `ox` branch still ships no server `logback.xml`. The benchmarks pass one with
  `-Dlogback.configurationFile`; the branch should add its own.

---

## What worked particularly well

- **Direct-style Magnum 2.0.0 (`connect` / `transact`) on virtual threads:** dropping `magnumzio` simplified
  `platform/db` and all 8 `02-o-db` adapters, and every PostgreSQL contract spec passed on the first run.
- **`ox.ForkLocal` for `ManualClock`:** test clock overrides propagate cleanly across child virtual threads inside
  `supervised { ... }` without threading `using Clock` through 100+ service methods.
- **`ox.OxApp` + `supervised` + `forkDiscard` + `releaseAfterScope`:** replaced `ZIOAppDefault`, `Scope`, and
  background fiber loops (`Housekeeping`, `NotificationDispatcher`, `ProductionPdfDispatcher`, `NettySyncServer`,
  `HikariDataSource`) with minimal, readable code and automatic graceful shutdown.
- **Tapir Netty Sync + jsoniter-scala:** one cross-compiled endpoint definition, a compact 0.29 MB OpenAPI document and
  quote throughput on par with Kyo and ZIO.
