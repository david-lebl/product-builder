# UI Alternatives

The frontend (`ui/*` libraries and the `apps/web/*` bundles) on different UI stacks. General rules, naming and the
process are in [../README.md](../README.md).

| Branch | Stack | Status | Based on `develop` @ | Details | Library findings |
|---|---|---|---|---|---|
| [`kyo-ui`](https://github.com/david-lebl/product-builder/tree/kyo-ui) | Kyo UI 1.0.0-RC7 (kyo-ui, kyo-i18n), JVM render tests | **On `develop`** | `964c4376` | [kyo-ui.md](kyo-ui.md) | [kyo-ecosystem-findings.md](../../analysis/kyo-ecosystem-findings.md) #21, #23–#28 |
| [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) | Laminar 17.2.1 (Airstream), Kyo effects for the facades, Node + jsdom tests | Alternative, complete (PR #310) | `6024fb4a` | [laminar-ui.md](laminar-ui.md) | [laminar-ecosystem-findings.md](../../analysis/laminar-ecosystem-findings.md) |
| `cats-backend` follow-up (`refactor/laminar-cats-effect`) | `laminar-ui` with its state workflows on cats-effect `IO` (no Kyo anywhere), over the `cats-backend` facades | Combination, complete | `75d16fd9` (+ #314) | [cats-backend.md](../backend/cats-backend.md#follow-up-the-laminar-ui-on-cats-effect-no-kyo-left) | [typelevel-ecosystem-findings.md](../../analysis/typelevel-ecosystem-findings.md) #17–#20 |

Comparison: **[comparison.md](comparison.md)**: bundle sizes, link, compile and test times, code size, measured on
the same machine in one session.

In short (2026-12-10):
- **Kyo UI**: one effect system from the UI to the database, typed styles and JVM tests without Node, but a single
  event queue per page that freezes on slow handlers, HTML re-rendering quirks, larger bundles and a pre-1.0 library.
- **Laminar**: a mature library with precise DOM updates, 19–32 % smaller bundles, faster clean builds and tests on
  the real Scala.js runtime, but two reactive models joined by a kit bridge, untyped CSS strings and Node + jsdom
  as a test prerequisite.

## Scope of a UI alternative

- **Changes:** the `ui/*` libraries (views, state, kit, themes, i18n plumbing, browser glue), the `apps/web/*`
  entrypoints, the UI parts of `build.mill` / `ui/package.mill`, the UI test harness, CI steps the UI tests need,
  and the docs describing them.
- **Stays the same:** everything under `modules/`, `platform/` and `apps/{runtime,server}` (domain, BFF contracts and
  facades, HTTP API, backend); hash routes and URLs; the CSS output and class names (the look); the Fluent bundles'
  keys and EN/CS copy; and the module rules of `./mill verifyDeps` (`ui/kit` domain-free, no `ui/*` main module on
  `apps.runtime.showcase`, …).
- **Tests:** every UI scenario is ported (kit, storefront, calculator, backoffice, studio, e2e), even when the test
  harness changes (JVM rendering → Node + jsdom).
- **Bridge, if needed:** the facades are Kyo (`A < Async`) on `develop`. A UI stack with its own effect or state
  model bridges to them in the kit (`state` / `task` / `dsl`), not in views.

## History

| Period | UI | Where |
|---|---|---|
| 2026-02-15 – 2026-11-25 | Laminar (first UI, [#1](https://github.com/david-lebl/product-builder/pull/1)) over the ZIO-era backend | `develop` before #157, older module layout; not maintained |
| since 2026-11-25 | Kyo UI ([#157](https://github.com/david-lebl/product-builder/pull/157), Design Studio [#168](https://github.com/david-lebl/product-builder/pull/168)) | `develop`, snapshot `kyo-ui` |
| 2026-12-10 | Laminar rewrite of the Kyo UI ([#310](https://github.com/david-lebl/product-builder/pull/310)) | `laminar-ui` |

## Candidates

Stacks worth trying next, each as `<stack>-ui`: **Tyrian** (Elm architecture, cats-effect), **Calico** (Typelevel,
fs2 + cats-effect), **scalajs-react** / **Slinky** (React), **Outwatch**. Note what each needs to bridge to the facades:
an Elm-style or cats-effect UI must run Kyo effects from its own runtime, the way `laminar-ui` does from Airstream.
