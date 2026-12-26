---
name: laminar-cats-ui-development
description: >
  Conventions, architecture rules, and hard-won gotchas for Laminar 17 +
  cats-effect Scala.js UI work under ui/* and apps/web/*. Use when adding or
  modifying UI components, reactive state, Loaders, themes, translations,
  browser boot code, or jsdom UI tests.
---

# Laminar + cats-effect UI Development

## 1. Module & Layering Boundaries

- **`ui/kit` is domain-free:** Never depend on anything under `modules.*` (not even `modules.shared`). Contains kit DSL/state/loaders (`ui/kit/…/kit/{dsl,state,task}/`), generic components, `KitTheme`, `AppI18n`, and `KitLabels`.
- **No showcase in UI libraries:** No `ui/*` main module may depend on `apps.runtime.showcase`.
- **DOM access isolation:** Views use Laminar only. Direct `org.scalajs.dom` / browser APIs (clipboard, `localStorage`, `window.location.hash`, `mailto:`, IndexedDB) live in `ui/browser`, the libraries' `*Boot` / `DesignStudioFrame` files, and `mpbuilder.editor.browser`, passed to views as callbacks or `ui/ports` ports.
- **Per-mode web bundles (`apps/web/*`):** Keep entrypoints tiny (~20–40 lines). Never link `apps.runtime.*` into production bundles (`storefront`, `backoffice`, `calculator`, `studio`), and never link `ui.http-client` into demo bundles (`demo`, `demo-calculator`).

## 2. Reactive State, Event Handlers & Loaders

- **Event handlers never await network I/O:** Handlers only update state via `onClick.run(…)` / `runWith` (`Run.handle` executes the synchronous prefix via `syncStep` inside the DOM event so controlled inputs don't lag, and forks async work). `onClick.run`, `runWith`, and `Run.fork` reject nested `IO[IO[…]]` at compile time.
- **Async loading (`Loaders`):** Background loads observe state via `mpbuilder.ui.kit.task.Loaders` (`latest` / `observe` / `latestEach`, each a `Resource`). Each key change closes the previous scope (cancelling superseded loads) before starting the next. Page and test lifetimes are `Resource`s (`StorefrontState.init`, `BackofficeState.init`, `ConfiguratorController.init`); hold them with `.scoped` in `CESpec` and await loads with `state.settled` / `configurator.settled` — never `sleep`.
- **Mixed pure/effect branches:** Use `IO.pure` / `IO.unit`. `-Wvalue-discard` is an error in UI modules too.

## 3. Laminar, Airstream & CSS Gotchas

- **Never reuse a bare `child <--` modifier across remounts:** Re-wrapping a shared `child <-- signal.map(…)` in a parent region silently renders empty on every second mount. Always build reactive regions with `signal.render` / `onMountInsert` so each mount gets a fresh inserter.
- **Duration import clash:** Import `scala.concurrent.duration.DurationInt`, **never** `scala.concurrent.duration.*` — its `span` value makes Laminar's `span(…)` ambiguous.
- **Idempotent `Subscription.kill()`:** Calling `kill()` on an Airstream subscription already killed by its `Owner` throws. Always guard with `if !sub.isKilled then sub.kill()`.
- **`Var.set` transaction delay in observers:** Inside an Airstream observer, `v.set(x)` schedules a new transaction, so `v.now()` on the next line still returns the old value. Compute the next value locally instead of reading `now()` right after `set`.
- **`L.*` short-name clashes:** Qualify clashes explicitly (`L.label`, `L.title`, `L.span`).
- **Flex column default:** Base CSS (`KitTheme.baseCss`) makes `div`, `header`, and `section` flex **columns**. Set `flex-direction: row` explicitly for horizontal layouts.
- **Numeric inputs (`NumberField`):** Use the kit's `NumberField` (and `form.NumberBinding` when a controller owns the number) instead of raw `type="number"` inputs (preserves caret across re-renders and accepts `,` as decimal separator).
- **Stable modal shells while typing:** Re-render modal shells only when dialog config changes; bind text/error signals inside child nodes and read the latest ref on confirm.
- **Scoped widget CSS resets:** Wrap embedded calculator resets in zero-specificity `:where(.mp-calculator *)` (never `.mp-calculator *`, which overrides bare `button`/`input` padding).

## 4. Scala.js ES2015 & jsdom Test Pitfalls

- **ES2015 regex limit:** Never use Unicode-property regex (`\p{L}`, `\p{M}`), lookbehinds, or named groups in cross-compiled code. Use character loops (e.g., NFD `Normalizer` + `\u0300`–`\u036f` filter).
- **`UUID.randomUUID` on Scala.js:** Requires `scalajs-java-securerandom` in Scala.js dependencies.
- **jsdom constraints:** `URL.createObjectURL` does not exist in jsdom, and `scalajs-env-jsdom-nodejs` fetches external `<img>`/`<iframe>` URLs (`resources: "usable"`). Guard browser-only blob URLs in boot/browser glue and avoid live external URLs in tests.
- **Node.js 22+ & `npm ci`:** UI test suites (`ui.*.test`) run on Node + jsdom and require `npm ci` at repo root.

## 5. i18n (EN & CS Fluent) & CSS Ownership

- Place every Fluent key and CSS rule in the **lowest** UI library whose components use it (`kit` → `shared` → `configurator` → `storefront` / `calculator`; `backoffice` and `studio` sit on `shared`).
- Keep EN and CS complete with zero missing-key markers (`‹` / `›`). Always run `./mill ui.e2e.test` (`TranslationBundlesSpec`).

## 6. Verification

```bash
./mill verifyDeps
./mill ui.kit.test               # or ui.storefront / ui.calculator / ui.backoffice / ui.studio (.test)
./mill ui.e2e.test               # cross-app flows + EN/CS bundle parity
./mill 'apps.web._.fastLinkJS'   # catches Scala.js linking issues across all 7 bundles
```
