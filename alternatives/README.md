# Stack Alternatives

The same print-shop platform — identical bounded contexts, BFF contracts (`01-c-api`), module layout (`./mill verifyDeps`),
URLs, error semantics, features, EN/CS copy and look — is implemented end to end on **four full Scala 3 stacks and one
TypeScript stack**, each native to its own ecosystem from backend to frontend, plus a wire-compatible **Rust backend**
alternative:

| Stack | Branch | Backend & effects | Frontend & tests | Status | Details |
|---|---|---|---|---|---|
| **Kyo** | [`develop`](https://github.com/david-lebl/product-builder/tree/develop) | Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-test`, `kyo-pod`) | Kyo UI (`kyo-ui`, `kyo-i18n`), JVM render tests | **Current `develop`** | [kyo.md](kyo.md) |
| **ZIO + Laminar** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) | ZIO 2 (`zio-http`, Magnum, jsoniter-scala, ZIO Test, Testcontainers) | Laminar 17 (Airstream + ZIO), Node + jsdom `ZSpec` | Complete, all green (PRs [#306](https://github.com/david-lebl/product-builder/pull/306) → [#307](https://github.com/david-lebl/product-builder/pull/307) → [#322](https://github.com/david-lebl/product-builder/pull/322)) | [zio.md](zio.md) |
| **cats-effect + Laminar** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) | cats-effect 3 (http4s Ember, shared Tapir + sttp4, Doobie, circe, fs2, munit, Testcontainers) | Laminar 17 (Airstream + `IO`), Node + jsdom `CESpec` | Complete, all green (PRs [#314](https://github.com/david-lebl/product-builder/pull/314) → [#319](https://github.com/david-lebl/product-builder/pull/319) → [#321](https://github.com/david-lebl/product-builder/pull/321)) | [cats.md](cats.md) |
| **Ox + Tapir + Laminar** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) | Ox 1.1.3 (JDK 25 Loom, Tapir Netty Sync + shared sttp4, direct Magnum, jsoniter-scala, munit, Testcontainers) | Laminar 17 (Airstream + `Future`, zero effect runtime in JS), Node + jsdom `OxSpec` | Complete, PR [#333](https://github.com/david-lebl/product-builder/pull/333) | [ox.md](ox.md) |
| **Rust (backend)** | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) | Rust 1.100 (tokio 1.55, axum 0.8, sqlx 0.8, serde, lettre, Testcontainers; PDF stubbed) | Unchanged Scala.js frontend (`ui/` + `apps/web/` over `/api/v1`) | Complete backend, PR [#341](https://github.com/david-lebl/product-builder/pull/341) | [rust.md](rust.md) |
| **Scala Native (`cats-native`)** | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) | Scala 3.9.0 + Scala Native 0.5.14 (cats-effect 3.7, http4s Ember, Tapir, Skunk 2.0, fs2-io SMTP & GCS REST; PDF stubbed) | Unchanged Scala.js Laminar frontend (`ui/` + `apps/web/`, shared Scala cores) | Complete backend, PRs [#362](https://github.com/david-lebl/product-builder/pull/362) → [#365](https://github.com/david-lebl/product-builder/pull/365) | [scala-native-cats.md](scala-native-cats.md) |
| **Scala Native (`kyo-native`)** | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) | Scala 3.9.0 + Scala Native 0.5.14 (Kyo 1.0.0-RC7: `kyo-http`, `kyo-sql-postgres`, `kyo-schema`, embedded SQL migrations; PDF/GCS/SMTP stubbed) | Unchanged Scala.js Kyo UI frontend (`ui/` + `apps/web/`); UI tests run natively (`NativeFramework`) | Complete (non-Docker suites + `ReleaseFast` binaries green), PRs [#367](https://github.com/david-lebl/product-builder/pull/367) → [#368](https://github.com/david-lebl/product-builder/pull/368) → [#370](https://github.com/david-lebl/product-builder/pull/370) | [scala-native-kyo.md](scala-native-kyo.md) |
| **TypeScript** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) | Node 24, plain `async`/`await` + `Result` (Fastify, Zod, postgres.js, Vitest, Testcontainers) | SolidJS 1.9, jsdom tests | Complete except PDF rendering (stub), PR [#339](https://github.com/david-lebl/product-builder/pull/339) | [typescript.md](typescript.md) |

This folder documents, benchmarks and compares the stacks so that:
- `develop` can switch stacks from measured facts rather than memory;
- every library bug, footgun, gap and performance finding encountered along the way is recorded as actionable upstream
  feedback for the open-source ecosystems.

## Benchmark summary

Measured on one machine (12-core Apple Silicon, 32 GB RAM, macOS, JDK 25, Mill 1.1.3, Rust 1.100; server rows from
one 5-way alternating 3-round Gatling 3.16 session on 2026-12-22). Full tables, per-bundle breakdowns, methodology
and reproduction scripts live in **[benchmarks.md](benchmarks.md)**.

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`)\*\* | Rust (backend) |
|---|---:|---:|---:|---:|---:|
| `GET /healthz` (req/s, p99) | 153.2 k (0.41 ms) | 160.5 k (0.64 ms) | 128.0 k (1.34 ms) | 93.1 k (0.73 ms) | **186.3 k** (0.29 ms) |
| `GET /storefront/catalog` ~65 KB JSON (req/s, p99) | 31.1 k (3.10 ms) | 68.5 k (1.80 ms) | 13.6 k (6.74 ms) | 34.2 k (3.10 ms) | **79.0 k** (1.32 ms) |
| `POST /builder/preset-quote` (req/s, p99) | 87.9 k (0.84 ms) | 101.8 k (1.26 ms) | 55.1 k (1.95 ms) | 69.9 k (2.21 ms) | **123.1 k** (0.72 ms) |
| 16 MiB HTTP upload | 87 MiB/s | 194 MiB/s | 206 MiB/s | 194 MiB/s | **310 MiB/s** |
| Server start → first `/healthz` 200 (median) | 1.79 s | 2.55 s | 2.10 s | 2.68 s | **0.03 s** |
| Server RSS (idle / after load) | 0.95 / 0.73 GB | 0.36 / 0.36 GB | 0.37 / 1.00 GB | 0.55 / 0.85 GB | **16 / 19 MB** |
| Cold prod backend build | 37.3 s | **25.9 s** | 54.5 s | 60.3 s | 41.1 s |
| Prod artifact / `/openapi.json` | 124.9 MB / 32.8 MB | 117.2 MB / 0.42 MB | 145.5 MB / **0.28 MB** | 151.3 MB / 0.29 MB | **34.3 MB** / 0.88 MB (static) |
| All 6 browser bundles `fullLinkJS` (gzip) | 7.29 MB | 3.65 MB (−50 %) | **3.44 MB** (−53 %)\* / 3.73 MB (Tapir) | **3.51 MB** (−52 %, Tapir) | — (Scala.js FE) |
| `storefront` HTTP bundle `fullLinkJS` (gzip) | 1.36 MB | 0.61 MB (−55 %) | **0.58 MB**\* / 0.65 MB (Tapir) | 0.62 MB (−54 %, Tapir) | — (Scala.js FE) |
| `fullLinkJS` link time (all 6 bundles) | 151 s | 60 s (−60 %) | **57 s**\* (−62 %) | 62 s (−59 %) | — (Scala.js FE) |
| Clean UI compile (`ui/` + `apps/web/`) | 231 s median (2× JVM+JS) | 43.7 s (−81 %) | — | **13.2 s** (−94 %) | — (Scala.js FE) |
| Test suite (`./mill __.test`) | **22 s** (487 cases, JVM UI) | 30 s (495 cases, jsdom UI) | 30 s (497 cases, jsdom UI) | — | 593 backend + 7 Scala E2E |

*\*`cats` hand-rolled HTTP client (#319) totals **3.44 MB** gzip (57 s link); adding shared cross-compiled Tapir
endpoints + sttp4 client (#321, tip of `cats`) totals **3.73 MB** gzip (~+70 KB per HTTP bundle) while eliminating
~1,200 lines of duplicated route/client wiring. \*\*In the 2026-12-22 run, `ox` had SLF4J DEBUG logging enabled on
Netty/Tapir (3.1 GB log); in its 2026-12-19 standalone Gatling run without that overhead it reached 96.4 k `/healthz`,
48.3 k `catalog`, and 86.0 k `preset-quote`.*

### TypeScript, measured next to ZIO

The `typescript` stack was not part of the 5-way session. It was measured in a separate one next to `zio`, whose throughput
there was 4–12 % higher than in the table above. Compare these two columns with each other first ([details](benchmarks.md#7-typescript-stack-measured-next-to-zio)):

| Metric | TypeScript (`typescript`) | ZIO + Laminar (`zio`), same session |
|---|---:|---:|
| `GET /healthz` (req/s, p99) | 168.3 k (0.37 ms) | 166.6 k (0.39 ms) |
| `GET /storefront/catalog` ~65 KB JSON (req/s, p99) | 5.8 k (10.69 ms) | **76.9 k** (1.35 ms) |
| `POST /builder/preset-quote` (req/s, p99) | 23.0 k (2.67 ms) | **110.2 k** (1.07 ms) |
| 16 MiB HTTP upload | **874 MiB/s** | 204 MiB/s |
| Server start → first `/healthz` 200 | **0.25–0.48 s** | 2.35–2.44 s |
| Server RSS (idle / after load) | **0.18 / 0.14 GB** | 0.37 / 1.48 GB |
| All 6 browser bundles (gzip, any host) | **1.33 MB** | 3.65 MB |

### In short

- **Kyo (`develop`)**: one effect system end to end, lowest `/healthz` CPU/req (13.3 µs), fastest JVM startup (1.79 s)
  and JVM-only UI tests (no Node). Costs: highest idle server memory, 2.2×–3.6× slower uploads, 32.8 MB inlined OpenAPI
  spec, 2× larger browser bundles (7.29 MB gzip), 2.5× slower `fullLinkJS`, single-fiber UI event queue freeze risk,
  and a pre-1.0 ecosystem.
- **ZIO + Laminar (`zio`)**: strongest overall **full-stack JVM** runtime — #2 behind Rust on every HTTP endpoint
  (68.5 k/s catalog, 101.8 k/s quote), lowest JVM memory (358 MB) and smallest JVM assembly jar (117.2 MB), fastest
  cold backend build (25.9 s), 50 % smaller browser bundles (3.65 MB gzip), 44 s clean UI compile, mature Laminar 17
  DOM updates and real Scala.js jsdom tests. Costs: two JSON descriptions on JVM (jsoniter + zio-schema for OpenAPI),
  Node 24 required for UI tests, untyped CSS.
- **cats-effect + Laminar (`cats`)**: mainstream stable Typelevel ecosystem, fastest JVM uploads (206 MiB/s), smallest
  OpenAPI spec (0.28 MB, all 137 routes), smallest browser bundles before shared Tapir (3.44 MB gzip), and **shared
  cross-compiled Tapir endpoints** driving server routes, OpenAPI and JVM/JS clients from a single definition (#321).
  Costs: circe makes JSON-heavy endpoints slow (catalog 13.6 k/s — swapping HTTP encoding to jsoniter-scala is the
  obvious next optimization), large server jar (145.5 MB), `EitherT` syntax overhead, and Node required for UI tests.
- **Ox + Tapir + Laminar (`ox`)**: direct-style Scala 3 with zero monadic effect runtime — fastest clean UI compile
  (**13.2 s**, 3.3× faster than ZIO), smallest `demo` (**0.72 MB gz**) and Tapir-enabled all-six bundles
  (**3.51 MB gz**), shared cross-compiled Tapir endpoints + 0.29 MB OpenAPI, and jsoniter-scala speed. Costs: higher
  server RSS (547 / 850 MB), largest fat jar (151.3 MB), JVM-only Ox requires a `Future` facade adapter on Scala.js,
  Netty/Tapir DEBUG logging needs silencing, and JDK 21+ is required.
- **Rust (backend)**: wire-compatible drop-in backend rewrite — wins **every server benchmark** of the 5-way session (186.3 k/s `/healthz`,
  79.0 k/s catalog, 123.1 k/s quote, **310 MiB/s** uploads), **0.03 s** startup, **16 / 19 MB** RSS (22× less idle RAM
  than ZIO), **34.3 MB** native binary (no JRE), and compile-time Cargo DAG layering. Costs: **backend only** (keeping
  the Scala.js frontend + browser demo means dual-language domain maintenance), prepress PDF pipeline is stubbed,
  `/openapi.json` is a static snapshot, and backend code volume is ~1.5× Scala's.
- **TypeScript (`typescript`)**: smallest browser bundles (1.33 MB gzip, −62 % vs `ox`), typecheck in 1 s, sub-second
  start, lowest memory of the full stacks, one toolchain. Costs: one Node process uses one core, so the catalog is 13× and quotes 4.8× slower
  than `zio`; weaker compile-time guarantees; no PDF rendering yet; commits from `develop` must be ported by hand.

## Library findings (for upstream OSS)

One document per library ecosystem. Each entry has a kind tag (**Bug**, **Footgun**, **Gap**, **Perf**, **DX**),
impact, reproduction/workaround and an upstream suggestion, followed by what worked well:

| Ecosystem | Entries | Document | Found in |
|---|---:|---|---|
| **Kyo** (`kyo-core`, `kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-test`, `kyo-ui`, `kyo-i18n`, `kyo-zio`) | 30 | [findings/kyo-ecosystem-findings.md](findings/kyo-ecosystem-findings.md) | `develop`, archived snapshots |
| **ZIO** (`zio-http`, `zio-schema`, `jsoniter-scala`, `Magnum`, ZIO on Scala.js, Testcontainers) | 21 | [findings/zio-ecosystem-findings.md](findings/zio-ecosystem-findings.md) | [`zio`](zio.md) |
| **Typelevel** (`cats-effect`, `fs2`, `circe`, `Doobie`, `http4s Ember`, `Tapir`, `sttp4`, `munit`) | 22 | [findings/typelevel-ecosystem-findings.md](findings/typelevel-ecosystem-findings.md) | [`cats`](cats.md) |
| **Ox** (`ox-core`, `tapir-netty-server-sync`, `sttp4`, direct Magnum, `scala.util.boundary`, `munit`) | 6 | [findings/ox-ecosystem-findings.md](findings/ox-ecosystem-findings.md) | [`ox`](ox.md) |
| **Rust** (`tokio`, `axum`, `sqlx`, `serde`, `rust_decimal`, `testcontainers-rs`, `async-trait`, PDF ecosystem) | 8 | [findings/rust-ecosystem-findings.md](findings/rust-ecosystem-findings.md) | [`rust`](rust.md) |
| **Scala Native (`cats-native`)** (`scala-native 0.5`, `cats-effect 3.7`, `Skunk 2.0`, `fs2-io`, `tapir`, `scala-native-crypto`, Mill) | 7 | [findings/scala-native-ecosystem-findings.md](findings/scala-native-ecosystem-findings.md) | [`cats-native`](scala-native-cats.md) |
| **Scala Native (`kyo-native`)** (`scala-native 0.5.14`, Immix GC, `kyo-net`, `kyo-http`, `javalib`, Mill/Coursier) | 10 | [findings/kyo-native-ecosystem-findings.md](findings/kyo-native-ecosystem-findings.md) | [`kyo-native`](scala-native-kyo.md) |
| **Laminar** (`Laminar`, `Airstream`, `scalajs-env-jsdom-nodejs`, `jsdom`) | 9 | [findings/laminar-ecosystem-findings.md](findings/laminar-ecosystem-findings.md) | [`zio`](zio.md), [`cats`](cats.md), [`ox`](ox.md), [`laminar-ui`](archive/laminar-on-kyo.md) |
| **TypeScript** (Node, `zod`, `fastify`, `solid-js`, `vite`, `pnpm`) | 10 | [findings/typescript-ecosystem-findings.md](findings/typescript-ecosystem-findings.md) | [`typescript`](typescript.md) |

## Archived diagnostic snapshot

- **[archive/laminar-on-kyo.md](archive/laminar-on-kyo.md)** (branch [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui), PR [#310](https://github.com/david-lebl/product-builder/pull/310)):
  Laminar 17 over the **Kyo backend**. Archived rather than maintained as a primary stack, but kept because it isolates
  the UI-layer bundle difference (`kyo-ui` vs Laminar, ~−22 % gzip) from the effect/serialization runtime difference
  (~−28 % gzip) — useful diagnostic data for OSS bundle-size optimizations.

## History

| Period | Stack | Where |
|---|---|---|
| until 2026-11-24 | ZIO + Tapir + ZIO HTTP + Magnum + jsoniter-scala + Laminar | `develop` before #157/#159 (older module layout; not maintained) |
| since 2026-11-24 | Kyo backend ([#159](https://github.com/david-lebl/product-builder/pull/159)) + Kyo UI ([#157](https://github.com/david-lebl/product-builder/pull/157), [#168](https://github.com/david-lebl/product-builder/pull/168)) | `develop` (snapshots `kyo-backend`, `kyo-ui`) |
| 2026-12-10 – 12 | ZIO 2 + jsoniter-scala + Laminar 17 ([#306](https://github.com/david-lebl/product-builder/pull/306) → [#307](https://github.com/david-lebl/product-builder/pull/307) → [#322](https://github.com/david-lebl/product-builder/pull/322)) | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) |
| 2026-12-11 – 12 | cats-effect 3 + shared Tapir + Laminar 17 ([#314](https://github.com/david-lebl/product-builder/pull/314) → [#319](https://github.com/david-lebl/product-builder/pull/319) → [#321](https://github.com/david-lebl/product-builder/pull/321)) | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) |
| 2026-12-10 | Laminar 17 over Kyo backend ([#310](https://github.com/david-lebl/product-builder/pull/310)) | [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) (archived) |
| 2026-12-19 | Ox 1.1.3 + Tapir Netty Sync + direct Magnum + jsoniter-scala + Laminar 17 ([#333](https://github.com/david-lebl/product-builder/pull/333)) | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) |
| 2026-12-22 | Rust 1.100 + tokio + axum + sqlx + serde (wire-compatible backend only, PDF stubbed, [#341](https://github.com/david-lebl/product-builder/pull/341)) | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) |
| 2026-12-22 | TypeScript: Node 24 + Fastify + Zod + postgres.js + SolidJS ([#339](https://github.com/david-lebl/product-builder/pull/339)) | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) |
| 2026-12-25 | Scala Native 0.5.14 (`cats-native`): cats-effect 3.7 + http4s Ember + Tapir + Skunk 2.0 ([#362](https://github.com/david-lebl/product-builder/pull/362) → [#365](https://github.com/david-lebl/product-builder/pull/365)) | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) |
| 2026-12-25 | Scala Native 0.5.14 (`kyo-native`): Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql-postgres`, `kyo-schema`, `kyo-ui` native tests; PDF/GCS/SMTP stubbed, [#367](https://github.com/david-lebl/product-builder/pull/367) → [#370](https://github.com/david-lebl/product-builder/pull/370)) | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) |
| 2026-12-25 | Scala Native 0.5.14 + cats-effect 3.7 + http4s Ember + Tapir + Skunk 2.0 (backend on Native, PDF stubbed, [#362](https://github.com/david-lebl/product-builder/pull/362) → [#365](https://github.com/david-lebl/product-builder/pull/365)) | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) ([details](scala-native-cats.md)) |

## Rules & workflow

- **Same platform, different toolkit.** Domain logic, BFF contracts (`01-c-api`), module layering (`./mill verifyDeps`),
  URLs, error semantics, CSS look and EN/CS copy stay the same across every stack so benchmarks and DX stay comparable.
- **Done means green.** All tests pass (no fewer cases than `develop`), plus `./mill verifyDeps`, scalafmt, and all six
  Scala.js web bundles linking with `fastLinkJS` and `fullLinkJS`. `typescript` has its own equivalents (`pnpm verify-deps`,
  `typecheck`, `lint`, `test`, `build:web`).
- **One branch per full stack** (`zio`, `cats`, …), pushed, with its own `AGENTS.md` / `CLAUDE.md` describing that
  stack's conventions. Work happens as PRs targeting that branch (or stacked PRs while being built).
- **`typescript` shares no code with the others.** Changes are ported, not merged, and checked against golden files recorded
  from a Scala stack.
- **Snapshots.** Alternative branches are not synced with `develop` automatically; each page records its `develop` base
  commit and how to refresh it.
- **Switching `develop` to an alternative:** snapshot `develop` onto a `kyo` branch first, merge `develop` into the
  target stack and port any new commits since its base, merge into `develop`, and update the status tables here and in
  the root [README.md](../README.md).
