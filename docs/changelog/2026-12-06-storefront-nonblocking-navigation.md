# 2026-12-06 — Non-Blocking Storefront Navigation

**PR:** perf/storefront-nonblocking-navigation
**Author:** Claude (agent)
**Type:** bugfix

## Summary

Against the real HTTP backend, opening a product detail page froze all further navigation for seconds. Kyo UI's
DOM backend runs every event handler on one sequential drain fiber, and `navigate` awaited every preset quote and
then every price matrix one after another. Event handlers in the storefront and the configurator now only update
state; network loads run in latest-wins background fibers whose superseded results are dropped.

## Changes Made

- **New** `modules/ui-core/.../ui/task/BackgroundTasks.scala` — keyed latest-wins background slots: `start(key)(run => …)`
  forks and returns at once, interrupts the key's previous run; `run.publish(...)` only writes while the run is still
  the latest; `cancel(key)`; `settled` awaits all in-flight runs (tests). Escaped errors are logged.
- `AppState.scala` (`StorefrontState`):
  - `navigate` sets the route and returns; route data (`RouteData` slot) loads in the background, and a newer
    navigation supersedes the previous route's load (non-data routes cancel it).
  - `refreshPresetQuotes` marks presets `Loading` synchronously, then prices them **concurrently** (4 at a time),
    publishing each quote as it arrives; price matrices follow (also 4 at a time), each published individually.
    A quote is only stored if the shopper has not since picked another quantity / speed for that preset.
  - `setPresetQuantityAndSpeed` re-prices in its own `PresetQuote(presetId)` slot.
  - `refreshCatalog`, `refreshOrders` are now `Unit < Sync` and run in `Catalog` / `Orders` slots; language,
    currency, sign-in / sign-out and catalog refresh reload the current route's data via `reloadRouteData`;
    checkout prefill / preview after a session change run in the background too.
  - `StorefrontState.init` no longer awaits route data (product-detail quotes, account orders) before the UI mounts.
  - New `settled` awaits all storefront + configurator background loads.
- `ConfiguratorState.scala`: `recompute` (capabilities, finish pruning, live quote) runs in a `Quote` slot and the
  price matrix in a `Matrix` slot; the matrix-key stale guard is kept. Finish pruning only applies if the draft's
  components are unchanged. Shared `quoteStatusOf` / `matrixStatusOf` turn failures and panics into `Failed`.
  New `settled`.
- Tests: `BackgroundTasksSpec` (returns immediately, superseded / cancelled runs cannot publish, failures are
  contained); `StorefrontUiSpec` — new test with a gated facade proving navigation returns while a product's quotes
  are held and that the superseded page's late results don't overwrite the newer page; existing tests await
  `settled` where they assert loaded data.
- Docs: troubleshooting entry on the Kyo UI single event drain; CLAUDE.md rule "event handlers never await network I/O".

## Decisions & Rationale

- One generic keyed helper instead of ad-hoc fibers: interruption saves bandwidth, the generation guard makes
  correctness independent of whether interruption lands in time.
- Quotes before matrices: quotes are above the fold; matrices are heavier and below.
- Actions whose result the handler needs (add to cart, sign in, uploads, checkout session creation) still await
  their own call; only follow-up reloads were moved to the background.

## Follow-up Items

- [ ] `BackofficeState.navigate` / `refreshRoute` (ui-admin-core) awaits route loads in the handler — same pattern.
- [ ] `CheckoutSession.init` (navigating to checkout) still awaits `getCheckoutOptions` in the handler.
