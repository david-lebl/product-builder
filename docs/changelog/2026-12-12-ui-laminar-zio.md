# 2026-12-12 — UI Rewritten to Laminar + ZIO (Kyo Removed Completely)

**PR:** refactor/ui-laminar-zio-1 (follow-up to [#307](https://github.com/david-lebl/product-builder/pull/307))
**Author:** Claude + Gemini (agents)
**Type:** refactoring

## Summary

The entire frontend UI (`ui/*` and `apps/web/*`) has been rewritten from Kyo UI (`kyo-ui`, `kyo-i18n`, `kyo-zio`,
`kyo-test`) to **Laminar 17.2.1** (Airstream signals) + **ZIO 2**, removing the last Kyo dependencies from the
repository. All UI libraries now talk directly to the ZIO BFF facades (`StorefrontFacade`, `BackofficeFacade`) and
ZIO `UploadTransport` without any effect bridge, and every test suite across the backend and UI runs on **ZIO Test**
(`ZSpec`, with UI specs running on Scala.js under Node.js + `jsdom`).

## Changes Made

- **Build & module layout (`build.mill`, `ui/package.mill`, `apps/web/package.mill`, `modules/package.mill`)**:
  - Removed all `io.getkyo:*` dependencies (`kyo-ui`, `kyo-i18n`, `kyo-combinators`, `kyo-zio`, `kyo-test`).
  - Added `com.raquo::laminar::17.2.1` to `UiJsModule` (Scala.js-only UI libraries) and `modules.testkit.js`
    (cross-compiled `ZSpec`).
  - Split client upload ports (`BrowserPickedFile`, `FileSlicer`, `UploadTransport`, `UploadIssue`, `TransferProgress`,
    `BlobLinks`) into cross-compiled **`ui/files`** (pure ZIO, JVM + JS) so both `ui/shared` and the JVM
    `ui/http-client` / server E2E specs share them cleanly.
  - Folded `ui/browser` into `ui/shared` (`mpbuilder.ui.browser`) and moved `src/main/scala-js` boot files into
    `src/main/scala` across `ui/storefront`, `ui/calculator`, `ui/backoffice`, and `ui/studio`.
  - Added **`ui/testkit`** (`mpbuilder.ui.testkit.Dom`) and root `package.json` / `package-lock.json` (`jsdom` 26.1.0)
    so Mill's `JsEnvConfig.JsDom` runs every UI suite on real DOM semantics.
- **`ui/kit` foundation**:
  - `mpbuilder.ui.kit.reactive`: `VarRef[A]` (Airstream `Var` with lazy ZIO `get`/`set`/`update`/`modify` and
    implicit conversion to `StrictSignal[A]`), `UiRuntime` (synchronous prefix + tracked daemon fibers, `idle` for
    tests), `.run(program: => UIO[Unit])` / `.runWith(f: V => UIO[Unit])` event-handler extensions (compile-time guard
    against nested effects), `innerHtml`, `attr`.
  - `mpbuilder.ui.kit.task.Loaders`: reactive `latest` / `observe` over Airstream signals + scoped ZIO fibers
    (interrupting superseded loads before starting the next key).
  - Pure-Scala Fluent bundle parser/formatter (`AppI18n`, `I18nBundles`, `KitLabels`).
  - Plain CSS string stylesheets exported from the existing Kyo stylesheets to preserve identical visual styling,
    plus Laminar style modifiers, `FocusKeeper` (restores focus/caret across reactive re-renders), and `InputFilter`.
- **UI libraries & web entrypoints**:
  - Rewrote `ui/shared` (removed `KyoOps`), `ui/configurator`, `ui/storefront`, `ui/calculator`, `ui/backoffice`,
    `ui/studio`, and all six `apps/web/*` entrypoints (`demo`, `demo-calculator`, `storefront`, `backoffice`,
    `calculator`, `studio`) to Laminar + ZIO.
  - Rewrote `ui/http-client` (`HttpUploadTransport`, `BinaryUpload`, JVM + browser `XMLHttpRequest` with
    `ZIO.asyncInterrupt` / `xhr.abort()`) to pure ZIO.
- **Tests**:
  - Converted all UI test suites to `ZSpec` running under Scala.js + `jsdom` (`ui/kit`, `ui/calculator`,
    `ui/storefront`, `ui/backoffice`, `ui/studio`, `ui/e2e`), plus the JVM `ui/http-client` and `apps/server/dev`
    E2E specs (`PostgresRuntimeSpec`, `PlatformE2ESpec`).
- **CI, formatting & docs**:
  - Updated `.github/workflows/ci.yml` and `.github/workflows/publish-images.yml` to install Node.js 24 and run
    `npm ci` before `./mill __.test`.
  - Formatted all modified and new Scala files with `scalafmt` (`.scalafmt.conf`).
  - Cleaned up stale Kyo references across HTML resources, EN/CS footer copy, Docker/deploy comments, `CLAUDE.md`,
    `README.md`, `HOW_TO_RUN.md`, `docs/running-the-platform.md`, `docs/backend-persistence-and-http-api.md`,
    `docs/ui-guide.md`, `docs/troubleshooting.md`, and `docs/INDEX.md`.

## Decisions & Rationale

- **Scala.js-only UI libraries + jsdom tests**: Laminar targets Scala.js directly; running UI specs via Mill's
  `JsEnvConfig.JsDom` tests real DOM event dispatch, form state, focus/select behaviour, and Laminar mounting instead
  of an HTML-string emulator, while keeping every backend context cross-compiled (JVM + JS) so the static demo runs
  the exact same code in the browser.
- **Separate cross-compiled `ui/files`**: Keeps the JVM HTTP client and server E2E specs free of Scala.js UI modules
  while sharing the exact `UploadTransport` / `FileSlicer` contract.
- **Strict `UIO[Unit]` on `.run` / `.runWith`**: Caught real nested-effect bugs left behind from Kyo's auto-flattening
  `map` semantics and prevents future accidental nesting in event handlers.

## Measured Impact (vs Kyo UI, `#307` Kyo UI + ZIO, and `#310` Laminar + Kyo)

Measured on the same 12-core Apple Silicon / 32 GB macOS machine (JDK 25, Mill 1.1.3, Node 24) using the same method
as `docs/stack-alternatives/ui/comparison.md` (decimal MB = `bytes / 1_000_000`, `gzip -9`, `brotli -q 11`, one
`fullLinkJS` invocation per bundle).

### Browser bundles (`fullLinkJS`, raw / gzip -9 / brotli -q 11, MB)

| Bundle | Kyo UI (`develop`) | `#307` Kyo UI + ZIO (gzip) | `#310` Laminar + Kyo | **Laminar + ZIO** | vs Kyo UI | vs Laminar + Kyo | vs `#307` (gzip) |
|---|---|---|---|---|---|---|---|
| demo | 8.52 / 1.64 / 1.13 | 1.59 | 6.03 / 1.28 / 0.90 | **3.35 / 0.84 / 0.63** | −61 % / −49 % / −44 % | −45 % / −35 % / −30 % | −47 % |
| demo-calculator | 3.67 / 0.84 / 0.62 | 0.89 | 2.28 / 0.57 / 0.43 | **1.94 / 0.51 / 0.39** | −47 % / −40 % / −38 % | −15 % / −11 % / −10 % | −43 % |
| storefront (HTTP) | 8.19 / 1.36 / 0.88 | 1.19 | 6.44 / 1.09 / 0.70 | **2.53 / 0.61 / 0.46** | −69 % / −55 % / −48 % | −61 % / −44 % / −34 % | −49 % |
| backoffice (HTTP) | 9.23 / 1.49 / 0.96 | 1.25 | 7.48 / 1.22 / 0.78 | **2.86 / 0.70 / 0.53** | −69 % / −53 % / −45 % | −62 % / −43 % / −32 % | −44 % |
| calculator (HTTP) | 5.36 / 0.95 / 0.63 | 0.86 | 4.25 / 0.75 / 0.50 | **1.82 / 0.46 / 0.35** | −66 % / −52 % / −45 % | −57 % / −39 % / −30 % | −47 % |
| studio | 5.25 / 1.01 / 0.71 | 1.00 | 4.09 / 0.80 / 0.57 | **2.10 / 0.54 / 0.42** | −60 % / −46 % / −41 % | −49 % / −32 % / −27 % | −46 % |
| **all six** | **40.2 / 7.29 / 4.94** | **6.78** | **30.6 / 5.70 / 3.88** | **14.60 / 3.65 / 2.77** | **−64 % / −50 % / −44 %** | **−52 % / −36 % / −29 %** | **−46 %** |

- `fastLinkJS` `demo`: **20.8 MB raw / 2.20 MB gzip** (vs Kyo UI 50.4 / 4.68 MB, −59 % / −53 %; vs Laminar + Kyo 33.1 / 3.02 MB, −37 % / −27 %).
- Note: the drop vs `develop` and `#310` reflects removing the Kyo runtime + `kyo-schema` + Kyo `Frame` literals (and
  on `#307` bundles had been linking both Kyo and ZIO together). For context, Laminar + cats-effect (`#319`) is
  13.5 / 3.44 / 2.61 MB across all six bundles.

### Build, link, test times & code size

| Metric | Kyo UI (`develop`) | `#310` Laminar + Kyo | **Laminar + ZIO** |
|---|---|---|---|
| Clean UI compile (`clean ui; clean apps.web; __.compile`) | 104–278 s (median 231 s) | 60–64 s | **43.7 s** |
| `fullLinkJS` (all 6 bundles, one per invocation) | 150.7 s | 114.9 s | **60.4 s** |
| UI tests cold (6 suites after clean compile) | 87.5 / 119.6 s | 22.3 / 20.7 s | **51.0 s** (`storefront` 30.4 s; other 5 suites 20.6 s) |
| UI tests warm (6 suites, one per invocation) | **8.3 s** | 9.5 s | **8.9 s** |
| `ui/**/src/main` Scala lines (files) | 34,588 (108) | 35,356 (114) | **35,593 (112)** |
| `ui/**/src/test` Scala lines (files) | 4,433 (14) | 4,552 (15) | **4,375 (14)** |
| Reactive + task bridge in `ui/kit` | n/a | 585 lines | **308 lines** (`VarRef`, `UiRuntime`, `Loaders`) |

## Issues Encountered

- Kyo's auto-flattening `map` initially translated to ZIO `map` in a few places, producing silently nested
  `ZIO[…, ZIO[…]]` values; tightening `.run` / `.runWith` to `UIO[Unit]` and scanning `-Vprint:typer` output caught
  every instance.
- jsdom attempts to navigate `<iframe src="…">` against an offline page; `Dom.offlineFrames` intercepts `setAttribute`
  for `src` → `data-test-src` during tests so iframe assertions keep working without network errors.
- Two braceless `match` expressions inside argument lists in `ConfiguratorView.scala` tripped `scalafmt`'s Scala 3
  parser and were wrapped in braces.

## Follow-up Items

- [ ] Consider whether JDK 25 pinning in `build.mill` / Dockerfiles / CI should stay (now optional since Kyo is gone)
      or remain on JDK 25 LTS.
