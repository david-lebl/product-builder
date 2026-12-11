# Backend Alternatives

The backend on different effect / library stacks. General rules, naming and the process are in
[../README.md](../README.md).

| Branch | Stack | Status | Based on `develop` @ | Details | Library findings |
|---|---|---|---|---|---|
| [`kyo-backend`](https://github.com/david-lebl/product-builder/tree/kyo-backend) | Kyo 1.0.0-RC7 (kyo-http, kyo-sql, kyo-schema, kyo-test) | **On `develop`** | `6024fb4a` | [kyo-backend.md](kyo-backend.md) | [kyo-ecosystem-findings.md](../../analysis/kyo-ecosystem-findings.md) |
| [`zio-backend`](https://github.com/david-lebl/product-builder/tree/zio-backend) | ZIO 2 (zio-http, Magnum, jsoniter-scala, ZIO Test) | Alternative, complete (PRs #306, #307) | `6024fb4a` | [zio-backend.md](zio-backend.md) | [zio-ecosystem-findings.md](../../analysis/zio-ecosystem-findings.md) |
| [`cats-backend`](https://github.com/david-lebl/product-builder/tree/cats-backend) | cats-effect 3 (http4s + Tapir, Doobie, circe, fs2, munit) | Alternative, complete | `75d16fd9` | [cats-backend.md](cats-backend.md) | [typelevel-ecosystem-findings.md](../../analysis/typelevel-ecosystem-findings.md) |

Comparison: **[benchmarks.md](benchmarks.md)**: throughput, latency, start-up, memory, build, artifact and bundle
sizes, measured on the same machine with the same scripts (`scripts/backend-bench/`).

In short (2026-12-10):
- **Kyo**: one effect system from UI to database, the fastest framework path and start-up, but the most memory,
  slower uploads, a 33 MB OpenAPI document and a pre-1.0 ecosystem.
- **ZIO + jsoniter**: about 65 % more catalog throughput, 2.4× faster uploads, about 30 % less memory and smaller
  bundles, but a second effect system in the browser (bridged with kyo-zio) and slower start-up and tests.
- **cats-effect** (2026-12-11): the fastest uploads (as ZIO), idle memory as low as ZIO's, the smallest browser
  bundles and OpenAPI document (every route, via Tapir), a mainstream stable ecosystem; but circe JSON makes the
  catalog 44 % slower than Kyo (3.6× slower than ZIO + jsoniter), `/healthz` 20 % slower, the largest server jar,
  `EitherT` ceremony for typed errors, a hand-written Kyo ↔ cats-effect bridge in the browser, and Ember defaults
  that need care for uploads.

## History

| Period | Backend | Where |
|---|---|---|
| until 2026-11-24 | ZIO + Tapir + ZIO HTTP + Magnum + Flyway + jsoniter-scala | `develop` up to `32395dd2` (before #159), older module layout; not maintained |
| since 2026-11-24 | Kyo ([#159](https://github.com/david-lebl/product-builder/pull/159)) | `develop`, snapshot `kyo-backend` |
| 2026-12-10 | ZIO-native rewrite of the Kyo backend (#306, #307) | `zio-backend` |
| 2026-12-11 | cats-effect rewrite of the Kyo backend | `cats-backend` |

## Scope of a backend alternative

- **Changes:** effects, persistence, HTTP, JSON, the test framework and server mains, in the context cores and
  adapters, the BFF facades, `platform` and `apps/{runtime,server}`.
- **Stays the same:** domain logic, module layout (`./mill verifyDeps`), URLs and error semantics. The UI stays on
  `develop`'s UI stack and bridges to the facades if their effect type changes (as `zio-backend` does with kyo-zio).
- **Measured with** [benchmarks.md](benchmarks.md) and the scripts in `scripts/backend-bench/`.

## Candidates

Ox (direct style, Tapir), Skunk instead of Doobie on `cats-backend`, each as `<stack>-backend`.
