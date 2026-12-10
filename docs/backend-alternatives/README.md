# Backend Alternatives

The backend has been written on more than one effect / library stack. `develop` carries one of them; each
**alternative** is the same platform (same bounded contexts, BFFs, URLs, features and UI) with the backend on a
different stack. It lives on a long-lived branch named `<stack>-backend`. This folder documents and compares them,
so the platform can move to another stack, or try a new one (cats-effect, Ox, …), from facts rather than memory.

## Alternatives

| Branch | Stack | Status | Based on `develop` @ | Details | Library findings |
|---|---|---|---|---|---|
| [`kyo-backend`](https://github.com/david-lebl/product-builder/tree/kyo-backend) | Kyo 1.0.0-RC7 (kyo-http, kyo-sql, kyo-schema, kyo-test) | **On `develop`** | `6024fb4a` | [kyo-backend.md](kyo-backend.md) | [kyo-ecosystem-findings.md](../analysis/kyo-ecosystem-findings.md) |
| [`zio-backend`](https://github.com/david-lebl/product-builder/tree/zio-backend) | ZIO 2 (zio-http, Magnum, jsoniter-scala, ZIO Test) | Alternative, complete (PRs #306, #307) | `6024fb4a` | [zio-backend.md](zio-backend.md) | [zio-ecosystem-findings.md](../analysis/zio-ecosystem-findings.md) |

Comparison: **[benchmarks.md](benchmarks.md)**: throughput, latency, start-up, memory, build, artifact and bundle
sizes, measured on the same machine with the same scripts (`scripts/backend-bench/`).

In short (2026-12-10):
- **Kyo**: one effect system from UI to database, the fastest framework path and start-up, but the most memory,
  slower uploads, a 33 MB OpenAPI document and a pre-1.0 ecosystem.
- **ZIO + jsoniter**: about 65 % more catalog throughput, 2.4× faster uploads, about 30 % less memory and smaller
  bundles, but a second effect system in the browser (bridged with kyo-zio) and slower start-up and tests.

### History

| Period | Backend | Where |
|---|---|---|
| until 2026-11-24 | ZIO + Tapir + ZIO HTTP + Magnum + Flyway + jsoniter-scala | `develop` up to `32395dd2` (before #159), older module layout; not maintained |
| since 2026-11-24 | Kyo ([#159](https://github.com/david-lebl/product-builder/pull/159)) | `develop`, snapshot `kyo-backend` |
| 2026-12-10 | ZIO-native rewrite of the Kyo backend (#306, #307) | `zio-backend` |

## Rules

- **Scope**: only the backend stack changes: effects, persistence, HTTP, JSON, test framework and server mains.
  Domain logic, module layout (`./mill verifyDeps`), URLs and error semantics stay the same, so the alternatives
  are comparable. The UI may stay on its own stack and bridge to the facades (as `zio-backend` does with kyo-zio).
- **Done means green**: all tests passing (no fewer test cases than `develop`), `verifyDeps`, scalafmt, and every
  web bundle linking.
- **Branch**: `<stack>-backend` (`kyo-backend`, `zio-backend`, `ce-backend`, …), pushed, with its own `CLAUDE.md`
  describing that stack's conventions. Work happens in PRs against the alternative branch, or as stacked PRs
  while it is being built.
- **Snapshots**: an alternative is not kept in sync with `develop` automatically. Each page records the
  `develop` commit it is based on; refreshing means merging `develop` in and porting the new backend code.
- **Whatever is on `develop`** also has a `<stack>-backend` branch, kept up to date before `develop` switches away.

## Adding an alternative

1. Branch from `develop` as `<stack>-backend`, port the backend, keep the rules above.
2. Record library bugs, footguns and gaps as you go in `docs/analysis/<stack>-ecosystem-findings.md`, in the
   format of the existing two (numbered entries, a kind tag, impact, workaround, upstream suggestion).
3. Measure it against what is on `develop` (and ideally the other alternatives) **in one session**, following
   [benchmarks.md § Method](benchmarks.md#method), and add a column to its tables.
4. On `develop`: add `<stack>-backend.md` here (stack, achievements, differences visible from outside, costs,
   how to refresh), a row in the table above, and a line in the root `README.md`.

## Moving `develop` to an alternative

1. Bring the current stack's `<stack>-backend` branch up to the last `develop` commit on that stack.
2. Merge `develop` into the alternative and port what changed since its base commit.
3. Merge the alternative into `develop` (or replace `develop`'s backend with it), then update the
   **Status** column, the root `README.md` and `CLAUDE.md`.
