# Ox + Tapir + Laminar Stack (`ox`)

| | |
|---|---|
| **Branch** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) (PR [#333](https://github.com/david-lebl/product-builder/pull/333), based on `zio` + `refactor/rest-api-tapir` @ `99665794`) |
| **Status** | Alternative: **complete, all JVM/DB/HTTP suites green & all 6 `fullLinkJS` bundles linked** |
| **PR** | [#333](https://github.com/david-lebl/product-builder/pull/333) (`refactor/ox-rewrite-analysis` → `ox`) |
| **Library findings** | [findings/ox-ecosystem-findings.md](findings/ox-ecosystem-findings.md) · [findings/laminar-ecosystem-findings.md](findings/laminar-ecosystem-findings.md) |

## Stack

The entire platform — all 9 bounded contexts, both BFFs, PostgreSQL adapters, shared Tapir HTTP server/clients, 6 web
bundles and Design Studio — is implemented end to end in **direct-style Scala 3 + Ox 1.1.3** (JVM 25 virtual threads)
with **Laminar 17.2.1** on Scala.js, with **zero ZIO, Kyo, or Cats Effect** dependencies anywhere.

| Concern | Library |
|---|---|
| Concurrency & lifecycles (JVM) | **Ox 1.1.3** (`supervised`, `forkDiscard`, `OxApp`, `ForkLocal`, `ox.releaseAfterScope`, `ox.sleep`, `ox.never`, `ox.par`) on JDK 25 virtual threads |
| Cross-compiled domain cores | Pure direct-style Scala 3: `A` / `Either[E, A]` + `scala.util.boundary`-backed `either { ... }` + local `Validation` & `NonEmptyChunk` (zero effect runtime on Scala.js) |
| JSON | **jsoniter-scala** 2.43.0 (wire, JSONB, browser) |
| Persistence | Direct-style **Magnum 2.0.0** (`magnum`, `magnumpg`, no `magnumzio`) over PostgreSQL JDBC + HikariCP |
| HTTP API & Server | Shared cross-compiled **Tapir 1.14.3** (`StorefrontEndpoints`, `BackofficeEndpoints`), **`tapir-netty-server-sync`** (virtual threads), `tapir-openapi-docs` + `openapi-circe`, `CORSInterceptor`, `RequestInterceptor` rate limiting & body-size guard |
| HTTP Client | Shared **`tapir-sttp-client4`**: `sttp-client4` `DefaultSyncBackend` on JVM; `window.fetch` + `XMLHttpRequest` (`Future`) in browser |
| UI rendering & state | **Laminar 17.2.1** (Airstream signals) + `ui/kit` (`UiScope`, synchronous `VarRef`, `Future`-tracking `UiRuntime`, `Loaders` — **323 lines**) |
| Async browser boundary | `StorefrontClient` / `BackofficeClient` (`Future`-based traits in `ui/files/src/main/scala-js` with `fromSync` wrapping the in-memory showcase for the static demo) |
| Styling & i18n | Plain CSS strings; pure-Scala Fluent parser (`AppI18n`) |
| Tests | **MUnit 1.3.6** (`modules/testkit` `OxSpec` + `ManualClock`), Testcontainers (PostgreSQL 17), Scala.js UI tests on Node + jsdom (`ui/testkit` `Dom`) |
| Mains | `ox.OxApp` (server) / `UiScope` + `Future` (browser entrypoints) |

## What was achieved

- **Zero monadic effect runtime anywhere:** `323 files changed (+18,330 / -20,510 LOC)` — net **−2,180 lines** vs ZIO + Tapir.
- **Complete & compiling:** `./mill verifyDeps` (109 main modules), `./mill __.compile` (7,579/7,579 targets), and all six
  `fullLinkJS` bundles link cleanly. All JVM domain, platform, `02-o-db` PostgreSQL contract, showcase facade,
  `ui.http-client.jvm`, and live Tapir Netty Sync HTTP E2E suites pass. *(Scala.js jsdom UI tests compile cleanly;
  not executed locally where Node/jsdom was absent.)*
- **Strongest quote throughput, fastest UI compile, and smallest browser bundles** (details in [benchmarks.md](benchmarks.md)):
  - **Quotes (`POST /builder/preset-quote`):** **86.0 k req/s** (p99 1.23 ms) — **fastest of all four stacks** (+15 % vs ZIO and Kyo, +63 % vs `cats`).
  - **Catalog (64 KB JSON):** **48.3 k req/s** (p99 2.25 ms) — **1.85× Kyo** and **3.3× `cats`**, within 8 % of ZIO.
  - **`/healthz`:** **96.4 k req/s** (p99 **0.61 ms**).
  - **16 MiB uploads:** **206 MiB/s** (0.078 s best, 0.079 s median) — tied with ZIO, **2.45× Kyo**.
  - **OpenAPI:** **0.29 MB** (135 operations, 1,016 schemas).
  - **Browser bundles (`fullLinkJS`, WITH shared Tapir + sttp4 client):** **14.09 MB raw / 3.51 MB gzip / 2.65 MB brotli**
    across all six bundles — **smallest of all stacks with shared Tapir**, beating both ZIO (3.65 MB gz, without Tapir)
    and `cats` + Tapir (3.73 MB gz), and **−52 % gz vs Kyo**. `demo` is **0.72 MB gz** and `demo-calculator` is **0.41 MB gz**
    (smallest across all four stacks). `fastLinkJS` `demo`: **18.22 / 1.91 MB**.
  - **Clean UI compile (`ui/` + `apps/web/`):** **13.2 s** — **3.3× faster than ZIO** (43.7 s) and **17.5× faster than Kyo** (231 s).

## Benefits

- **Plain direct-style Scala 3 everywhere on the backend:** no `IO`/`ZIO`/`EitherT` wrappers in domain cores, real JVM
  stack traces, standard debuggers/profilers, and direct calls to blocking JVM libraries (Magnum/JDBC, HikariCP, Jakarta
  Mail, GCS SDK, PDFBox, `ProcessBuilder`).
- **Zero effect runtime in Scala.js:** because domain cores are plain Scala 3 (`A` / `Either[E, A]`), browser bundles
  don't link ZIO, cats-effect, or Kyo at all — cutting clean UI compile to **13.2 s** and shrinking `demo` to **0.72 MB gzip**.
- **Shared Tapir contract + jsoniter-scala speed:** gets `cats`'s single-source-of-truth Tapir endpoints/OpenAPI (0.29 MB)
  *and* ZIO's jsoniter-scala throughput (48.3 k/s catalog, 86.0 k/s quote) in one stack.
- **Compact `ui/kit` bridge:** synchronous `VarRef`, `UiScope`, `UiRuntime`, and `Loaders` total **323 lines**; UI
  state mutations are plain synchronous calls instead of `for`-comprehensions.

## Costs and risks

- **JVM-only concurrency (`Ox`) creates a JVM vs JS async split:** Ox requires JDK 21+ virtual threads and cannot run on
  Scala.js. The backend facades (`StorefrontFacade`, `BackofficeFacade`) stay synchronous direct-style while Scala.js UI
  code talks through `Future`-based `StorefrontClient` / `BackofficeClient` (with a thin `fromSync` adapter for the static
  demo).
- **No cooperative cancellation of JS `Future`s:** `Loaders` uses `UiScope.isClosed` guards to discard stale results
  rather than cancelling in-flight promises (though `XMLHttpRequest` uploads remain abortable).
- **Higher server RSS & fat jar than ZIO:** idle RSS **544–560 MB** (vs 345–375 MB on ZIO/cats), post-load RSS
  **1,778 MB** (vs 1,250 MB on ZIO), and **151.2 MB** assembly jar (191 jars, pulling Netty + Tapir + circe for OpenAPI +
  Logback).
- **Requires JDK 21+ (JDK 25 pinned)** for virtual threads and JEP 491 unpinning.
- **`scala.util.boundary.Break` + `NonFatal` footgun:** see [Ox findings #1](findings/ox-ecosystem-findings.md).

## Differences visible from outside

- **JSON wire format:** identical to `zio` (jsoniter-scala: all-object enums as strings like `"CZK"`, `None` fields
  omitted, empty collections written).
- **OpenAPI:** **0.29 MB**, 135 operations, 1,016 component schemas.
- **Footer copy:** demo footer references Laminar + direct-style Scala 3 / Ox (EN & CS).

## Keeping this stack alive

`ox` is based on `zio` + `refactor/rest-api-tapir` (`99665794`). To refresh it, merge `develop` (or `zio`) into `ox` and
port new commits following the branch's `AGENTS.md`. Re-run [benchmarks.md](benchmarks.md) after changes touching hot
paths or UI dependencies.
