# cats-effect + Laminar Stack (`cats`)

| | |
|---|---|
| **Branch** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) @ `c7da609e`, based on `develop` @ `75d16fd9` |
| **Status** | Alternative: **complete, zero Kyo, all tests green** |
| **Stacked PRs** | [#314](https://github.com/david-lebl/product-builder/pull/314) (backend Kyo → cats-effect) → [#319](https://github.com/david-lebl/product-builder/pull/319) (UI → Laminar + cats-effect, removing Kyo) → [#321](https://github.com/david-lebl/product-builder/pull/321) (shared cross-compiled Tapir endpoints for server, OpenAPI & client) |
| **Changelogs** (on branch) | `docs/changelog/2026-12-11-backend-to-cats-effect.md`, `2026-12-12-laminar-ui-on-cats-effect.md`, `2026-12-12-shared-tapir-api.md` |
| **Library findings** | [findings/typelevel-ecosystem-findings.md](findings/typelevel-ecosystem-findings.md) (22 entries) · [findings/laminar-ecosystem-findings.md](findings/laminar-ecosystem-findings.md) (9 entries) |

## Stack

The entire platform — all 9 bounded contexts, both BFFs, PostgreSQL adapters, HTTP server/clients, 6 web bundles and
Design Studio — runs on **cats-effect 3 + Tapir + Laminar 17**, with **zero Kyo dependencies or imports** anywhere in
the repository. Domain logic, BFF contracts (`01-c-api`), `./mill verifyDeps` rules, URLs, CSS look and EN/CS copy
match `develop`.

| Concern | Kyo (`develop`) | `cats` (cats-effect + Laminar) |
|---|---|---|
| Effects | `A < (Async & Abort[E])`, `AtomicRef`, `Scope` | cats-effect 3.7.1 `IO[A]` / `EitherT[IO, E, A]`, `Ref`, `Deferred`, `Resource`, `fs2` 3.15.0 |
| Validation | own `Validation` / `NonEmptyChunk` | unchanged (stack-neutral) |
| JSON | `kyo-schema` | circe 0.14.17 (`ConfiguredCodec`, Kyo-compatible wire format); Tapir `Schema`s on JVM only (erased `Schema.any` stub on JS) |
| Persistence | `kyo-sql` native driver | Doobie 1.0.0-RC12 over JDBC + HikariCP |
| HTTP & API contract | `kyo-http` (server + JVM client); hand-written JS `fetch` | **Shared cross-compiled Tapir 1.14.2 endpoints** (`01-i-http-api`) → http4s Ember 0.23.39 server, OpenAPI + Swagger UI, and `tapir-sttp-client4` + sttp4 4.1.3 clients (Ember JVM / `FetchCatsBackend` JS); XHR for upload progress |
| Config | Kyo `System.Parser` | ciris 3.15.2 `ConfigDecoder`s under the same `EnvReader` |
| UI rendering & state | `kyo-ui` (`SignalRef`, HTML morph) | **Laminar 17.2.1** (Airstream signals) + `ui/kit` (`Ref`, `Run` with `IO.syncStep`, `Loaders` on `Resource`, `Dsl`) |
| Styling & i18n | Typed `kyo.Style`, `kyo-i18n` | Plain CSS strings (identical output); pure-Scala Fluent parser (`AppI18n`, 84 lines) |
| UI module layout | Cross-compiled `ui.<lib>.jvm` / `.js` | Scala.js-only `UiJsModule` + cross-compiled `ui/ports` & `ui/http-client` |
| Tests | `kyo-test`, `kyo-pod`, JVM UI tests | **munit 1.3.6** (`modules/testkit` `CESpec`, cross-compiled JVM + JS), `cats-effect-testkit` `TestControl`, Testcontainers 2.0.3, Node 22+/24 + jsdom 26 |
| Mains | `KyoApp` | `IOApp` / `IOApp.Simple` (`bootResource.useForever`) |

## What was achieved

- **Zero Kyo, all green:** `./mill verifyDeps` (105 main modules), `scalafmt`, `./mill __.compile`, and `./mill __.test`
  (**497 tests across 66 suites, 0 failures** — Testcontainers PostgreSQL suites, live HTTP E2E, `TapirCallerSpec`, and
  101 Scala.js jsdom UI tests) all pass. Both `storefront` and `backoffice` `fullLinkJS` bundles booted in jsdom against
  a live `MemoryMain` over real HTTP (`FetchCatsBackend` → `SttpClientInterpreter` → http4s Ember) with zero errors and
  zero missing translation keys (not yet manually clicked through in a real browser).
- **Single cross-compiled HTTP contract (#321):** all 56 Storefront and 77 Backoffice Tapir endpoints live once in
  `01-i-http-api` (`StorefrontEndpoints`, `BackofficeEndpoints`), driving:
  - thin server routes (`StorefrontRoutes` 773 → 209 lines, `BackofficeRoutes` 934 → 252 lines);
  - complete OpenAPI spec (**0.28 MB**, 957 component schemas, **all 137 operations** including file-download routes);
  - JVM and Scala.js HTTP clients (`TapirCaller` via `tapir-sttp-client4`), removing hand-written paths, methods,
    headers and status parsing from `ui/http-client`.
  - Platform-split `ApiSchemas` keeps all 270+ OpenAPI `Schema.derived` givens on `scala-jvm` while `scala-js` uses a
    single `Schema.any[A]` stub so OpenAPI metadata never enters browser bundles.
- **Smallest bundles & fastest uploads** (details in [benchmarks.md](benchmarks.md)):
  - **16 MiB uploads:** **220 MiB/s** (fastest of all three stacks; 2.6× Kyo).
  - **Idle memory:** **365–375 MB** (on par with `zio`, vs ~1 000 MB on Kyo); **1 610 MB** right after load.
  - **Browser bundles (`fullLinkJS`):**
    - Before shared Tapir (#319): **13.5 MB raw / 3.44 MB gzip / 2.61 MB brotli** across all six bundles
      (**−66 % / −53 % / −47 % vs Kyo**; all six links in **57 s**).
    - With shared Tapir + sttp4 (#321, tip of `cats`): **3.73 MB gzip** (−49 % vs Kyo; ~+70 KB gzip per HTTP bundle;
      demo bundles shrank slightly to 0.77 / 0.45 MB gzip on Scala.js 1.23.0).
  - **Server JSON throughput (current weak spot):** `/healthz` **96.8 k req/s**, quotes **52.7 k req/s**, 71 KB catalog
    **14.7 k req/s** (56 % of Kyo, 28 % of `zio`). JFR profiling puts ~70 % of catalog CPU in circe tree allocation +
    string printing ([Typelevel #16](findings/typelevel-ecosystem-findings.md)).
- **Guards against nested effects:** `discarded non-Unit value` is a compile error across backend and UI modules;
  `onClick.run` / `runWith` / `Run.fork` / `Run.handle` reject nested `IO[IO[…]]` at compile time (`NotGiven[A <:< IO[?]]`);
  `CESpec` fails any test body that returns an unrun `IO`, `EitherT` or `Resource`. These guards caught and fixed three
  real backoffice handlers whose post-save UI cleanup had silently never run.
- **Wire format compatibility:** circe is configured to match Kyo's JSON format (`{"Case":{}}` enums, `BigDecimal`
  strings), so stored JSONB documents and Design Studio documents decode without migration.

## Benefits

- **Mainstream, rock-solid ecosystem** (cats-effect 3, http4s, Doobie, Tapir, fs2, Laminar 17) with broad community and
  long-term stability.
- **Single source of truth for HTTP**: one cross-compiled Tapir endpoint definition drives server routes, full OpenAPI
  (137/137 routes) and JVM/JS clients — impossible for client URLs, methods or headers to drift from the server.
- **Clean resource management**: `Resource[IO, A]` unifies server lifecycles, page lifetimes (`StorefrontBoot.run`,
  `BackofficeBoot.run`), `Loaders` scopes and test fixtures (`CESpec.scoped`).
- **Tiny browser bundles & fast uploads**: 3.44–3.73 MB gzip across all six bundles and 220 MiB/s uploads.
- **JDK 25 is optional** once Kyo is gone.

## Costs and risks

- **JSON throughput with circe**: 14.7 k req/s on the catalog (vs 52.6 k on `zio` and 26.1 k on Kyo). Moving hot HTTP
  JSON codecs to `tapir-jsoniter-scala` (as `zio` did) is the straightforward fix.
- **`EitherT` ceremony**: `.liftE`, `EitherT.liftF` and `.value` add syntax and allocation overhead compared to ZIO's
  built-in error channel or Kyo's `Abort[E]` (`cats-mtl` `Raise` was evaluated and rejected —
  [Typelevel #14](findings/typelevel-ecosystem-findings.md)).
- **Largest server assembly jar**: **145.6 MB** (177 jars: http4s, Tapir, Doobie, circe, fs2, cats-effect).
- **Ember upload defaults need care**: chunked vs sized client bodies, draining unread bodies before early 4xx refusals,
  and idle/request timeouts ([Typelevel #3, #4, #10](findings/typelevel-ecosystem-findings.md)).
- **Shared Tapir trade-offs**: requires Scala.js 1.23.0 (for `tapir-core_sjs1_3:1.14.2`) and adds ~+70 KB gzip per HTTP
  browser bundle; 272 JVM OpenAPI `Schema` givens sit beside circe codecs (with recursive schemas marked `Schema.anyObject`).
- **Node 22+ and Docker test prerequisites**, untyped CSS strings, and slower full test suite (30 s vs 22 s on Kyo).

## Differences visible from outside

- **Over-limit `Expect: 100-continue` uploads** return `413` (Kyo: `417`), matching `zio`.
- **Malformed request bodies** return Tapir's plain-text `400` (Kyo: `{"status","error"}`).
- **Absent `Option` fields** are written as `null` (kyo-schema omits them; both decode on every side).
- **OpenAPI**: all 137 operations documented; the 6 recursive rule predicates and recursive error lists render as plain
  objects.
- **In-memory demo event timing**: against the in-memory showcase, a click's `IO` can finish synchronously inside the
  event (`IO.syncStep`); over HTTP it forks asynchronously as before.

## Keeping this stack alive

`cats` is a snapshot based on `develop` @ `75d16fd9`. To refresh it, merge `develop` into `cats` and port new commits
following the branch's `CLAUDE.md` (*cats-effect*, *Shared Tapir endpoints*, *Laminar UI on cats-effect*). Watch for
the two mechanical porting traps: Kyo `map` flattens effects whereas cats-effect `map` nests them, and Kyo
`AtomicRef.modify` returns `(result, state)` whereas cats-effect `Ref.modify` expects `(state, result)`. Re-run
[benchmarks.md](benchmarks.md) after changes touching hot paths or dependencies.
