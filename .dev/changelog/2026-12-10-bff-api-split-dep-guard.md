# 2026-12-10 — Split BFF Contracts (`01-c-api`) from Implementations + `verifyDeps` Guard

**PR:** refactor/bff-api-split-dep-guard (PR 6/6 of [module-layout-restructure.md](../analysis/module-layout-restructure.md))
**Author:** Claude (agent)
**Type:** refactoring

## Summary

Each BFF (`modules/storefront`, `modules/backoffice`) is now split into a contract module and an implementation module.

- `01-c-api` holds the facade trait and its models.
- `01-c-core` holds `*FacadeLive`.

Everything that only *calls* a facade depends on the contract: all `ui/*` libraries, `01-i-http-api`, `02-i-http` and `ui/http-client`. Only the composition root (`apps/runtime/wiring` `AppAssembly`) sees the implementation.

A new root command, `./mill verifyDeps`, checks the module graph against the layering rules of the restructure plan (§4). It runs in CI before compilation.

## Changes Made

- **`modules/storefront/01-c-api`** (new, JVM + JS):
  - `StorefrontFacade.scala`: the trait only.
  - `StorefrontModels.scala` (moved): `StorefrontError`, `PriceMatrixTiers`, `ChargeFormatter`, checkout commands, …
- **`modules/storefront/01-c-core`**:
  - `StorefrontFacadeLive.scala`: the class + `object StorefrontFacadeLive { def make(...) }`.
  - `StorefrontTranslators` and `CurrencyConversionService` / `ExchangeRateProvider` stay here.
  - Depends only on `01-c-api`, which brings in the context cores.
- **`modules/backoffice/01-c-api`** (new, JVM + JS): `BackofficeFacade.scala` (the trait) and `BackofficeModels.scala`.
- **`modules/backoffice/01-c-core`**: `BackofficeFacadeLive.scala` (+ `BackofficeFacadeLive.make`).
- **Re-pointed to `01-c-api`**:
  - `01-i-http-api` (both BFFs). `02-i-http` reaches it through `01-i-http-api`; routes only need the trait.
  - `ui.shared` and `ui.backoffice`. Every other `ui/*` module, and `ui.http-client`, reaches it through them.
  - `apps/runtime/wiring` is now the only module that depends on a BFF `01-c-core`.
- **Deleted**: the empty `test` modules of both BFF `01-c-core`s. The facade specs are full-graph tests and live in `apps/runtime/showcase`.
- **`build.mill`**: `verifyDeps` command, plus `bffNames` and `crossContextAdapterDeps` (rule-2 exceptions).
- **`.github/workflows/ci.yml`**: a "Verify module dependency rules" step runs before "Compile".
- **Docs**: CLAUDE.md (commands, dependency table, BFF bullets, Key Paths), README layout tree, restructure plan (status, §4 rules and diagram, §10 done + §10.1 deviations), `docs/INDEX.md`, the roadmap link to `StorefrontFacade.scala`.

### Rules enforced by `verifyDeps`

Only main modules are checked; test modules are exempt. Each failure prints the dependency path, for example `[5: …] apps.web.storefront → apps.runtime.showcase.js`.

| # | Rule |
|---|---|
| 1 | A context `01-c-core` depends only on `modules.shared` (transitively). |
| 2 | A context `02-*` directly depends only on its own context, `modules.shared`, `modules.json` and `platform`. The one listed exception: `notifications.02-i-events` → `ordering` / `artwork` cores. Transitively, it never reaches another context's adapter, `ui.*` or `apps.*`. |
| 3 | A BFF `01-c-api` depends only on `modules.shared` and context cores. Outside `apps.*`, nothing depends on a BFF `01-c-core`. |
| 4 | `ui.*` never depends on a BFF `01-c-core`, a `02-o-*` / `02-i-http` adapter or `apps.*`. Only `ui.http-client` sees `01-i-http-api`. `ui.kit` depends on no `modules.*`. |
| 5 | `apps.web.{storefront,backoffice,calculator,studio}` never depend on `apps.runtime.*`. |
| 6 | `apps.web.demo*` never depend on `ui.http-client`. |
| 7 | `apps.server.prod` never depends on `apps.runtime.showcase` / `demo-data`. |

## Breaking Changes

- `StorefrontFacade.make` → `StorefrontFacadeLive.make`, and `BackofficeFacade.make` → `BackofficeFacadeLive.make` (in `01-c-core`). The trait companions are gone.
- New Mill modules `modules.{storefront,backoffice}.01-c-api.{jvm,js}`. A module that needs only the facade type must depend on `01-c-api`; depending on `01-c-core` from outside `apps/` now fails `verifyDeps`.
- `modules.{storefront,backoffice}.01-c-core.jvm.test` no longer exists. It had no sources.

## Decisions & Rationale

- **The factory moved to `*FacadeLive`** rather than staying on the trait companion. Otherwise `01-c-api` would have to see the implementation. It also means nothing outside `apps/` can build a facade.
- **`StorefrontTranslators` and `CurrencyConversionService` stay in `01-c-core`.** Only the implementation and composition tests use them, and no UI does. `ExchangeRateProvider` is the implementation's outbound port.
- **The guard is a plain Mill command over `moduleInternal.modules`**, not a compile-time trick, so a violation names the full path. When a module breaks a rule only through a dependency that already breaks it, only the root cause is reported.
- **Rule 2 checks direct deps against an explicit exception map.** Transitive deps of every adapter include all cores through `modules.json`, so a transitive check would be meaningless. Adding a cross-context adapter dependency therefore means editing `crossContextAdapterDeps`.
- **`apps.web.studio` is under rule 5.** It is a production bundle (HTTP sync) on both sites and has never needed the runtime.

## Verification

- `./mill __.compile` and `./mill __.test` (incl. the PostgreSQL contract suites via kyo-pod): green.
- `./mill verifyDeps` passes (108 main modules). Temporarily added forbidden deps were each reported, then reverted:
  - `apps.web.storefront → apps.runtime.showcase`
  - `ui.kit → storefront.01-c-core`
  - `apps.web.demo → ui.http-client`
  - `apps.server.prod → showcase`
  - `catalog.01-c-core → pricing.01-c-core`
  - `catalog.02-o-db → customers.02-o-db`
  - `storefront.02-i-http → storefront.01-c-core`
- `fastLinkJS` of every `apps.web.*` bundle, one per Mill command.
- `apps.web.storefront` `fullLinkJS`: 8,188,964 B raw (8.19 MB, unchanged vs. the 8.19 MB before the split), 1,363,341 B gzip -9.

## Follow-up Items

- [ ] §9.1 codec footprint (next iteration of the restructure).
