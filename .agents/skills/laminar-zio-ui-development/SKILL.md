---
name: laminar-zio-ui-development
description: >
  Conventions, architecture rules, and hard-won gotchas for Laminar 17 + ZIO
  Scala.js UI work under ui/* and apps/web/*. Use when adding or modifying UI
  components, VarRef state, Loaders, themes, translations, browser boot code,
  or jsdom UI tests.
---

# Laminar + ZIO UI Development

## 1. Module & Layering Boundaries

- **`ui/kit` is domain-free:** Never depend on anything under `modules.*` (not even `modules.shared`). Contains `VarRef`, `UiRuntime`, `Loaders`, `FocusKeeper`, `InputFilter`, generic components, `KitTheme`, `AppI18n`, and `KitLabels`.
- **No showcase in UI libraries:** No `ui/*` main module may depend on `apps.runtime.showcase`. Upload ports live in `ui/files`; browser glue lives in `ui/shared/…/browser/BrowserGlue.scala` and each library's `*Boot` files.
- **Per-mode web bundles (`apps/web/*`):** Keep entrypoints tiny (~20–40 lines). Never link `apps.runtime.*` into production bundles (`storefront`, `backoffice`, `calculator`, `studio`), and never link `ui.http-client` into demo bundles (`demo`, `demo-calculator`).

## 2. Reactive State, Event Handlers & Loaders

- **State (`VarRef[A]`):** UI state holds `VarRef[A]` (`mpbuilder.ui.kit.reactive`: Airstream `Var` with ZIO `get`/`set`/`update`/`modify` and implicit conversion to `StrictSignal[A]`), calling ZIO facades directly with no bridge layer.
- **Event handlers never await network I/O:** Use `.run(program: => UIO[Unit])` and `.runWith(f: V => UIO[Unit])` via `UiRuntime.run` (executes the synchronous prefix immediately inside the DOM event so controlled inputs don't lag, and forks async work; `UIO[Unit]` rejects nested effects at compile time).
- **Async loading (`Loaders`):** Event handlers only update state; background loads observe state via `mpbuilder.ui.kit.task.Loaders` under a `Scope` so superseded loads are cancelled before the next value starts. Await loads in tests with `state.settled` / `configurator.settled`, never `sleep`.

## 3. Laminar, Airstream & CSS Gotchas

- **Never reuse a bare `child <--` modifier across remounts:** Re-wrapping a shared `child <-- signal.map(…)` in a parent region silently renders empty on every second mount. Build reusable reactive regions with `onMountInsert` / `signal.render` so each mount creates a fresh inserter.
- **Idempotent `Subscription.kill()`:** Calling `kill()` on an Airstream subscription already killed by its `Owner` throws. Always guard with `if !sub.isKilled then sub.kill()`.
- **`Var.set` transaction delay in observers:** Inside an Airstream observer, `v.set(x)` schedules a new transaction, so `v.now()` on the next line still returns the old value. Use `VarRef.updateAndGet` / compute the next value locally instead of reading `now()` right after `set`.
- **`L.*` short-name clashes:** `L.*` exports `label`, `title`, `color`, `border`, `min`, `max`, `span`, etc. Qualify clashes explicitly (`L.label`, `L.title`).
- **Flex column default:** Base CSS (`KitTheme`) makes `div`, `header`, and `section` flex **columns**. Set `flexDirection.row` explicitly for horizontal layouts.
- **Numeric inputs (`type="text"` + `InputFilter`):** Use filtered text inputs (`Digits`/`Decimal` `InputFilter`) with `FocusKeeper` rather than `type="number"` (preserves caret across re-renders and accepts `,` as decimal separator).
- **Stable modal shells while typing:** Re-render modal shells only when dialog config changes; bind text/error signals inside child nodes and read the latest `VarRef` on confirm.
- **Scoped widget CSS resets:** Wrap embedded calculator resets in zero-specificity `:where(.mp-calculator *)` (never `.mp-calculator *`, which overrides bare `button`/`input` padding).

## 4. Scala.js ES2015 & jsdom Test Pitfalls

- **ES2015 regex limit:** Never use Unicode-property regex (`\p{L}`, `\p{M}`), lookbehinds, or named groups in cross-compiled code. Use character loops (e.g., NFD `Normalizer` + `\u0300`–`\u036f` filter).
- **`UUID.randomUUID` on Scala.js:** Requires `scalajs-java-securerandom` in Scala.js dependencies.
- **jsdom constraints:** `URL.createObjectURL` does not exist in jsdom, and `scalajs-env-jsdom-nodejs` fetches external `<img>`/`<iframe>` URLs (`resources: "usable"`). Guard browser-only blob URLs in boot/browser glue and avoid live external URLs in tests.
- **Node.js + `npm ci`:** UI test suites (`ui.*.test`) run on Node + jsdom and require `npm ci` at repo root. All specs extend `mpbuilder.testkit.ZSpec` as an **`object`**.

## 5. i18n (EN & CS Fluent) & CSS Ownership

- Place every Fluent key and CSS rule in the **lowest** UI library whose components use it (`kit` → `shared` → `configurator` → `storefront` / `calculator`; `backoffice` and `studio` sit on `shared`).
- Keep EN and CS complete with zero missing-key markers (`‹` / `›`). Always run `./mill ui.e2e.test` (`TranslationBundlesSpec`).

## 6. Verification

```bash
./mill verifyDeps
./mill ui.kit.test               # or ui.shared / ui.configurator / ui.storefront / ui.calculator / ui.backoffice / ui.studio (.test)
./mill ui.e2e.test               # cross-app flows + EN/CS bundle parity
./mill 'apps.web._.fastLinkJS'   # catches Scala.js linking issues across all 6 bundles
```
