# Stack Benchmarks & Comparison

Full-stack comparison across the four Scala stacks in [README.md](README.md): **Kyo** (`develop`),
**ZIO + Laminar** (`zio`), **cats-effect + Laminar** (`cats`), and **Ox + Tapir + Laminar** (`ox`), the
**TypeScript** stack (`typescript`, mostly in [section 7](#7-typescript-stack-measured-next-to-zio)), plus an attribution
breakdown using the archived `laminar-ui` (Laminar + Kyo) snapshot to separate UI-library savings from effect-runtime
savings.

| Label | Branch / PRs | Stack |
|---|---|---|
| **Kyo** | `develop` (`kyo-backend` @ `6024fb4a` / `kyo-ui` @ `964c4376`) | Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-ui`, `kyo-i18n`, `kyo-test`) |
| **ZIO + Laminar** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) (PRs [#306](https://github.com/david-lebl/product-builder/pull/306) → [#307](https://github.com/david-lebl/product-builder/pull/307) → [#322](https://github.com/david-lebl/product-builder/pull/322)) | ZIO 2, `zio-http`, Magnum, jsoniter-scala, ZIO Test, Laminar 17 |
| **cats-effect + Laminar** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) (PRs [#314](https://github.com/david-lebl/product-builder/pull/314) → [#319](https://github.com/david-lebl/product-builder/pull/319) → [#321](https://github.com/david-lebl/product-builder/pull/321)) | cats-effect 3, http4s Ember, shared Tapir + sttp4, Doobie, circe, fs2, munit, Laminar 17 |
| **Ox + Tapir + Laminar** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) (PR [#333](https://github.com/david-lebl/product-builder/pull/333)) | Ox 1.1.3 (JDK 25 Loom), Tapir Netty Sync + shared sttp4, direct Magnum, jsoniter-scala, munit, Laminar 17 + `Future` |
| **TypeScript** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) (PR [#339](https://github.com/david-lebl/product-builder/pull/339)) | Node 24, TypeScript 7, Fastify 5, Zod 4, postgres.js, SolidJS 1.9, Vite 8, Vitest 5 |

---

## 1. Server throughput and latency

Measured 2026-12-11 in one side-by-side session on the same machine (all three servers built from fresh checkouts,
alternated per endpoint). In-memory dev server (`MemoryMain`), 32 HTTP/1.1 keep-alive connections, 8 s warm-up + 20 s
measured. Values are **requests/s (p99 latency)**; higher throughput and lower latency are better.

*(Note: PR #322 did not touch server runtime code, and PR #321 binds the same Tapir server routes on Ember, so the
server numbers apply directly to `zio` and `cats`. Pre-jsoniter ZIO from PR #306 was omitted — jsoniter-scala doubled
its catalog throughput and is what `zio` ships; see [zio.md](zio.md) and [ZIO findings #11](findings/zio-ecosystem-findings.md).)*

| Endpoint | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) |
|---|---|---|---|---|
| `GET /healthz` | **121.1 k (0.50 ms)** | 112.0 k (0.62 ms) | 96.8 k (0.87 ms) | 96.4 k (0.61 ms) |
| `GET /api/v1/storefront/catalog` (~65 KB JSON) | 26.1 k (2.78 ms), 66 KB | **52.6 k (1.39 ms)**, 64 KB | 14.7 k (5.55 ms), 71 KB | 48.3 k (2.25 ms), 64 KB |
| `POST /api/v1/storefront/builder/preset-quote` | 74.6 k (0.95 ms) | 75.0 k (0.99 ms) | 52.7 k (1.90 ms) | **86.0 k (1.23 ms)** |
| 16 MiB upload over HTTP (best of 5) | 0.191 s (84 MiB/s) | 0.078 s (206 MiB/s) | **0.073 s (220 MiB/s)** | 0.078 s (206 MiB/s) |

*(Note: `ox` was measured 2026-12-19 on the same host with the Gatling 3.16 `scripts/backend-bench` runner — 32
users, 8 s warm-up + 20 s measured, 0 KO on all endpoints.)*

Where `cats`'s catalog time goes (JFR, 15 s of catalog load): ~70 % of CPU samples are in **circe** building the `Json`
tree (`ConfiguredEncoder`, `JsonObject`) and printing it to a `String`, which http4s then UTF-8 encodes again (8 %).
cats-effect, fs2 and http4s together account for only a few percent. The 71 KB response also carries 259 `null`s for
absent `Option`s ([Typelevel findings #16](findings/typelevel-ecosystem-findings.md)).

## 2. Startup, memory and server artifacts

Measured in the same 2026-12-11 session. RSS is measured with default JVM GC flags (heap sizing, not a leak test).

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) |
|---|---|---|---|---|
| Dev server start → first `/healthz` 200 (3 runs, alternating) | **1.63–1.87 s** | 2.27–2.34 s | 1.86–2.64 s (first run cold) | 2.28–2.29 s (3.62 s cold) |
| RSS 3 s after start | 975–1 040 MB | **345–375 MB** | 365–375 MB | 544–560 MB |
| RSS right after load runs | 1 850 MB | **1 250 MB** | 1 610 MB (1 990 MB a few min later) | 1 778 MB |
| Cold full compile (`./mill -k __.compile`)\* | 111 s | **99 s** | 104 s | — |
| Full test run (`./mill -k __.test`, after compile) | **22 s** | 30 s | 30 s | — (Node absent locally) |
| Total test cases (UI subset) | 487 (96 UI) | 495 (96 UI) | 497 (101 UI + 5 `TapirCallerSpec`) | ~495 (96 UI) |
| `apps.server.prod.assembly` fat jar | 124.9 MB (127 jars) | **117.2 MB** (145 jars) | 145.6 MB (177 jars) | 151.2 MB (191 jars) |
| `/openapi.json` size & operations | 32.8 MB (inlined, 137 ops) | 0.42 MB (600 schemas, 133 ops) | **0.28 MB** (957 schemas, 137 ops) | 0.29 MB (1 016 schemas, 135 ops) |

*\*Cold full-project compile was measured on the backend snapshots (still compiling `ui/*` twice for JVM + JS);
Scala.js-only UI builds on Laminar cut UI compile time by ~81 % (see section 4).*

## 3. Browser bundles (`fullLinkJS` and `fastLinkJS`)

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

## 5. Qualitative comparison

| Dimension | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) |
|---|---|---|---|
| Effect model | Algebraic effects (`A < (Async & Abort[E])`), auto-flattening `map` | Typed-error `ZIO[R, E, A]` (`IO[E, A]` / `UIO[A]`) | `IO[A]` + `EitherT[IO, E, A]` + `Resource[IO, A]` |
| Effect systems in browser | One (Kyo) | One (ZIO + Airstream DOM signals) | One (cats-effect + Airstream DOM signals) |
| Shared HTTP contract | `01-i-http-api` DTOs; hand-written JS `fetch` client | `01-i-http-api` DTOs; hand-written JS `fetch` client | **Single cross-compiled Tapir endpoint definition** drives server, OpenAPI & JVM/JS clients |
| DOM updates | Regions rendered to HTML and morphed | Precise node-level Laminar signal updates | Precise node-level Laminar signal updates |
| Slow event handler | Freezes the whole page ([Kyo #23](findings/kyo-ecosystem-findings.md)) | Cannot block other events | Cannot block other events |
| Styling | Typed `kyo.Style` (some CSS missing: Kyo #21, #25) | Plain CSS strings (any CSS, unchecked) | Plain CSS strings (any CSS, unchecked) |
| UI test runtime | JVM HTML string render (misses JS-only bugs, Kyo #28) | Linked Scala.js on Node + jsdom | Linked Scala.js on Node + jsdom |
| Nested-effect guard | `-Wvalue-discard` (misses returned effects, Kyo #2) | `UIO[Unit]` on `.run`/`.runWith` + typer scan | `NotGiven[A <:< IO[?]]` + `CESpec` + `-Wvalue-discard` error |
| Ecosystem maturity | 1.0.0-RC7 (pre-1.0, fast-moving) | 2.x / 17.x (mature, widely used) | 3.x / 1.x / 17.x (mature, widely used) |

## 6. Key takeaways

- **TypeScript (`typescript`)** wins on browser bundles (**1.33 MB gz** for all six), build times, startup and memory, and loses
  clearly on CPU-bound endpoints because one Node process uses one core (section 7). PDF rendering is missing.
- **Ox + Tapir + Laminar (`ox`)** wins on **quote throughput** (**86.0 k req/s**, +15 % over ZIO/Kyo, +63 % over `cats`),
  **clean UI compile time** (**13.2 s**, 3.3× faster than ZIO, 17.5× faster than Kyo), **smallest `demo` / `demo-calculator`
  bundles** (**0.72 / 0.41 MB gz**), and **smallest all-six bundle total with shared Tapir** (**3.51 MB gz** vs 3.73 MB on
  `cats` + Tapir and 3.65 MB on ZIO without Tapir) — combining `cats`'s shared Tapir/OpenAPI (0.29 MB) with ZIO's
  jsoniter-scala speed (48.3 k/s catalog, 206 MiB/s upload) in plain direct-style Scala 3. Tradeoffs: higher idle RSS
  (544–560 MB), largest fat jar (151.2 MB), JVM-only Ox requires a `Future` facade adapter on Scala.js, and JDK 21+ is
  required.
- **ZIO + Laminar (`zio`)** wins on catalog throughput (52.6 k/s), lowest server RSS (345–375 MB idle / 1 250 MB after load),
  and smallest assembly jar (117.2 MB).
- **cats-effect + Laminar (`cats`)** wins on upload speed (220 MiB/s), OpenAPI completeness/size (0.28 MB, all 137
  operations), raw bundle size before Tapir (3.44 MB gzip), and **API contract ergonomics** via cross-compiled Tapir
  endpoints sharing server, OpenAPI and client from one source of truth. Its main weakness — circe JSON throughput on
  the 65 KB catalog — is a localized library swap (`tapir-jsoniter-scala`).
- **Kyo (`develop`)** wins on `/healthz` overhead, cold server start time, fastest warm test suite with zero Node
  dependency, and typed CSS — at the cost of 2× larger browser bundles, highest server memory, slower uploads, a 33 MB
  OpenAPI spec and pre-1.0 rough edges.

## 7. TypeScript stack, measured next to ZIO

Measured 2026-12-22 on a 12-core Apple M6 with 32 GB RAM, with the same Gatling runner and settings as section 1 (32 users,
8 s warm-up + 20 s measured, 0 KO). `zio` @ `d39aca87` was the reference in the same session, both servers running and loaded
one at a time.

**Do not compare these numbers with sections 1 and 2.** `zio` reached 166.6 k / 76.9 k / 110.2 k req/s here, against the
published 112.0 k / 52.6 k / 75.0 k. We did not find out why. Within the table the comparison holds.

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

---

## Method & reproduce

- **Machine:** 12-core Apple Silicon, 32 GB RAM, macOS. Servers on JDK 25.0.5.1 with default flags; Mill 1.1.3 on
  Temurin 25.0.1 (`-Xmx6g`), Node 22/24. Load generator ran on the same host.
- **Checkouts:** fresh `git worktree` per stack, built and measured one at a time (never in parallel). For server load
  runs, all three servers ran side by side on separate ports and were loaded one at a time, alternating per endpoint.
- **Server:** `./mill show apps.server.dev.launcher` → `scala-cli run scripts/backend-bench -- start` with
  `COMPANY_REGISTRY=sample`.
- **Load:** `scala-cli run scripts/backend-bench -- load` ([Gatling](https://gatling.io) 3.16, closed loop: one virtual
  user per HTTP/1.1 keep-alive connection, 32 users, warm-up reported separately; `ab` speaks HTTP/1.0, which
  `kyo-http` rejects). Gatling's own report (`out/backend-bench/`) has millisecond resolution, so the printed
  `n= rps= p50= p90= p99= p99.9= max= ko= avgBytes=` line comes from a nanosecond HdrHistogram of the measured phase.
  The tables above were measured with the earlier JDK-`HttpClient` generator (`Load.java`).
- **Quote body:** `{"categoryId":"cat-tshirts","presetId":"preset-tshirt-dtg-cotton","currency":"CZK"}`, with
  `"currency":{"CZK":{}}` for Kyo and `cats` (wrapped enum cases). `upload` takes `'{"Original":{}}'` for Kyo and
  `cats`, and `'"Original"'` for `zio`.
- **Upload:** `scala-cli run scripts/backend-bench -- upload` (16 MiB PDF-signed file, 8 MiB parts, local file blob store).
- **Bundles:** `./mill apps.web.<bundle>.fullLinkJS`, one bundle per invocation; `stat -f %z`, `gzip -9 -c | wc -c`,
  `brotli -c -q 11 | wc -c` on `out/apps/web/<bundle>/fullLinkJS.dest/main.js`.
- **Lines:** `git grep -c '' <rev> -- 'ui/**/src/main/**.scala'` (and `src/test`).

```bash
# Server benchmarks (run in each stack's checkout)
./mill apps.server.dev.launcher                       # path: ./mill show apps.server.dev.launcher
bench() { scala-cli run scripts/backend-bench -- "$@"; }   # no arguments: usage
bench start <launcher> 18091 /tmp/bench-a /tmp/bench-a.log

bench load http://127.0.0.1:18091/healthz --warmup 8 --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/catalog --seconds 20
bench load http://127.0.0.1:18091/api/v1/storefront/builder/preset-quote --seconds 20 --body quote.json
bench upload 18091 '"Original"' --size 16777216 --runs 5
ps -o rss= -p <pid>

# UI clean compile, bundle sizes and tests
./mill clean ui && ./mill clean apps.web && ./mill __.compile
for b in demo demo-calculator storefront backoffice calculator studio; do
  ./mill apps.web.$b.fullLinkJS
done
```
