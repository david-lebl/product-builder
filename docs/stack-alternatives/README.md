# Stack Alternatives

The platform has been built on more than one technology stack. `develop` carries one stack per **layer** (backend,
UI, …). An **alternative** is the same platform (same bounded contexts, BFF contracts, URLs, features, copy and
look) with **one layer** rewritten on a different stack. It lives on a long-lived branch named
`<stack>-<layer>`.

This folder documents and compares the alternatives, so that we can:
- move `develop` to another stack, or try a new one (cats-effect, Ox, Tyrian, Calico, …), from facts rather than
  memory;
- feed what we learn back to the open-source libraries. Every rewrite records the library bugs, footguns and gaps it
  hit in a findings document, written so it can become an upstream issue.

## All alternatives

| Layer | Branch | Stack | Status | Details |
|---|---|---|---|---|
| backend | [`kyo-backend`](https://github.com/david-lebl/product-builder/tree/kyo-backend) | Kyo 1.0.0-RC7 (kyo-http, kyo-sql, kyo-schema, kyo-test) | **On `develop`** | [backend/kyo-backend.md](backend/kyo-backend.md) |
| backend | [`zio-backend`](https://github.com/david-lebl/product-builder/tree/zio-backend) | ZIO 2 (zio-http, Magnum, jsoniter-scala, ZIO Test) | Alternative, complete | [backend/zio-backend.md](backend/zio-backend.md) |
| backend | [`cats-backend`](https://github.com/david-lebl/product-builder/tree/cats-backend) | cats-effect 3 (http4s + Tapir, Doobie, circe, fs2, munit) | Alternative, complete | [backend/cats-backend.md](backend/cats-backend.md) |
| ui | [`kyo-ui`](https://github.com/david-lebl/product-builder/tree/kyo-ui) | Kyo UI 1.0.0-RC7 (kyo-ui, kyo-i18n), JVM render tests | **On `develop`** | [ui/kyo-ui.md](ui/kyo-ui.md) |
| ui | [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) | Laminar 17.2.1 (Airstream), Kyo effects for the facades, Node + jsdom tests | Alternative, complete | [ui/laminar-ui.md](ui/laminar-ui.md) |

Per layer: **[backend/](backend/README.md)** (scope, summary, history, [benchmarks](backend/benchmarks.md)) and
**[ui/](ui/README.md)** (scope, summary, history, [comparison](ui/comparison.md)).

## Library findings

One document per library ecosystem, wherever it was used. Each is a numbered list of entries with a kind tag
(**Bug**, **Footgun**, **Gap**, **Perf**, **DX**), the impact on us, a workaround and an upstream suggestion, followed
by what worked well:

| Ecosystem | Document | Found in |
|---|---|---|
| Kyo (core, kyo-http, kyo-sql, kyo-schema, kyo-test, kyo-ui, kyo-i18n, kyo-zio) | [analysis/kyo-ecosystem-findings.md](../analysis/kyo-ecosystem-findings.md) | `develop`, `kyo-backend`, `kyo-ui`, `zio-backend` (kyo-zio) |
| ZIO (zio-http, zio-schema, jsoniter-scala, Magnum, Testcontainers) | [analysis/zio-ecosystem-findings.md](../analysis/zio-ecosystem-findings.md) | `zio-backend` |
| Typelevel (cats-effect, fs2, circe, Doobie, http4s Ember, Tapir, munit, Testcontainers) | [analysis/typelevel-ecosystem-findings.md](../analysis/typelevel-ecosystem-findings.md) | `cats-backend` |
| Laminar (Laminar, Airstream, scalajs-env-jsdom-nodejs, jsdom) | [analysis/laminar-ecosystem-findings.md](../analysis/laminar-ecosystem-findings.md) | `laminar-ui` |

## Rules

- **One layer per alternative.** Only that layer's stack changes. Domain logic, the BFF contracts (`01-c-api`),
  module layout (`./mill verifyDeps`), URLs, error semantics, UI copy (EN & CS) and look stay the same, so the
  alternatives are comparable. A layer may bridge to the other layers' stack where they meet (`zio-backend` calls
  from the Kyo UI through kyo-zio; `laminar-ui` calls the Kyo facades from Airstream state). Each layer's README
  says exactly what is in scope.
- **Done means green.** All tests pass (no fewer test cases than `develop`, ported where the test framework
  changes), plus `verifyDeps`, scalafmt and every web bundle linking.
- **Branch**: `<stack>-<layer>` (`zio-backend`, `cats-backend`, `laminar-ui`, `tyrian-ui`, …), pushed, with its own
  `CLAUDE.md` describing that stack's conventions. Work happens in PRs against the alternative branch, or as stacked
  PRs while it is being built.
- **Snapshots.** An alternative is not kept in sync with `develop` automatically. Each page records the `develop`
  commit it is based on; refreshing means merging `develop` in and porting the new code of that layer.
- **Whatever is on `develop`** also has a `<stack>-<layer>` branch (`kyo-backend`, `kyo-ui`), brought up to date
  before `develop` switches away, so every stack keeps every feature built on it.
- **Combinations** (for example `zio-backend` + `laminar-ui`) are not maintained branches. To try one, merge the two
  alternatives into a throw-away branch; record what you learn on both pages.

## Adding an alternative

1. Branch from `develop` as `<stack>-<layer>` and port the layer, following the rules above.
2. Record library bugs, footguns and gaps as you go in `docs/analysis/<ecosystem>-ecosystem-findings.md`: add to the
   existing document for that ecosystem, or create one in the same format.
3. Compare it with what is on `develop` (and ideally the other alternatives) **in one session on one machine**,
   using that layer's method ([backend benchmarks](backend/benchmarks.md#method), [UI comparison](ui/comparison.md#method)),
   and add a column to its tables.
4. On `develop`: add `<layer>/<stack>-<layer>.md` (stack, what was achieved, benefits, differences visible from
   outside, costs, how to refresh), a row in the tables above and in the layer's README, and a line in the root
   `README.md`. A new layer gets its own folder and README.

Each `<stack>-<layer>.md` page follows the same outline, so pages can be read side by side: a header table (branch,
base commit, status, PRs, findings), *Stack*, *What was achieved*, *Benefits*, *Costs and risks*, *Differences
visible from outside*, *Keeping this alternative alive*.

## Moving `develop` to an alternative

1. Bring the current stack's `<stack>-<layer>` branch up to the last `develop` commit on that stack.
2. Merge `develop` into the alternative and port what changed since its base commit.
3. Merge the alternative into `develop`, then update the **Status** columns, the root `README.md` and `CLAUDE.md`.
