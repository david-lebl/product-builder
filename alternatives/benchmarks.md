# Stack Benchmarks & Comparison

Comparison across the four complete full-stack Scala 3 stacks, the full-stack **TypeScript** alternative and the
wire-compatible **Rust** backend alternative in [README.md](README.md): **Kyo** (`develop`), **ZIO + Laminar** (`zio`),
**cats-effect + Laminar** (`cats`), **Ox + Tapir + Laminar** (`ox`), **TypeScript** (`typescript`, mostly in
[section 7](#7-typescript-stack-measured-next-to-zio)), and **Rust (backend)** (`rust/`, unchanged Scala.js frontend), plus an attribution
breakdown using the archived `laminar-ui` (Laminar + Kyo) snapshot to separate UI-library savings from effect-runtime
savings.

| Label | Branch / PRs | Stack |
|---|---|---|
| **Kyo** | `develop` (`kyo-backend` @ `6024fb4a` / `kyo-ui` @ `964c4376`) | Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-ui`, `kyo-i18n`, `kyo-test`) |
| **ZIO + Laminar** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) (PRs [#306](https://github.com/david-lebl/product-builder/pull/306) → [#307](https://github.com/david-lebl/product-builder/pull/307) → [#322](https://github.com/david-lebl/product-builder/pull/322)) | ZIO 2, `zio-http`, Magnum, jsoniter-scala, ZIO Test, Laminar 17 |
| **cats-effect + Laminar** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) (PRs [#314](https://github.com/david-lebl/product-builder/pull/314) → [#319](https://github.com/david-lebl/product-builder/pull/319) → [#321](https://github.com/david-lebl/product-builder/pull/321)) | cats-effect 3, http4s Ember, shared Tapir + sttp4, Doobie, circe, fs2, munit, Laminar 17 |
| **Ox + Tapir + Laminar** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) (PR [#333](https://github.com/david-lebl/product-builder/pull/333)) | Ox 1.1.3 (JDK 25 Loom), Tapir Netty Sync + shared sttp4, direct Magnum, jsoniter-scala, munit, Laminar 17 + `Future` |
| **Rust (backend)** | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) (PR [#341](https://github.com/david-lebl/product-builder/pull/341), [rust.md](rust.md)) | Rust 1.100 (ed. 2024), tokio 1.55, axum 0.8, sqlx 0.8, serde, lettre — **backend only** (PDF stubbed; unchanged Scala.js frontend) |
| **Scala Native (`cats-native`)** | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) (PRs [#362](https://github.com/david-lebl/product-builder/pull/362) → [#365](https://github.com/david-lebl/product-builder/pull/365), [scala-native-cats.md](scala-native-cats.md)) | Scala 3.9.0, Scala Native 0.5.14 (`ReleaseFast`), cats-effect 3.7.1, http4s Ember, Tapir, Skunk 2.0, fs2-io SMTP & GCS REST — **backend on Native** (PDF stubbed; unchanged Scala.js frontend) |
| **Scala Native (`kyo-native`)** | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) (PRs [#367](https://github.com/david-lebl/product-builder/pull/367) → [#368](https://github.com/david-lebl/product-builder/pull/368) → [#370](https://github.com/david-lebl/product-builder/pull/370), [scala-native-kyo.md](scala-native-kyo.md)) | Scala 3.9.0, Scala Native 0.5.14 (`ReleaseFast`), Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql-postgres`, `kyo-schema`, `kyo-ui` native tests) — **backend & UI tests on Native** (PDF/GCS/SMTP stubbed; unchanged Scala.js frontend) |
| **TypeScript** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) (PR [#339](https://github.com/david-lebl/product-builder/pull/339)) | Node 24, TypeScript 7, Fastify 5, Zod 4, postgres.js, SolidJS 1.9, Vite 8, Vitest 5 |

---

## 1. Server throughput and latency

Measured 2026-12-22 in one side-by-side session on the same machine (all five servers built from fresh checkouts,
alternated across 3 rounds per endpoint). In-memory dev server (`MemoryMain` / `mp-server dev-memory`), 32 HTTP/1.1
keep-alive users via Gatling 3.16 (`scripts/backend-bench`), 8 s warm-up + 20 s measured, 0 KO on all endpoints.
Values are the **median of 3 rounds: requests/s (p99 latency)**; higher throughput and lower latency are better.

| Endpoint | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`)\* | Rust (backend) |
|---|---|---|---|---|---|
| `GET /healthz` | 153.2 k (0.41 ms) | 160.5 k (0.64 ms) | 128.0 k (1.34 ms) | 93.1 k (0.73 ms) | **186.3 k (0.29 ms)** |
| `GET /api/v1/storefront/catalog` (~64–71 KB JSON) | 31.1 k (3.10 ms), 66 KB | 68.5 k (1.80 ms), 64 KB | 13.6 k (6.74 ms), 71 KB | 34.2 k (3.10 ms), 64 KB | **79.0 k (1.32 ms)**, 64 KB |
| `POST /api/v1/storefront/builder/preset-quote` | 87.9 k (0.84 ms) | 101.8 k (1.26 ms) | 55.1 k (1.95 ms) | 69.9 k (2.21 ms) | **123.1 k (0.72 ms)** |
| 16 MiB upload over HTTP (best of 5) | 0.184 s (87 MiB/s) | 0.082 s (194 MiB/s) | 0.078 s (206 MiB/s) | 0.083 s (194 MiB/s) | **0.052 s (310 MiB/s)** |

**Server CPU time per request** (median µs of process CPU per request across the same 3 rounds):

| Endpoint | Kyo (`develop`) | ZIO (`zio`) | cats (`cats`) | Ox (`ox`)\* | Rust |
|---|---:|---:|---:|---:|---:|
| `GET /healthz` | **13.3 µs** | 29.6 µs | 53.7 µs | 73.4 µs | 15.7 µs |
| `GET /api/v1/storefront/catalog` | 297.2 µs | 115.7 µs | 722.7 µs | 255.3 µs | **101.1 µs** |
| `POST /api/v1/storefront/builder/preset-quote` | 69.5 µs | 69.2 µs | 159.4 µs | 106.6 µs | **59.1 µs** |

*\*In the 2026-12-22 run, `ox`'s dev launcher ran with SLF4J `DEBUG` logging active on `NettySyncServerOptions` and
wrote 3.1 GB to `ox-server.log` over the 3-round session. In its earlier standalone 2026-12-19 Gatling run without
that log contention, `ox` reached 96.4 k `/healthz`, 48.3 k `catalog`, and 86.0 k `preset-quote`.*

- **Why Rust jumped ahead on `catalog` and `preset-quote`:** the initial Rust build deep-cloned `ProductCatalog` and
  `Pricelist` under a `Mutex` on every request and trailed ZIO. Switching read-heavy ports to return `Arc<T>` eliminated
  lock contention and lifted Rust to #1 on every endpoint ([Rust findings #3](findings/rust-ecosystem-findings.md)).
- **Where `cats`'s catalog time goes** (JFR, 15 s of catalog load): ~70 % of CPU samples are in **circe** building the
  `Json` tree (`ConfiguredEncoder`, `JsonObject`) and printing it to a `String`, which http4s then UTF-8 encodes again
  (8 %). cats-effect, fs2 and http4s together account for only a few percent. The 71 KB response also carries 259
  `null`s for absent `Option`s ([Typelevel findings #16](findings/typelevel-ecosystem-findings.md)).

## 2. Startup, memory and server artifacts

Measured in the same 2026-12-22 session (startup & RSS over 3 alternating runs; cold backend production build timed
once per fresh checkout). JVM RSS is measured with default GC flags (heap sizing, not a leak test).

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) | Rust (backend) |
|---|---|---|---|---|---|
| Dev server start → first `/healthz` 200 (median, 3 runs) | 1.79 s (1.73–1.98 s) | 2.55 s (2.34–2.66 s) | 2.10 s (1.94–2.64 s) | 2.68 s (2.44–3.40 s) | **0.03 s** (0.03–0.06 s) |
| RSS 3 s after start (median) | 951 MB | 358 MB | 365 MB | 547 MB | **16 MB** |
| RSS right after load runs | 734 MB | 358 MB | 998 MB | 850 MB | **19 MB** |
| Cold prod backend build (`prod.assembly` / `cargo --release`) | 37.3 s | **25.9 s** | 54.5 s | 60.3 s | 41.1 s |
| Cold full compile (`./mill -k __.compile`)\* | 111 s | **99 s** | 104 s | — | — (backend only) |
| Full test run (`./mill -k __.test` / `cargo test --workspace`) | **22 s** | 30 s | 30 s | — (Node absent locally) | — (593 backend + Postgres cases) |
| Total test cases (UI subset) | 487 (96 UI) | 495 (96 UI) | 497 (101 UI + 5 `TapirCallerSpec`) | ~495 (96 UI) | 593 (backend only; +7 Scala E2E) |
| Prod artifact size (`out.jar` / `mp-server` binary) | 124.9 MB (127 jars) | 117.2 MB (145 jars) | 145.5 MB (177 jars) | 151.3 MB (191 jars) | **34.3 MB** native binary (no JRE) |
| `/openapi.json` size & operations | 32.8 MB (inlined, 137 ops) | 0.42 MB (600 schemas, 133 ops) | **0.28 MB** (957 schemas, 137 ops) | 0.29 MB (1 016 schemas, 135 ops) | 0.88 MB (static Scala snapshot) |

*\*Cold full-project compile was measured on the earlier backend snapshots (still compiling `ui/*` twice for JVM + JS);
Scala.js-only UI builds on Laminar cut UI compile time by ~81 % (see section 4).*

## 3. Browser bundles (`fullLinkJS` and `fastLinkJS`)

*(Full-stack alternatives only — the Rust alternative is backend-only and serves the unchanged Scala.js HTTP
bundles from `zio`.)*

Decimal MB (`bytes / 1_000_000`) of `out/apps/web/<bundle>/fullLinkJS.dest/main.js`, formatted as
**raw / gzip -9 / brotli -q 11**.

For `cats`, both the hand-rolled HTTP client ([#319](https://github.com/david-lebl/product-builder/pull/319)) and the
shared cross-compiled Tapir + sttp4 client ([#321](https://github.com/david-lebl/product-builder/pull/321), tip of
`cats`) are shown so the ~+70 KB/bundle cost of sharing Tapir endpoints is explicit.

| Bundle | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats + Laminar (#319) | cats + Tapir (`cats`, #321 gz) | Ox + Tapir (`ox`) | `ox` vs Kyo (raw / gz / br) | TypeScript (`typescript`) |
|---|---|---|---|---|---|---|---|
| `demo` (in-memory) | 8.52 / 1.64 / 1.13 | 3.35 / 0.84 / 0.63 | 3.14 / 0.81 / 0.61 | 0.77 | **2.78 / 0.72 / 0.54** | −67 % / −56 % / −52 % | **1.47 / 0.38 / 0.29** |
| `demo-calculator` | 3.67 / 0.84 / 0.62 | 1.94 / 0.51 / 0.39 | 1.78 / 0.48 / 0.36 | 0.45 | **1.52 / 0.41 / 0.31** | −59 % / −51 % / −50 % | **0.91 / 0.23 / 0.18** |
| `storefront` (HTTP) | 8.19 / 1.36 / 0.88 | 2.53 / 0.61 / 0.46 | 2.35 / **0.58** / **0.44** | 0.65 | 2.54 / 0.62 / 0.46 | −69 % / −54 % / −48 % | **0.73 / 0.21 / 0.17** |
| `backoffice` (HTTP) | 9.23 / 1.49 / 0.96 | 2.86 / 0.70 / 0.53 | 2.58 / **0.63** / **0.47** | 0.67 | 2.72 / 0.66 / 0.50 | −71 % / −56 % / −48 % | **0.71 / 0.20 / 0.17** |
| `calculator` (HTTP) | 5.36 / 0.95 / 0.63 | 1.82 / 0.46 / 0.35 | 1.70 / **0.43** / **0.33** | 0.54 | 2.17 / 0.53 / 0.39 | −60 % / −44 % / −38 % | **0.49 / 0.15 / 0.12** |
| `studio` | 5.25 / 1.01 / 0.71 | 2.10 / 0.54 / 0.42 | 1.97 / **0.51** / **0.39** | 0.61 | 2.37 / 0.58 / 0.44 | −55 % / −43 % / −38 % | **0.55 / 0.17 / 0.14** |
| **All six** | **40.2 / 7.29 / 4.94** | **14.60 / 3.65 / 2.77** | **13.5 / 3.44 / 2.61** | **3.73** | **14.09 / 3.51 / 2.65** | **−65 % / −52 % / −46 %** | **4.85 / 1.33 / 1.08** |

- `typescript` bundles are Vite/Rolldown production builds (one classic script per app) of `out/site*/**/main.js`. Bold in the
  older columns marks the smallest Scala bundle.
- `fastLinkJS` (dev) `demo`: Kyo **50.4 / 4.68 MB** (raw / gzip) → ZIO + Laminar **20.8 / 2.20 MB** → Ox + Laminar **18.22 / 1.91 MB** (−64 % / −59 %).
- On `cats` #321, the demo bundles shrank slightly (0.81 → 0.77 MB, 0.48 → 0.45 MB) thanks to the Scala.js 1.22 → 1.23
  upgrade, while the four HTTP bundles grew by ~+40…+110 KB gzip each (+0.29 MB total) for `tapir-sttp-client4` + sttp4.

### Attribution: UI layer vs effect/serialization runtime

Using the archived [`laminar-ui`](archive/laminar-on-kyo.md) snapshot (Laminar 17 over the **Kyo backend**) as a
midpoint shows how much of the browser-bundle difference comes from the UI library (`kyo-ui` vs Laminar) vs the
effect and serialization runtime linked into Scala.js (`kyo-core` / `kyo-schema` / `Frame` literals vs ZIO / cats-effect):

| Configuration | All 6 `fullLinkJS` (raw / gz / br) | `storefront` HTTP (gz) | `demo` (gz) | Breakdown |
|---|---:|---:|---:|---|
| Kyo backend + Kyo UI (`develop`) | 40.2 / 7.29 / 4.94 MB | 1.36 MB | 1.64 MB | Baseline |
| Kyo backend + Laminar ([archived](archive/laminar-on-kyo.md)) | 30.6 / 5.70 / 3.88 MB | 1.09 MB | 1.28 MB | **−22 % gz**: Laminar instead of `kyo-ui` + `kyo-i18n` |
| ZIO + Laminar (`zio`) | 14.6 / 3.65 / 2.77 MB | 0.61 MB | 0.84 MB | **−50 % gz total**: ZIO + jsoniter + Laminar |
| cats-effect + Laminar (#319) | **13.5 / 3.44 / 2.61 MB** | **0.58 MB** | **0.81 MB** | **−53 % gz total**: cats-effect + circe + Laminar |
| cats-effect + Laminar + Tapir (`cats`) | — / 3.73 / — MB | 0.65 MB | 0.77 MB | **−49 % gz total**: +shared Tapir/sttp4 client |
| Ox + Laminar + Tapir (`ox`) | 14.09 / 3.51 / 2.65 MB | 0.62 MB | **0.72 MB** | **−52 % gz total**: zero effect runtime in JS + shared Tapir/sttp4 |

Roughly **22 percentage points** of the gzip difference comes from the UI layer (`kyo-ui` vs Laminar), and another
**28–31 percentage points** comes from the effect runtime, JSON codecs and `Frame` literals linked into Scala.js.

## 4. UI build, link, test times and code size

Wall-clock seconds with a warm Mill daemon (everything outside `ui/` and `apps/web/` cached).

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) | Archived: Laminar + Kyo |
|---|---|---|---|---|---|
| Clean UI compile (`clean ui; clean apps.web; __.compile`) | 104–278 s (median 231 s; compiles JVM + JS) | 43.7 s (−81 %) | — | **13.2 s** (−94 %) | 60–64 s |
| `fullLinkJS` (all 6 bundles, one per invocation) | 150.7 s | 60.4 s (−60 %) | **57 s** (#319, −62 %) | 62.1 s (−59 %) | 114.9 s |
| UI tests cold (6 suites after clean compile) | 87.5 / 119.6 s | 51.0 s (`storefront` 30.4 s; others 20.6 s) | — | — | **22.3 / 20.7 s** |
| UI tests warm (6 suites, one per invocation) | **8.3 s** | 8.9 s | — | — | 9.5 s |
| UI test cases | 96 (JVM) | 96 (Node + jsdom) | 101 (Node + jsdom) | 96 (Node + jsdom) | 101 (Node + jsdom) |
| `ui/**/src/main` Scala lines (files) | 34,588 (108) | 35,593 (112) | 35,109 (114)\* | 37,943 (129)\*\* | 35,356 (114) |
| `ui/**/src/test` Scala lines (files) | 4,433 (14) | 4,375 (14) | 4,781 (16)\* | 4,333 (14) | 4,552 (15) |
| Reactive + task bridge in `ui/kit` | not needed | 308 lines (`VarRef`, `UiRuntime`, `Loaders`) | 277 lines (`Ref`, `Run`, `Loaders`) + 271 (`Dsl`) | 323 lines (`UiScope`, `VarRef`, `UiRuntime`, `Loaders`) | 585 lines |
| Extra test toolchain | none | Node 24+, `npm ci` (jsdom 26) | Node 22+, `npm ci` (jsdom 26) | Node 22+, `npm ci` (jsdom 26) | Node 22+, `npm ci` |

*\*`cats` #319 (before shared Tapir client) was 35,433 main lines (114 files) and 4,637 test lines (15 files); #321
trimmed `ui/http-client` by ~320 lines and added `TapirCallerSpec` (+148 lines). \*\*`ox` includes `StorefrontClient`
and `BackofficeClient` async `Future` facades + `fromSync` adapters in `ui/files/src/main/scala-js` and split JVM/JS
`ui/http-client` files.*

*(Backend code size comparison: Scala backend is **36,688 main / 13,642 test** lines across 173 / 58 files, including
~1,825 main lines for the PDF pipeline; the Rust backend in `rust/` is **52,100 main / 33,664 test** lines across
23 crates with the PDF pipeline stubbed.)*

## 5. Qualitative comparison

| Dimension | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) | Rust (backend) |
|---|---|---|---|---|---|
| Scope | Full stack | Full stack | Full stack | Full stack | **Backend only** (reuses Scala.js FE; PDF stubbed) |
| Effect / concurrency model | Algebraic effects (`A < (Async & Abort[E])`) | Typed-error `ZIO[R, E, A]` | `IO[A]` + `EitherT[IO, E, A]` + `Resource` | Direct-style Scala 3 + JDK 25 virtual threads | `async`/`await` (`tokio`) + `Result<A, E>` |
| Shared HTTP contract | `01-i-http-api` DTOs; hand-written JS `fetch` | `01-i-http-api` DTOs; hand-written JS `fetch` | **Single Tapir definition** (server, OpenAPI, JVM/JS client) | **Single Tapir definition** (server, OpenAPI, JVM/JS client) | Golden fixtures + HTTP replay against Scala contract; static OpenAPI |
| Module layering guard | `./mill verifyDeps` | `./mill verifyDeps` | `./mill verifyDeps` | `./mill verifyDeps` | **Cargo workspace crate DAG** (compile-time) |
| Browser demo (`apps/web/demo`) | Shared Scala domain cores | Shared Scala domain cores | Shared Scala domain cores | Shared Scala domain cores (zero effect runtime in JS) | Still needs Scala domain cores (or future WASM) |
| DOM updates & UI tests | Region morphing; JVM HTML render (misses JS bugs) | Laminar signals; Node + jsdom | Laminar signals; Node + jsdom | Laminar signals; Node + jsdom | N/A (Scala.js UI unchanged) |
| Ecosystem maturity | 1.0.0-RC7 (pre-1.0) | 2.x / 17.x (mature) | 3.x / 1.x / 17.x (mature) | 1.1.x / 1.14.x / 17.x (JDK 21+) | Stable Rust / tokio / axum / sqlx (mature; weak prepress PDF) |

## 6. Key takeaways

- **Rust (backend)** wins **every server metric** of the 5-way session: highest throughput on `/healthz` (**186.3 k/s**, p99 0.29 ms),
  `catalog` (**79.0 k/s**, p99 1.32 ms), `preset-quote` (**123.1 k/s**, p99 0.72 ms), and 16 MiB uploads
  (**310 MiB/s**); **60×–90× faster startup** (**0.03 s**); **22× less idle RSS** (**16 MB**, **19 MB** post-load);
  and a **34.3 MB** native binary with no JRE. Tradeoffs: **backend only** (keeping the Scala.js frontend + in-browser
  demo means maintaining two languages), prepress PDFBox pipeline is stubbed, `/openapi.json` is a static snapshot,
  and backend code volume is ~1.5× Scala's.
- **ZIO + Laminar (`zio`)** is the strongest **full-stack JVM** runtime in the 5-way Gatling session: #2 overall behind
  Rust on every HTTP endpoint (**160.5 k/s** `/healthz`, **68.5 k/s** catalog, **101.8 k/s** quote), lowest JVM RSS
  (**358 MB** idle and post-load), fastest cold prod backend build (**25.9 s**), and smallest JVM fat jar
  (**117.2 MB**).
- **Ox + Tapir + Laminar (`ox`)** wins on **clean UI compile time** (**13.2 s**, 3.3× faster than ZIO, 17.5× faster
  than Kyo), **smallest `demo` / `demo-calculator` bundles** (**0.72 / 0.41 MB gz**), and **smallest all-six bundle
  total with shared Tapir** (**3.51 MB gz**) in plain direct-style Scala 3 — combining `cats`'s shared Tapir/OpenAPI
  (0.29 MB) with jsoniter-scala speed. Tradeoffs: higher idle RSS (547 MB), largest fat jar (151.3 MB), Netty/Tapir
  SLF4J DEBUG logging must be silenced in dev/prod, and JDK 21+ is required.
- **cats-effect + Laminar (`cats`)** wins on JVM upload speed (**206 MiB/s**), OpenAPI completeness/size
  (**0.28 MB**, all 137 operations), raw bundle size before Tapir (**3.44 MB gz**), and **API contract ergonomics** via
  cross-compiled Tapir endpoints. Its main weakness — circe JSON throughput on the 65 KB catalog (**13.6 k/s**) — is a
  localized library swap (`tapir-jsoniter-scala`).
- **Kyo (`develop`)** wins on `/healthz` CPU efficiency (**13.3 µs/req**), fastest JVM cold start (**1.79 s**),
  fastest warm test suite with zero Node dependency (**22 s**), and typed CSS — at the cost of 2× larger browser
  bundles, highest idle server memory (**951 MB**), slower uploads (**87 MiB/s**), a 32.8 MB OpenAPI spec and pre-1.0
  rough edges.
- **Scala Native (`cats-native`)** keeps **100% of the Scala 3 domain cores** shared with the Scala.js frontend while
  cutting startup to **0.03 s** (61× faster than JVM `cats`, matching Rust), idle RSS to **29 MB** (12× less),
  post-load RSS to **394 MB** (4.9× less than JVM `cats` in the same session), and worst-case latency (`max`) by 6×–8×,
  with streaming uploads at **202 MiB/s** (93% of JVM). Tradeoff: sustained peak throughput on allocation-heavy
  `IO` + `circe` endpoints is 0.35×–0.52× HotSpot C2 (section 8), and PDF rendering is stubbed.
- **TypeScript (`typescript`)** has the smallest browser bundles (**1.33 MB gz** for all six) and the lowest startup time and
  memory of the full stacks, but loses clearly on CPU-bound endpoints because one Node process uses one core (section 7). PDF
  rendering is missing.

## 7. TypeScript stack, measured next to ZIO

Measured 2026-12-22 on a 12-core Apple M6 with 32 GB RAM, with the same Gatling runner and settings as section 1 (32 users,
8 s warm-up + 20 s measured, 0 KO). `zio` @ `d39aca87` was the reference in the same session, both servers running and loaded
one at a time.

**This is a separate session from sections 1 and 2.** `zio` reached 166.6 k / 76.9 k / 110.2 k req/s here, against
160.5 k / 68.5 k / 101.8 k there (4–12 % more), and its RSS after load differs much more (1 476 vs 358 MB). Within the table
the comparison holds; against the other stacks, including Rust, treat it as approximate.

| Metric | TypeScript (`typescript`) | ZIO + Laminar (`zio`) |
|---|---|---|
| `GET /healthz` | 168.3 k (0.37 ms) | 166.6 k (0.39 ms) |
| `GET /api/v1/storefront/catalog` (~65 KB JSON) | 5.8 k (10.69 ms) | **76.9 k (1.35 ms)** |
| `POST /api/v1/storefront/builder/preset-quote` | 23.0 k (2.67 ms) | **110.2 k (1.07 ms)** |
| 16 MiB upload over HTTP, in-memory blob store (best of 5) | **0.018 s (874 MiB/s)** | 0.078 s (204 MiB/s) |
| Start → first `/healthz` 200 (3 runs, alternating) | **0.25–0.48 s** | 2.35–2.44 s |
| RSS 3 s after start | **177–178 MB** | 358–374 MB |
| RSS right after load runs | **141 MB** | 1 476 MB |
| `/openapi.json` | 0.28 MB (452 schemas, 135 ops) | 0.42 MB (600 schemas, 133 ops) |

- **Node uses one core, the JVM can use all twelve.** The TypeScript server is one process, and it was at 99 % of one core during the
  `/healthz` run. That endpoint is close to free, so it keeps up; serialising the catalog takes about 0.17 ms of CPU per
  request, which caps one process at 5.8 k req/s.
- `/healthz` was cross-checked with a second, raw-socket client: 171.8 k req/s, catalog 5.8 k. `zio`'s `/healthz` result is
  almost the same, so the load generator may be the limit there.

Build and test times on the same host (no Scala reference was run for these):

| Metric | TypeScript |
|---|---|
| `pnpm typecheck` (everything, tests included; 3 runs) | 0.98–1.00 s |
| `pnpm build:web` (both sites, 7 app builds incl. the studio twice; 3 runs) | 1.9–2.2 s |
| `pnpm build:server` | 0.2 s, one 4.7 MB file (needs Node; no PDF engine) |
| Docker image, backend / web (unpacked) | 255 / 91 MB |
| `pnpm test` (all, with PostgreSQL containers; 2 runs) | 14.8 / 18.7 s |
| Test cases (UI subset) | 3224 (316); many are generated from golden files, so not comparable with the Scala counts |
| `ui` main lines (files) / test lines | 37,103 (250) / 7,620 |

```bash
# typescript checkout; the runner lives in scripts/backend-bench of the Scala branches
echo 'exec node '"$PWD"'/apps/server/dev/src/memory-main.ts' > /tmp/ts-server.sh
bench start /tmp/ts-server.sh 18091 /tmp/bench-ts /tmp/bench-ts.log   # then load / upload as below, purpose '"Original"'
pnpm build:web && gzip -9 -c out/site-prod/main.js | wc -c
```

## 8. Scala Native (`cats-native`), measured next to JVM `cats`

Measured 2026-12-25 on the same 12-core Apple Silicon / 32 GB RAM macOS host with the same Gatling 3.16 runner and
settings as section 1 (32 users, 8 s warm-up + 20 s measured, 0 KO on every run, 2 alternating rounds per endpoint).
Both servers ran the exact same Cats Effect 3.7.1 + http4s Ember 0.23.39 + Tapir 1.14.2 + circe 0.14.17 codebase
(`apps.server.memory` linked with Scala Native 0.5.14 `ReleaseFast` / Immix GC / multithreading enabled vs
`apps.server.dev.jvm` on JDK 25).

**This is a separate session from sections 1 and 2.** JVM `cats` reached 138.2 k / 18.1 k / 64.2 k req/s here
(mean of 2 rounds), vs 128.0 k / 13.6 k / 55.1 k in section 1. Within the table the comparison is apples-to-apples;
against the other stacks in sections 1–2, treat it as approximate.

| Metric | Scala Native (`cats-native`, `ReleaseFast`) | JVM `cats` (same session) | Native vs JVM |
|---|---:|---:|---:|
| `GET /healthz` (req/s, p99 / max) | 59.3 k (2.00 ms / **11.1–13.8 ms**) | **138.2 k** (1.07 ms / 88.3–124.0 ms) | 0.43× rps · **~8× lower max** |
| `GET /api/v1/storefront/catalog` (71 KB JSON) | 6.3 k (11.61 ms / 30.9–36.7 ms) | **18.1 k** (4.25 ms / 21.3–40.4 ms) | 0.35× rps |
| `POST /api/v1/storefront/builder/preset-quote` | 33.1 k (2.93 ms / **10.4–12.1 ms**) | **64.2 k** (1.33 ms / 61.2–80.9 ms) | 0.52× rps · **~6× lower max** |
| 16 MiB upload over HTTP (best / median of 5) | 0.079 s / 0.081 s (**202 MiB/s**) | 0.073 s / 0.076 s (**218 MiB/s**) | **93 % of JVM** |
| Start → first `/healthz` 200 (median of 3) | **0.03 s** (0.03–0.45 s) | 1.84 s (1.79–2.92 s) | **61× faster** |
| RSS 3 s after start (median of 3) | **29 MB** (29.4 MB) | 348 MB (338–354 MB) | **12× less RAM** |
| RSS right after load runs | **394 MB** | 1 920 MB | **4.9× less RAM** |
| Prod artifact (`apps.server.prod.native.nativeLink`) | **45.0 MB** native binary (no JRE; 35.5 MB memory) | 145.5 MB fat jar + JRE | **3.2× smaller (no JRE)** |
| `ReleaseFast` link time (`prod.native.nativeLink`) | **41.1 s** (warm compile cache) | 54.5 s (cold `prod.assembly`) | — |
| `/openapi.json` (build-time embedded) | **0.28 MB** (278 KB, identical to JVM) | **0.28 MB** (278 KB) | identical |

- **Why startup, memory, and max latency shine:** Scala Native starts in 30 ms once in OS page cache (0.45 s cold),
  idles at 29 MB RSS, and has no JIT warm-up or long stop-the-world GC spikes (`max` latency stays 10–14 ms on
  `/healthz` and `preset-quote`, vs 61–124 ms on JVM).
- **Why peak throughput trails HotSpot C2 (0.35×–0.52×):** `circe` allocates an intermediate `Json` AST tree for every
  71 KB catalog response, and `cats-effect` + `http4s` allocate heavily per request. HotSpot C2's escape analysis and
  generational young-gen collector absorb short-lived allocations much faster than LLVM + Immix GC. On streaming 16 MiB
  uploads (mostly `fs2` byte chunks + `Sha256`), where small-object allocation is minor, Native reaches **93 % of JVM
  throughput (202 vs 218 MiB/s)**.
- **Zero-copy domain reuse:** unlike Rust or TypeScript, all 9 domain cores, JSON codecs, and Tapir endpoints remain
  100% shared with the Scala.js frontend (`ui/` + `apps/web/`).

## 9. Scala Native (`kyo-native`), measured vs JVM Kyo

Measured 2026-12-25 on the same 12-core Apple Silicon / 32 GB RAM macOS host with the same Gatling 3.16 runner and
settings as section 1 (32 users, 8 s warm-up + 20 s measured, 0 KO on every load run). The server ran the exact same
Kyo `1.0.0-RC7` (`kyo-http` + `kyo-schema-json` + `kyo-core`) codebase linked with Scala Native `0.5.14`
(`ReleaseFast`, Immix GC, multithreading enabled, macOS `kqueue` via `platform/kyo-net-macos`).

*(JVM Kyo reference numbers below are from the section 1–2 session on the same host; `cats-native` from section 8 is
included for direct Scala Native comparison.)*

| Metric | Scala Native (`kyo-native`, `ReleaseFast`) | JVM Kyo (`develop`, §1–2) | Scala Native (`cats-native`, §8) |
|---|---:|---:|---:|
| `GET /healthz` (req/s, p99 / max) | **122.0 k** (0.61 ms / 665 ms) | **153.2 k** (0.41 ms) | 59.3 k (2.00 ms / 11–14 ms) |
| `GET /api/v1/storefront/catalog` (~66 KB JSON) | 1.52 k (38.0 ms / **15.5 s GC**) | **31.1 k** (3.10 ms) | 6.3 k (11.61 ms / 31–37 ms) |
| `POST /api/v1/storefront/builder/preset-quote` | 10.3 k (9.47 ms / **9.4 s GC**) | **87.9 k** (0.84 ms) | 33.1 k (2.93 ms / 10–12 ms) |
| 16 MiB upload over HTTP (best / median of 5) | 0.315 s / 0.372 s (51 MiB/s)\* | 0.184 s (87 MiB/s) | **0.079 s / 0.081 s (202 MiB/s)** |
| Start → first `/healthz` 200 (3 runs) | **0.89–0.91 s** warm (1.49 s cold) | 1.79 s (1.73–1.98 s) | **0.03 s** (0.03–0.45 s) |
| RSS 3 s after start (3 runs) | 1 120–1 121 MB | 951 MB | **29 MB** |
| RSS right after load runs | 2 135 MB (after 5×16 MiB uploads) | 734 MB | **394 MB** |
| Prod artifact (`apps.server.prod.nativeLink`) | **92 MB** binary (no JRE; 86 MB dev) | 124.9 MB fat jar + JRE | **45.0 MB** binary (no JRE) |
| `ReleaseFast` link time (`apps.server.prod`) | 180 s (125 s LLVM `-O2`) | 37.3 s (`prod.assembly`) | **41.1 s** |
| `/openapi.json` | 32.8 MB (inlined, 137 ops) | 32.8 MB (inlined, 137 ops) | **0.28 MB** (build-time embedded) |

*\*`kyo-native` uploads were measured on a fresh server instance; running 16 MiB uploads after sustained catalog+quote
load hit `OutOfMemoryError: Scala Native heap space` in Immix's `LargeAllocator_Alloc` → `kyo.net.internal.util.GrowableByteBuffer.ensureCapacity`
([Kyo Native findings #4](findings/kyo-native-ecosystem-findings.md)).*

- **Low-allocation HTTP shines:** `kyo-native` doubles `cats-native` on `/healthz` (**122.0 k** vs 59.3 k req/s,
  0.61 ms p99), showing `kyo-http` + `kyo-net` has very low per-request overhead on Scala Native.
- **Why JSON & startup trail `cats-native`:** `kyo-http` builds its 32.8 MB inlined OpenAPI string at startup (pushing
  warm start to 0.89 s and idle RSS to 1.12 GB vs 0.03 s / 29 MB on `cats-native`), and `kyo-schema-json`'s heavy
  per-request allocations trigger **9.4–15.5 s** stop-the-world Immix GC pauses under 32-user load.
- **Minimal migration cost:** unlike `cats-native` (which replaced Doobie with Skunk and rewrote SMTP/GCS over
  `fs2-io`), `kyo-native` required **zero domain or repository rewrites** because all 10 Kyo `1.0.0-RC7` artifacts
  already publish `_native0.5_3`.

---

## Method & reproduce

- **Machine:** 12-core Apple Silicon, 32 GB RAM, macOS. JVM servers on JDK 25.0.5.1 with default flags; Mill 1.1.3 on
  Temurin 25.0.1 (`-Xmx6g`), Node 22/24; Rust 1.100.1 (`rustc 1.100.1`, `--release --locked`). Load generator ran on the
  same host.
- **Checkouts:** fresh `git worktree` per stack, built and measured one at a time (never in parallel). For the
  2026-12-22 5-way server session, all five servers ran side by side on separate ports and were loaded one at a time,
  alternating across 3 rounds per endpoint (with 3 s cooldown between runs).
- **Server:** `./mill show apps.server.dev.launcher` (Scala) or `mp-server dev-memory` (Rust) with
  `COMPANY_REGISTRY=sample`.
- **Load:** `scala-cli run scripts/backend-bench -- load` ([Gatling](https://gatling.io) 3.16, closed loop: one virtual
  user per HTTP/1.1 keep-alive connection, 32 users, 8 s warm-up + 20 s measured; `ab` speaks HTTP/1.0, which
  `kyo-http` rejects). The printed `n= rps= p50= p90= p99= p99.9= max= ko= avgBytes=` line comes from a nanosecond
  HdrHistogram of the measured phase; CPU µs/req is derived from `ps -o time=` delta divided by total requests
  (warm-up + measured).
- **Quote body:** `{"categoryId":"cat-tshirts","presetId":"preset-tshirt-dtg-cotton","currency":"CZK"}`, with
  `"currency":{"CZK":{}}` for Kyo and `cats` (wrapped enum cases). `upload` takes `'{"Original":{}}'` for Kyo and
  `cats`, and `'"Original"'` for `zio`, `ox`, and Rust.
- **Upload:** `scala-cli run scripts/backend-bench -- upload` (16 MiB PDF-signed file, 8 MiB parts, local file blob store).
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, one bundle per invocation; `stat -f %z`, `gzip -9 -c | wc -c`,
  `brotli -c -q 11 | wc -c` on `out/apps/web/<bundle>/fullLinkJS.dest/main.js`.
- **Lines:** `git grep -c '' <rev> -- 'ui/**/src/main/**.scala'` (and `src/test`).

```bash
# Server benchmarks (run in each stack's checkout)
./mill apps.server.dev.launcher                       # Scala; or `cargo build --release --locked -p mp-server` in rust/
bench() { scala-cli run scripts/backend-bench -- "$@"; }   # no arguments: usage
bench start <launcher> 18091 /tmp/bench-a /tmp/bench-a.log

bench load http://127.0.0.1:18091/healthz --warmup 8 --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/catalog --warmup 8 --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/builder/preset-quote --warmup 8 --seconds 20 --body quote.json
bench upload 18091 '"Original"' --size 16777216 --runs 5
ps -o rss= -p <pid>

# UI clean compile, bundle sizes and tests (Scala stacks)
./mill clean ui && ./mill clean apps.web && ./mill __.compile
for b in demo demo-calculator storefront backoffice calculator studio; do
  ./mill apps.web.$b.fullLinkJS
done
```
