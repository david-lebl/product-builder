# Stack Alternatives

The same print-shop platform — identical bounded contexts, BFF contracts (`01-c-api`), module layout (`./mill verifyDeps`),
URLs, error semantics, features, EN/CS copy and look — is implemented end to end on **four full Scala 3 stacks and one TypeScript stack**,
each native to its own ecosystem from backend to frontend:

| Stack | Branch | Backend & effects | Frontend & tests | Status | Details |
|---|---|---|---|---|---|
| **Kyo** | [`develop`](https://github.com/david-lebl/product-builder/tree/develop) | Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-test`, `kyo-pod`) | Kyo UI (`kyo-ui`, `kyo-i18n`), JVM render tests | **Current `develop`** | [kyo.md](kyo.md) |
| **ZIO + Laminar** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) | ZIO 2 (`zio-http`, Magnum, jsoniter-scala, ZIO Test, Testcontainers) | Laminar 17 (Airstream + ZIO), Node + jsdom `ZSpec` | Complete, all green (PRs [#306](https://github.com/david-lebl/product-builder/pull/306) → [#307](https://github.com/david-lebl/product-builder/pull/307) → [#322](https://github.com/david-lebl/product-builder/pull/322)) | [zio.md](zio.md) |
| **cats-effect + Laminar** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) | cats-effect 3 (http4s Ember, shared Tapir + sttp4, Doobie, circe, fs2, munit, Testcontainers) | Laminar 17 (Airstream + `IO`), Node + jsdom `CESpec` | Complete, all green (PRs [#314](https://github.com/david-lebl/product-builder/pull/314) → [#319](https://github.com/david-lebl/product-builder/pull/319) → [#321](https://github.com/david-lebl/product-builder/pull/321)) | [cats.md](cats.md) |
| **Ox + Tapir + Laminar** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) | Ox 1.1.3 (JDK 25 Loom, Tapir Netty Sync + shared sttp4, direct Magnum, jsoniter-scala, munit, Testcontainers) | Laminar 17 (Airstream + `Future`, zero effect runtime in JS), Node + jsdom `OxSpec` | Complete, PR [#333](https://github.com/david-lebl/product-builder/pull/333) | [ox.md](ox.md) |
| **TypeScript** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) | Node 24, plain `async`/`await` + `Result` (Fastify, Zod, postgres.js, Vitest, Testcontainers) | SolidJS 1.9, jsdom tests | Complete except PDF rendering (stub), PR [#339](https://github.com/david-lebl/product-builder/pull/339) | [typescript.md](typescript.md) |

This folder documents, benchmarks and compares the stacks so that:
- `develop` can switch stacks from measured facts rather than memory;
- every library bug, footgun, gap and performance finding encountered along the way is recorded as actionable upstream
  feedback for the open-source ecosystems.

## Benchmark summary

Measured on one machine (12-core Apple Silicon, 32 GB RAM, macOS, JDK 25, Mill 1.1.3). Full tables, per-bundle
breakdowns, methodology and reproduction scripts live in **[benchmarks.md](benchmarks.md)**.

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`) |
|---|---:|---:|---:|---:|
| `GET /healthz` (req/s, p99) | **121.1 k** (0.50 ms) | 112.0 k (0.62 ms) | 96.8 k (0.87 ms) | 96.4 k (0.61 ms) |
| `GET /storefront/catalog` ~65 KB JSON (req/s, p99) | 26.1 k (2.78 ms) | **52.6 k** (1.39 ms) | 14.7 k (5.55 ms) | 48.3 k (2.25 ms) |
| `POST /builder/preset-quote` (req/s, p99) | 74.6 k (0.95 ms) | 75.0 k (0.99 ms) | 52.7 k (1.90 ms) | **86.0 k** (1.23 ms) |
| 16 MiB HTTP upload | 84 MiB/s | 206 MiB/s | **220 MiB/s** | 206 MiB/s |
| Server start → first `/healthz` 200 | **1.6–1.9 s** | 2.3 s | 1.9–2.6 s | 2.3 s (warm) |
| Server RSS (idle / after load) | 1.0 / 1.85 GB | **0.36 / 1.25 GB** | 0.37 / 1.61 GB | 0.55 / 1.78 GB |
| Prod assembly jar / `/openapi.json` | 124.9 MB / 32.8 MB | **117.2 MB** / 0.42 MB | 145.6 MB / **0.28 MB** | 151.2 MB / 0.29 MB |
| All 6 browser bundles `fullLinkJS` (gzip) | 7.29 MB | 3.65 MB (−50 %) | **3.44 MB** (−53 %)\* / 3.73 MB (Tapir) | **3.51 MB** (−52 %, Tapir) |
| `storefront` HTTP bundle `fullLinkJS` (gzip) | 1.36 MB | 0.61 MB (−55 %) | **0.58 MB**\* / 0.65 MB (Tapir) | 0.62 MB (−54 %, Tapir) |
| `fullLinkJS` link time (all 6 bundles) | 151 s | 60 s (−60 %) | **57 s**\* (−62 %) | 62 s (−59 %) |
| Clean UI compile (`ui/` + `apps/web/`) | 231 s median (2× JVM+JS) | 43.7 s (−81 %) | — | **13.2 s** (−94 %) |
| Test suite (`./mill __.test`) | **22 s** (487 cases, JVM UI) | 30 s (495 cases, jsdom UI) | 30 s (497 cases, jsdom UI) | — |

*\*`cats` hand-rolled HTTP client (#319) totals **3.44 MB** gzip (57 s link); adding shared cross-compiled Tapir
endpoints + sttp4 client (#321, tip of `cats`) totals **3.73 MB** gzip (~+70 KB per HTTP bundle) while eliminating
~1,200 lines of duplicated route/client wiring.*

### TypeScript, measured next to ZIO

The `typescript` stack was measured later, and `zio` ran about 1.5× faster in that session than in the table above. Compare
these two columns only with each other ([details](benchmarks.md#7-typescript-stack-measured-next-to-zio)):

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

- **Kyo (`develop`)**: one effect system end to end, fastest `/healthz` (+8 %), fastest startup and JVM-only UI tests
  (no Node). Costs: highest server memory, 2.5× slower uploads, 32.8 MB inlined OpenAPI spec, 2× larger browser bundles
  (7.29 MB gzip), 2.5× slower `fullLinkJS`, single-fiber UI event queue freeze risk, and a pre-1.0 ecosystem.
- **ZIO + Laminar (`zio`)**: strongest overall runtime performance — 2× Kyo's catalog throughput (3.6× cats-effect)
  thanks to jsoniter-scala, 2.5× faster uploads, lowest server memory and smallest assembly jar, 50 % smaller browser
  bundles (3.65 MB gzip), 44 s clean UI compile, mature Laminar 17 DOM updates and real Scala.js jsdom tests.
  Costs: two JSON descriptions on JVM (jsoniter + zio-schema for OpenAPI), Node 24 required for UI tests, untyped CSS.
- **cats-effect + Laminar (`cats`)**: mainstream stable Typelevel ecosystem, fastest uploads (220 MiB/s), smallest
  OpenAPI spec (0.28 MB, all 137 routes), smallest browser bundles before shared Tapir (3.44 MB gzip), and **shared
  cross-compiled Tapir endpoints** driving server routes, OpenAPI and JVM/JS clients from a single definition (#321).
  Costs: circe makes JSON-heavy endpoints slow (catalog 14.7 k/s — swapping HTTP encoding to jsoniter-scala is the
  obvious next optimization), largest server jar (145.6 MB), `EitherT` syntax overhead, and Node required for UI tests.
- **Ox + Tapir + Laminar (`ox`)**: direct-style Scala 3 with zero monadic effect runtime — fastest quote throughput
  (**86.0 k req/s**), fastest clean UI compile (**13.2 s**, 3.3× faster than ZIO), smallest `demo` (**0.72 MB gz**) and
  Tapir-enabled all-six bundles (**3.51 MB gz**), shared cross-compiled Tapir endpoints + 0.29 MB OpenAPI, and
  jsoniter-scala catalog/upload speed (48.3 k/s, 206 MiB/s). Costs: higher server RSS (0.55 / 1.78 GB), largest fat jar
  (151.2 MB), JVM-only Ox requires a `Future` facade adapter on Scala.js, and JDK 21+ is required.
- **TypeScript (`typescript`)**: smallest browser bundles (1.33 MB gzip, −62 % vs `ox`), typecheck in 1 s, sub-second
  start, lowest memory, one toolchain. Costs: one Node process uses one core, so the catalog is 13× and quotes 4.8× slower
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
| 2026-12-22 | TypeScript: Node 24 + Fastify + Zod + postgres.js + SolidJS ([#339](https://github.com/david-lebl/product-builder/pull/339)) | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) |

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
