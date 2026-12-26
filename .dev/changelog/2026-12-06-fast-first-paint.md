# 2026-12-06 — Fast First Paint for the SPAs

**PR:** perf/fast-first-paint
**Author:** agent
**Type:** feature (performance)

## Summary

With `window.__API_BASE_URL__` set, the SPAs showed a blank page until Scala.js booted **and** every initial
round-trip finished one after another. The index pages now paint a static boot splash immediately, and the
boot round-trips run concurrently so the app mounts after the slowest call, not after their sum.

## Changes Made

- `modules/{ui,ui-admin,ui-editor}/src/main/resources/index.html` — static EN/CS boot splash inside `#app-root`
  (brand, spinner, message; colours follow `data-theme` / `prefers-color-scheme`; `prefers-reduced-motion`),
  `<noscript>` message, 15 s slow-connection hint with a Reload button, and `window.__mpBootFailed()` that
  switches the splash to an error + Reload. Language: `?lang=`, then `localStorage["mpbuilder.lang"]`, then
  `navigator.language` (same as `BrowserGlue.detectInitialLanguage`). Kyo UI's `runMount` sets
  `container.innerHTML`, so the splash is replaced on mount. The Google Fonts stylesheet is loaded
  non-render-blocking (`media="print" onload`).
- `modules/ui-calculator/src/main/resources/{index,embed-example}.html` — placeholder inside the mount
  container; `CalculatorWidget.mount` replaces it with an EN/CS error message if boot fails.
- `modules/ui-browser/…/BrowserGlue.scala` — `guardBoot` wraps an SPA boot program and reports failures/panics
  to the splash hook.
- `modules/ui/…/Main.scala` — `StorefrontState.init` ∥ `BackofficeState.init` via `Async.zip`; the backoffice's
  `onDataMutated` reaches the storefront through an `AtomicRef`; boot wrapped in `guardBoot`.
- `modules/ui-admin/…/AdminMain.scala` — boot wrapped in `guardBoot`.
- `modules/ui-admin-core/…/BackofficeState.scala` — `init(loadRouteData = true)`; the unified SPA passes
  `false` when it boots into the storefront, so staff data loads on the first `navigate` into `#/admin`.
- `modules/ui-core/…/storefront/AppState.scala` — `StorefrontState.init` fetches catalog ∥ showcase listings ∥
  (session resume → cart); the cart round-trip is skipped for a freshly started session (its cart is empty).
- `scripts/dev.scala` — `frontend-api` injects `<link rel="preconnect" crossorigin>` to a cross-origin API.
- Test: `BackofficeUiSpec` covers `loadRouteData = false` (auth resumed, orders empty until `navigate`).

## Decisions & Rationale

- `main.js` stays a classic `<script>` at the end of `<body>`: the splash above it is already parsed and painted
  while the bundle downloads, and `deploy/Dockerfile.web` / `dev.scala` inject the API URL by matching that
  exact tag; `defer` would gain nothing.
- Splash copy lives in the HTML (not the Fluent bundles), because it must render before Scala.js loads.
- No ES-module splitting (see `docs/analysis/visual-editor-architecture.md`).
- `ConfiguratorController.init` (initial quote) and the initial-route block of `StorefrontState.init` were left
  untouched — owned by a parallel PR.

## Issues Encountered

- `./mill ui.fullLinkJS ui-admin.fullLinkJS` in one invocation ran the Closure step out of heap (`-Xmx6g`);
  link the bundles one at a time.

## Follow-up Items

- [ ] Render the storefront shell (header + skeleton grid) before the catalog arrives instead of awaiting
      `StorefrontState.init` before mount.
- [ ] Editor boot failures don't call `__mpBootFailed` yet (only the slow-load hint applies).
