# 2026-12-10 — Frontend Rewritten from Kyo UI to Laminar

**PR:** refactor/frontend-to-laminar
**Author:** Claude Code (agent)
**Type:** refactoring

## Summary

Every UI library (`ui/kit`, `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`, `browser`) and all six web bundles now use **Laminar 17.2.1** (Airstream) instead of `kyo-ui` / `kyo-i18n`. UI state lives in Airstream `Var`s and `Signal`s. The BFF facades are still called through Kyo effects (`A < Async`), bridged by a small kit layer. The UI libraries are now Scala.js-only, and their test suites run as Scala.js tests on Node + jsdom.

## Breaking changes

- **Mill module names:** `ui.kit.jvm` / `ui.kit.js` (likewise `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`) became plain `ui.kit`, … modules. Tests are `ui.<lib>.test`. `apps/web` depends on `ui.X` instead of `ui.X.js`.
- **New `ui/ports`** (`ui.ports.jvm` / `.js`) holds the DOM-free ports that `ui/http-client` shares with the UI: `UploadTransport`, `BlobLinks`, `PickedFiles` and `NetworkActivity`. They were previously in `ui/shared/files` and `ui/kit`. Package: `mpbuilder.ui.ports`.
- **Moved sources:** `src/main/scala-js` was merged into `src/main/scala` (boot code, `DesignStudioFrame`, studio browser glue).
- **Styling:** each theme object now exposes plain CSS strings instead of `kyo.Stylesheet`s: `KitTheme.css` / `bodyCss`, `SharedTheme.css`, `ConfiguratorTheme.css`, `StorefrontTheme.pageCss`, `AdminTheme.pageCss`, `CalculatorTheme.widgetCss`. The boot injects them as `<style>` (`BrowserGlue.installPage` / `installCss`). Palette tokens are CSS-variable strings, and `Palette.border` was renamed `borderDefault` because it clashes with Laminar's `border`.
- **i18n:** `AppI18n[L]` uses the kit's own Fluent parser (same subset and the same `‹key›` miss marker). `t(key)` is a `Signal[String]`, and `now(key)` reads it inside Kyo code. `I18n.let` is gone.
- **Tests:** they need Node 22+ and `npm ci` (jsdom 26.1.0, `package.json`). CI installs both before `./mill __.test`.
- **Copy:** the demo footer note now says "Laminar" instead of "Kyo UI" (EN & CS).

## Changes Made

- `build.mill`:
  - Laminar and scala-js-dom dependencies.
  - `UiJsModule` with the `UiJsTests` trait: `kyo.test.runner.JsFramework` on a jsdom env. `node` comes from the invoking shell's `NODE` / `PATH` via `Task.Input`, `NODE_PATH` points at the repo's `node_modules`, and the env preloads `ui/jsdom-setup.js`.
  - `UiJvmModule` and `kyoUiDeps` removed.
- `ui/package.mill`: single-platform UI modules, the new `ports` module, and `http-client` now depends on `ports`.
- Kit (`mpbuilder.ui.kit`):
  - `dsl/Dsl.scala`: `UI`, `signal.render` with `Preserve` (focus, caret and scroll survive a re-render), `combineLatest`, the `Runner` rule for `onClick.run` (a `Sync` effect runs in the event, an `Async` one is forked), `bindValue` / `bindChecked`, `inputFilter`, `Keyboard`.
  - `dsl/HtmlSnapshot.scala`: test rendering with live control values, plus `mounted` for real DOM events.
  - `state/Ref.scala`: a `Var` with a Kyo-side API.
  - `task/Run.scala`.
  - `task/Loaders.scala`, rebuilt on Airstream subscriptions and Kyo fibers.
  - `i18n/{Fluent,Locale,AppI18n}.scala`.
  - Theme CSS strings, including the former kyo-ui base reset (flex-column blocks, `display: contents` regions).
  - `SignalOps` deleted.
- Every view was converted mechanically and then fixed by hand. SVG icons, QR codes and the studio canvas overlays use Laminar `svg.*`.
- Tests: kit (14), storefront (42), backoffice (27), calculator (2), studio (12) and e2e (4) were ported to Scala.js and all pass. New `RenderSpec` regression tests were added. The `NetworkActivity` spec now also checks `subscribe`, and the catalog-card stop-propagation check is a real DOM click.
- CI (`ci.yml`, `publish-images.yml`): `actions/setup-node` + `npm ci` before tests.
- Docs: `CLAUDE.md` (stack, commands, UI section, conventions), `README.md`, `HOW_TO_RUN.md`, `docs/ui-guide.md`, `docs/troubleshooting.md`. Notes added to the Kyo findings and bundle-size analyses, plus smaller doc mentions.

## Decisions & Rationale

- **Full Airstream state** rather than Kyo `SignalRef`s bridged into Laminar. Views read signals directly. Kyo code mutates `Ref`s through `Sync` effects, so services and loaders keep their Kyo shape.
- **Sync handlers run inside the event.** Controlled inputs therefore never lag behind typing. Async handlers are forked, and the existing rule still holds: handlers set state, loads observe it via `Loaders`.
- **CSS strings per library** keep "the lowest library owns its rules", and the CSS output of the old stylesheets was carried over unchanged.
- **jsdom tests** replace the kyo-ui JVM renderer. They run the real Laminar DOM code, so they also catch browser-only issues (e.g. ES2015 regex limits).

## Issues Encountered

- **Regions emptied on re-mount.** A Laminar `child <--` re-bound on mount that receives the element it already shows drops it. A cached page re-wrapped by the route region then rendered empty. Fixed by `render` using `onMountInsert` (troubleshooting entry, `RenderSpec`).
- **Node lookup.** The Mill daemon's environment had no `node`, and jsdom fetched `<img>` / `<iframe>` URLs, which crashed with `ECONNREFUSED`. Fixed by the `Task.Input` lookup and `ui/jsdom-setup.js` (troubleshooting entries).
- **Double kill.** A loader `Scope` could be closed after `Loaders.kill()` had already killed its subscription. The subscriptions are now killed only once.
- **Discarded effect.** A test called `state.addDraftToCart` without its argument, so the effect was silently discarded on the JVM. It now passes the draft.

## Follow-up Items

- [ ] Browser-check the full demo visually (headless jsdom smoke runs covered catalog, product detail, builder, account, admin sign-in and add-to-cart).
- [ ] Re-measure bundle sizes (`docs/analysis/storefront-js-bundle-size.md`) now that kyo-ui is gone.
