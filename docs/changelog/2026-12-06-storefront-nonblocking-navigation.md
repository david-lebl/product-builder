# 2026-12-06 — Non-Blocking Storefront Navigation

**PR:** perf/storefront-nonblocking-navigation
**Author:** Claude (agent)
**Type:** bugfix

## Summary

Against the real HTTP backend, opening a product detail page froze all further navigation for seconds. Kyo UI's
DOM backend runs every event handler on one sequential drain fiber, and `navigate` awaited every preset quote and
then every price matrix one after another. Event handlers in the storefront and the configurator now only set
state; loads *observe* that state on Kyo's structured concurrency (`Signal.observe` + scoped `Fiber.init`), so a
newer state interrupts the load of the older one.

## Changes Made

- **New** `modules/ui-core/.../ui/task/Loaders.scala` — loads derived from signals:
  - `observe(key)(setup)` runs `Signal.observe` on a scoped `Fiber.init`: each key value gets a fresh `Scope`, which
    Kyo closes (interrupting what was forked in it and awaiting it) before the next value is set up;
  - `latest(key)(load)` forks one load per key value; `fork(load)` forks in the current `Scope`; `spawn(load)` starts
    a one-off load from a handler;
  - `settled` waits until every observer has seen its key's current value and every load has finished (tests).
    Escaped errors are logged.
- `AppState.scala` (`StorefrontState`):
  - `navigate` / `setLanguage` / `setCurrency` / `completeAuth` / `signOut` only set state. `init` starts three
    loaders under the caller's `Scope` (now `StorefrontState < (Async & Scope)`): the catalog (on `refreshCatalog`),
    the shown route's data (keyed by route, currency, session, language and catalog revision) and the signed-in
    customer's orders (on `refreshOrders` and session changes).
  - Product detail: every preset gets its own loader keyed by its quick-start (quantity, speed), so picking a
    quantity re-prices just that preset and supersedes its quote still in flight; quotes run 4 at a time (a scoped
    `Meter`), and the price matrices (also 4 at a time) start once every preset has a first quote. All of it lives in
    the route value's `Scope`: leaving the page or changing the currency stops it. The out-of-order quote guard is
    gone — interruption makes it unnecessary.
  - `StorefrontState.init` no longer awaits route data before the UI mounts. Removed `refreshPresetQuotes`.
- `ConfiguratorState.scala`: `recompute` is gone. The live quote (capabilities, finish pruning, quote) is a loader
  keyed by the draft's pricing inputs, display currency, session, language and catalog revision — tab switches and
  artwork uploads don't re-price; the price matrix loads while its popup is open, keyed by everything but quantity &
  speed, and keeps a loaded matrix. `ConfiguratorController.init` and `CalculatorView.render` now need a `Scope`.
- Tests: `LoadersSpec` (a key change interrupts the in-flight load so it never publishes, loads die with their
  `Scope`, nested loads stop with their parent value, failures are contained); `StorefrontUiSpec` — gated facade test
  proving navigation returns while a product's quotes are held and the superseded page's late results don't
  overwrite the newer page; tests await `settled` where they assert loaded data.
- Docs: troubleshooting entry on the Kyo UI single event drain; CLAUDE.md rule "event handlers never await network I/O".

## Decisions & Rationale

- Kyo already provides "switch with resources" (`Signal.observe` closes the previous value's `Scope`) and scoped
  fibers, so cancellation and lifetimes are Kyo's; `Loaders` only adds error logging and `settled` for tests.
- Loads are a function of state rather than imperative calls from handlers: whatever changes the state (a click,
  a hash change, sign-in) reloads exactly what depends on it.
- Quotes before matrices: quotes are above the fold; matrices are heavier and below.
- Actions whose result the handler needs (add to cart, sign in, uploads, checkout session creation) still await
  their own call; only follow-up loads moved to the background.

## Follow-up Items

- [ ] `BackofficeState.navigate` / `refreshRoute` (ui-admin-core) awaits route loads in the handler — same pattern.
- [ ] `CheckoutSession.init` (navigating to checkout) still awaits `getCheckoutOptions` in the handler.
