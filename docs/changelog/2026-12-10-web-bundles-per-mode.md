# 2026-12-10 — One Web Bundle per App × Mode (HTTP-Only Production, In-Memory Demo)

**PR:** refactor/web-bundles-per-mode (stacked on refactor/split-ui-core, 4/6)
**Author:** Claude (agent)
**Type:** refactoring

## Summary

Every SPA entrypoint used to choose at runtime between the in-memory `SampleShowcaseRuntime` and the HTTP clients
(`window.__API_BASE_URL__`, the calculator's `apiBaseUrl`), so both halves were linked into every bundle and the
production Docker image shipped the GitHub Pages bundles. Now each (app × mode) is its own Scala.js module, the
production modules cannot reach `apps.runtime.*`, and the boot code lives in the `ui/*` libraries.

| Module | Site & path | Mode |
|---|---|---|
| `apps/web/demo` | GitHub Pages `/` (+ `#/admin`) | in-memory showcase, storefront + backoffice on one runtime |
| `apps/web/demo-calculator` (new) | GitHub Pages `/calculator/` | in-memory showcase |
| `apps/web/storefront` (new) | Docker `/` | HTTP; "Admin" is a plain link to `admin/` |
| `apps/web/backoffice` | Docker `/admin/` | HTTP |
| `apps/web/calculator` | Docker `/calculator/` | HTTP (`apiBaseUrl` mount option) |
| `apps/web/studio` | both, `/editor/` | unchanged |

## Changes Made

- **Mill** (`apps/web/package.mill`): new `demo-calculator` and `storefront` modules; `storefront` / `backoffice` /
  `calculator` depend on `ui.*` + `ui.http-client` only; `demo` / `demo-calculator` on `ui.*` +
  `apps.runtime.showcase` (no `ui.http-client`). `ui.storefront.js`, `ui.backoffice.js` and `ui.calculator.js` gained
  a `src/main/scala-js` source folder (`storefront` and `backoffice` now depend on `ui.browser`).
- **Boot code in the libraries:** `StorefrontPorts` / `BackofficePorts` (shared sources) and, in `scala-js`,
  `StorefrontBoot` (`state`, `view`, `followHash`, `run`), `DesignStudioFrame` (the Design Studio iframe opener, moved
  out of the demo `Main`), `BackofficeBoot` (`state`, `run`), `CalculatorBoot.mount` (body of `MPCalculator.mount`).
  `BrowserGlue` gained `installPage`, `syncHash`, `onHashChange`, `persistLanguage`. `ApiBase.fromPage`
  (`ui/http-client` JS): `window.__API_BASE_URL__`, else the page origin.
- **Entrypoints** are now 20–140 lines: `StorefrontMain`, `AdminMain`, `CalculatorWidget` build HTTP ports;
  `DemoCalculatorWidget` and the demo `Main` build showcase ports. Demo-only coupling (mode switching,
  `refreshCatalog` on admin mutations, `demoOtpCode`, `BrowserBlobStore`, `ProductionPdfDispatcher.loop`) stays in
  `apps/web/demo`.
- **`StorefrontApp.render`:** `onOpenAdmin: Option[() => Unit < Async]` → `adminHref: Option[String]` (a plain
  link; the demo's `#/admin` is picked up by its `hashchange` listener); the "runs 100 % client-side" footer note
  is shown only with `showDemoNote = true` (the demo). Production backoffice gets a "back to the shop" link (`../`).
- **Demo `/admin/`:** `apps/web/demo/src/main/resources/admin/index.html` redirects old standalone-backoffice links
  (incl. `/admin/#/orders`) to `/#/admin/…`.
- **`scripts/dev.scala`:** `site [dir]` builds the Pages set (`out/site`), new `site-prod [dir]` the Docker set
  (`out/site-prod`), both with `--fast` for `fastLinkJS`; `frontend` serves the demo set, `frontend-api` /
  `fullstack` / `build` the production set; `--app all | storefront | admin | calculator | editor` (was `ui`).
- **Deploy:** `Dockerfile.web` copies `out/site-prod` (env-config injection kept: the studio needs it to sync, and it
  stays the cross-origin override); `build-docker.sh` reuses `site-prod` (the hand-copied fast site is gone);
  `publish-images.yml` builds `site-prod`; Pages / preview keep `site`; `ci.yml` links `apps.web._.fastLinkJS`
  (all six). `.dockerignore` whitelists `out/site-prod` and the current backend JAR path
  (`out/apps/server/prod/assembly.dest/out.jar`; the old `out/backend/app` path was stale since PR 1).
- **Tests:** `StorefrontUiSpec` checks the admin link (production / demo / none) and that the client-side note is
  demo-only.
- **Docs:** CLAUDE.md, HOW_TO_RUN.md, README, `running-the-platform.md`, `standalone-calculator.md`,
  `backend-persistence-and-http-api.md`, `ui-loading-indicators.md`, `visual-editor-architecture.md`,
  `troubleshooting.md`, `staging-deployment.md`, measurements in `storefront-js-bundle-size.md` §5 and
  `module-layout-restructure.md` §2 / §10.

## Bundle sizes (`fullLinkJS`, one Mill invocation per bundle)

| Bundle (site) | Before (runtime switch) | After | Δ raw / gzip / zstd |
|---|---|---|---|
| `apps.web.storefront` (Docker `/`) | 13.73 MB · gz 2224 KB · zst 1521 KB (unified `ui`) | **8.19 MB** · gz 1363 KB · zst 954 KB | −40 % / −39 % / −37 % |
| `apps.web.demo` (Pages `/` + `#/admin`) | 13.73 MB · gz 2224 KB · zst 1521 KB | **8.51 MB** · gz 1638 KB · zst 1216 KB | −38 % / −26 % / −20 % |
| `apps.web.backoffice` (Docker `/admin/`) | 10.53 MB · gz 1754 KB · zst 1224 KB | **9.23 MB** · gz 1492 KB · zst 1036 KB | −12 % / −15 % / −15 % |
| `apps.web.calculator` (Docker `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **5.36 MB** · gz 946 KB · zst 689 KB | −13 % / −15 % / −16 % |
| `apps.web.demo-calculator` (Pages `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **3.67 MB** · gz 839 KB · zst 662 KB | −40 % / −25 % / −20 % |
| `apps.web.studio` (both `/editor/`) | 5.31 MB · gz 1028 KB · zst 783 KB | 5.25 MB · gz 1011 KB · zst 768 KB | −1 % / −2 % / −2 % (unchanged code) |

`fullLinkJS` (Closure), measured 2026-12-10, one `./mill apps.web.<m>.fullLinkJS` per bundle; gzip `-9`, zstd `-19`;
MB/KB are 10⁶/10³ bytes. The standalone backoffice demo (10.53 MB) no longer exists.

## Decisions & Rationale

- **Ports + boot in `ui/*`, entrypoints only pick adapters.** The production storefront and the unified demo share
  `StorefrontBoot.state` / `view`; only the demo composes them with the backoffice.
- **Same-origin default** (`ApiBase.fromPage`): the Caddy image serves API and SPAs on one origin, so the
  production bundles work without `/env-config.js`. It is still injected, because the Design Studio (one bundle for
  both sites) cannot default to the origin — on GitHub Pages there is no API.
- **`site-prod` instead of `site --prod`:** `--prod` already means `fullLinkJS` in `dev.scala`.
- **The demo keeps its dependencies** (ARES client, PDF dispatcher, etc.) per the restructure decisions; it simply no
  longer links `ui.http-client`.

## Breaking changes

- New Mill modules `apps.web.storefront`, `apps.web.demo-calculator`; `apps.web.backoffice` / `calculator` are
  HTTP-only, `apps.web.demo` in-memory only (no `__API_BASE_URL__` switch any more).
- `./scripts/dev.scala site` now builds only the GitHub Pages set; the Docker image needs `site-prod`
  (`out/site-prod`, `Dockerfile.web`'s new default `SITE_DIR`). `--app ui` → `--app storefront`.
- The standalone backoffice demo (`/admin/` on GitHub Pages) is gone; `/admin/` redirects to `/#/admin`.
- `StorefrontApp.render(onOpenAdmin = …)` → `adminHref = …`, plus `showDemoNote`.

## Follow-up Items

- [ ] PR 5/6 of the restructure: `02-o-memory`, `AppAssembly`, BFF contract split + `verifyDeps` CI check.
- [ ] Codec footprint (§9.1 of the restructure plan): JSON codecs are now the bulk of every production bundle.
