---
name: kyo-ui-development
description: >
  Conventions, architecture rules, and hard-won gotchas for Kyo UI and Scala.js
  work under ui/* and apps/web/*. Use when adding or modifying UI components,
  state, loaders, themes, translations, browser boot code, or JVM UI tests.
---

# Kyo UI & Scala.js Development

## 1. Module & Cross-Platform Boundaries

- **Shared `src/main/scala` in `ui/*` is DOM-free:** Never import `org.scalajs.dom` or depend on `apps.runtime.showcase`.
- **`ui/kit` is domain-free:** Never depend on anything under `modules.*` (not even `modules.shared`). Kit components carry their own EN/CS labels in `KitLabels`.
- **Browser glue location:** Put DOM / `localStorage` / hash-routing / clipboard / file-picker glue in `ui/browser` or in a library's `src/main/scala-js` boot module (`StorefrontBoot`, `BackofficeBoot`, `CalculatorBoot`, `BrowserEditor`), passing capabilities to shared views as callbacks/ports.
- **Per-mode web bundles (`apps/web/*`):** Keep entrypoints tiny (~20–40 lines). Never link `apps.runtime.*` into production bundles (`storefront`, `backoffice`, `calculator`, `studio`), and never link `ui.http-client` into demo bundles (`demo`, `demo-calculator`).

## 2. Never Await Network I/O in Event Handlers

Kyo UI's DOM backend runs **every** event handler (`onClick`, `onInput`, …) sequentially on ONE drain fiber. Awaiting network I/O in a handler freezes all subsequent clicks until it finishes (invisible in the in-memory demo and JVM tests, severe against HTTP).

- **Do:** Have event handlers only update signals (route, selected ID, draft, filter, trigger counter).
- **Do:** Derive async loads from signals using `mpbuilder.ui.kit.task.Loaders` (`latest` / `observe`) started under the page/view `Scope`. Each key change closes the previous `Scope` (cancelling superseded loads) before starting the next.
- **Do:** Publish each result as it arrives and await loads in JVM UI tests via `state.settled` / `configurator.settled` — never `sleep`.

## 3. Styling, Components & Kyo UI Gotchas

- **Flex column default:** Kyo UI's base CSS makes `div`, `header`, and `section` flex **columns**. Set `flex-direction: row` explicitly for horizontal layouts.
- **`Style.row` does not override `Style.displayNone`:** `Style.row` / `Style.column` only emit `flex-direction`. In media queries revealing a hidden element, write `Style.display(Display.flex).row` explicitly.
- **Form fields in columns:** Do not put a `flex-basis` on `.mp-field` directly (in a column flex container `flex-basis` controls height and creates huge gaps); use `.mp-field-row` for side-by-side fields.
- **`<select>` snaps back to first option:** Setting `select.value(current)` alone only writes an HTML attribute that browsers ignore on re-render. Always mark the selected option:
  ```scala
  option.value(v).selected(v == current)(label)
  ```
- **Splatting mixed child lists:** `div(...)((head +: list)*)` fails to compile due to widened element types. Use `UI.fragment`:
  ```scala
  div(...)(head, UI.fragment(list*), extra)
  ```
- **Heterogeneous `signal.render` branches:** When branches return different element types (e.g., `button(...)` vs `UI.empty`), ascribe the branches as `: UI`.
- **Text inputs with `.value(SignalRef)`:** Avoid heavy per-keystroke work on the input; submit with `form.onSubmit` rather than `onKeyDown`, and bind `disabled(signal)` on the submit button instead of re-rendering the input on unrelated signals.
- **Numeric inputs (`type="text"` + `InputFilter`, not `type="number"`):** `type="number"` does not expose `selectionStart`, so Kyo UI cannot restore the caret after re-renders and the next keystroke overwrites the value. Use `type="text"` with `Digits` / `Decimal` `InputFilter` (accepting `,` as decimal separator) and validate ranges in state handlers.
- **Stable modal/dialog shells while typing:** Re-render a modal shell only when its config changes; bind text/error signals inside child nodes and read the latest ref value on confirm/submit instead of capturing it in a render closure (prevents flicker and focus loss).
- **Scoped CSS resets for embedded widgets:** Never scope a reset as `.mp-calculator *` (specificity `(0,1,0)` overrides bare `button`/`input`/`select` rules). Wrap it in zero-specificity `:where(.mp-calculator *)`.
- **Programmatic navigation to builder:** `StorefrontState.navigate` writes `location.hash`, triggering `hashchange` → `navigate(..., syncHash = false)`. Load configurator state *after* navigating, and do not rely on re-navigating to the same builder route to reset a draft.

## 4. Scala.js ES2015 Target Pitfalls

Scala.js targets **ES2015**. Code that passes JVM tests can crash in the browser:

- **No Unicode-property regex** (`\p{L}`, `\p{M}`, …), **no lookbehinds** (`(?<=…)`), and **no named capture groups** in cross-compiled code. Write a small character loop instead (e.g., NFD `Normalizer` + filtering `\u0300`–`\u036f`).
- **`encodeURIComponent`:** Use `scala.scalajs.js.URIUtils.encodeURIComponent(s)` (not `dom.window.encodeURIComponent`).

## 5. i18n (EN & CS Fluent) & CSS Ownership

- Place every Fluent key and stylesheet rule in the **lowest** UI library whose components use it (`kit` → `shared` → `configurator` → `storefront` / `calculator`; `backoffice` and `studio` sit on `shared`).
- Keep EN and CS complete with zero missing-key markers (`‹` / `›`).
- Always run `./mill ui.e2e.test` after editing translations — `TranslationBundlesSpec` enforces EN/CS parity and single ownership across all bundles.

## 6. Verification

```bash
./mill verifyDeps
./mill ui.kit.jvm.test            # or ui.storefront / ui.calculator / ui.backoffice / ui.studio (.jvm.test)
./mill ui.e2e.test                # cross-app flows + EN/CS bundle parity
./mill 'apps.web._.fastLinkJS'    # catches Scala.js linking issues across all 6 bundles
```
