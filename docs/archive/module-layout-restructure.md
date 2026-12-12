# Module Layout Restructure — `platform/` · `modules/` · `ui/` · `apps/`

Status: **done (PRs 1–6)** — measured 2026-12-09 on `refactor/restructure-module-layout` @ `f20f22a7`; all six PRs of
§10 are implemented (mechanical move, `BackofficeClient` deletion, `ui-core` split, one web bundle per app × mode —
measured 2026-12-10 in §2 —, `02-o-memory` / `demo-data` / `AppAssembly`, and the BFF `01-c-api` split + `verifyDeps`
guard, 2026-12-10). Deviations from the plan are listed in §10.1; §9.1 (codec footprint) is the next iteration.
Follows up [storefront-js-bundle-size.md](storefront-js-bundle-size.md) (its PR 2 & PR 3 are folded in here).

### Decisions (2026-12-09)

- **The split is the goal; smaller bundles are a side effect.** Production bundles (`apps/web/{storefront,backoffice,
  calculator,studio}`) are what future optimisation targets. The demo bundles (`apps/web/demo*`) are for showcase and
  quick iteration and are **not** reduced to minimal dependencies (they may keep the HTTP client, etc.).
- **`ui/kit` is split out domain-free** so it can later be published as open-source Kyo UI components.
- **`BackofficeClient` is deleted** in favour of the shared `BackofficeFacade`.
- **The standalone backoffice demo is dropped.**
- **Codec footprint (§9.1) is deferred** to the next iteration.

## 1. TL;DR

- **What makes the JS bundles big is the runtime mode switch, not module granularity.** Every SPA links *both* the
  in-memory backend (`backend.sample` + all `*Live` services + fixtures) *and* the HTTP client + every JSON codec,
  and picks one at runtime from `window.__API_BASE_URL__`. Scala.js DCE cannot remove either branch.
- **Fix:** one entrypoint per *(app × mode)*, wired in a new `apps/` layer. Production web apps depend only on the
  UI + HTTP client. The GitHub Pages demo depends only on the UI + the in-memory runtime. Then the graph *cannot*
  link the wrong half: you get a compile error instead of a bigger bundle.
- **Measured with prototype entrypoints** (`fullLinkJS`, see §2): production storefront **−40 % raw / −38 % gzip**,
  GitHub Pages demo **−38 % / −26 %**, demo calculator **−40 % / −24 %**, production backoffice and calculator
  **−12 % / −14 %**.
- **What's left after the split** is mostly JSON codecs (`backend/json` + `kyo-schema` + API codecs). They are
  **40–44 %** of every production bundle. That is a codec-footprint problem, not a layout problem (§9.1), and the
  next lever after this restructure.
- The rest of the restructure (`ui/` split, per-context `02-o-memory`, one `AppAssembly` instead of two hand-wired
  runtimes, deleting `BackofficeClient`) does **not** shrink bundles by itself. It cleans up the graph and enforces
  the invariants above.

## 2. Measurements

Baselines are the four production bundles on this branch. The variants are throw-away edits of the existing
entrypoints (reverted afterwards): HTTP-only (in-memory branch removed), demo-only (HTTP branch removed), and
storefront-only HTTP (HTTP-only with `BackofficeState` / `BackofficeApp` removed). All are `fullLinkJS` (Closure).
Compressed sizes: `gzip -9` and `zstd -19`.

| Artifact | Today (runtime switch) | After the split (prototype) | Δ raw / gzip |
|---|---|---|---|
| GitHub Pages unified demo (`ui`: storefront + `#/admin`) | 13.73 MB · gz 2224 KB · zst 1521 KB | **8.50 MB** · gz 1635 KB · zst 1214 KB | −38 % / −26 % |
| Production storefront (`ui` with `__API_BASE_URL__`) | 13.73 MB · gz 2224 KB · zst 1521 KB | **8.23 MB** · gz 1374 KB · zst 962 KB ¹ | −40 % / −38 % |
| Production backoffice (`ui-admin`) | 10.53 MB · gz 1754 KB · zst 1224 KB | **9.30 MB** · gz 1511 KB · zst 1052 KB | −12 % / −14 % |
| Production calculator widget (`ui-calculator`) | 6.14 MB · gz 1120 KB · zst 824 KB | **5.41 MB** · gz 958 KB · zst 699 KB | −12 % / −14 % |
| Demo calculator widget | 6.14 MB · gz 1120 KB · zst 824 KB | **3.71 MB** · gz 851 KB · zst 672 KB | −40 % / −24 % |
| Standalone backoffice demo (`/admin/`) | 10.53 MB | 6.20 MB (but see §6: drop it) | −41 % / −28 % |
| Design Studio (`ui-editor`) | 5.31 MB · gz 1028 KB · zst 783 KB | unchanged (already HTTP-or-IndexedDB, no `sample`) | — |

¹ The prototype still referenced `AdminTranslations` / `AdminTheme` (~50 KB). A real split drops them too.

### Measured after the entrypoint split (2026-12-10)

The real modules (`apps/web/*`, see §6) land on the prototype's numbers:

| Bundle (site) | Before (runtime switch) | After | Δ raw / gzip / zstd |
|---|---|---|---|
| `apps.web.storefront` (Docker `/`) | 13.73 MB · gz 2224 KB · zst 1521 KB (unified `ui`) | **8.19 MB** · gz 1363 KB · zst 954 KB | −40 % / −39 % / −37 % |
| `apps.web.demo` (Pages `/` + `#/admin`) | 13.73 MB · gz 2224 KB · zst 1521 KB | **8.51 MB** · gz 1638 KB · zst 1216 KB | −38 % / −26 % / −20 % |
| `apps.web.backoffice` (Docker `/admin/`) | 10.53 MB · gz 1754 KB · zst 1224 KB | **9.23 MB** · gz 1492 KB · zst 1036 KB | −12 % / −15 % / −15 % |
| `apps.web.calculator` (Docker `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **5.36 MB** · gz 946 KB · zst 689 KB | −13 % / −15 % / −16 % |
| `apps.web.demo-calculator` (Pages `/calculator/`) | 6.14 MB · gz 1120 KB · zst 824 KB | **3.67 MB** · gz 839 KB · zst 662 KB | −40 % / −25 % / −20 % |
| `apps.web.studio` (both `/editor/`) | 5.31 MB · gz 1028 KB · zst 783 KB | 5.25 MB · gz 1011 KB · zst 768 KB | −1 % / −2 % / −2 % (unchanged code) |


### Where the bytes go (raw, source-map attribution)

| Category | `ui` today | demo-only | storefront HTTP-only | backoffice HTTP-only | calculator HTTP-only |
|---|---:|---:|---:|---:|---:|
| `backend/json` codecs | 3448 KB | 129 KB | 2205 KB | 3062 KB | 1611 KB |
| `kyo-schema` | 948 KB | 282 KB | 709 KB | 838 KB | 556 KB |
| BFF HTTP API DTOs + codecs | 588 KB | — | 385 KB | 229 KB | 158 KB |
| `ui-admin-core` | 1318 KB | 1310 KB | 47 KB ¹ | 1316 KB | — |
| `ui-core` (storefront / configurator) | 1308 KB | 1301 KB | 1291 KB | — | 294 KB |
| Domain cores (models **and** services) | 1056 KB | 1020 KB | 319 KB | 376 KB | 221 KB |
| `sample` + `catalog-seed` + `app-wiring` | 299 KB | 297 KB | — | — | — |
| Storefront / backoffice `*Live` facades | 383 KB | 378 KB | 33 KB | — | 19 KB |
| `kyo-ui` + `kyo-i18n` | 1371 KB | 1363 KB | 1089 KB | 1100 KB | 861 KB |
| Kyo core, Scala stdlib, Scala.js runtime | 1847 KB | 1456 KB | 1469 KB | 1531 KB | 1244 KB |

Takeaways:

- **Removing the HTTP branch saves more than removing the in-memory backend.** The demo needs no codecs
  (−3.3 MB codecs, −0.7 MB `kyo-schema`, −0.6 MB API DTOs). The in-memory backend itself is only ~1.3 MB
  (services, facades, fixtures).
- **Codecs dominate the production bundles.** The calculator only decodes a catalog and quotes, yet carries
  721 KB `CatalogCodecs` + 496 KB `PricingCodecs` + 300 KB `kyo/Schema.scala`.
- **Removing the backoffice from the storefront** is the other half of the storefront win: −1.3 MB of views,
  −1.2 MB of admin-only codecs, −0.2 MB of `BackofficeApiCodecs`.

## 3. Problems in Today's Graph

| # | Problem | Evidence | Consequence |
|---|---|---|---|
| 1 | Every SPA entrypoint switches between in-memory and HTTP at runtime | `Main.bootSharedClients`, `AdminMain.bootClients`, `CalculatorWidget.bootClient` all do `apiBaseUrl match { HTTP \| SampleShowcaseRuntime.make }` | Both halves are linked into every bundle. Production ships demo fixtures, the demo ships the HTTP stack. |
| 2 | Production Docker image ships the GitHub Pages bundles | `deploy/Dockerfile.web` only injects `/env-config.js` in front of the same `main.js` | Customers download the whole in-memory backend and the backoffice. |
| 3 | Storefront and backoffice are one bundle | `modules/ui` renders both `StorefrontApp` and `BackofficeApp` | Shoppers download about 2.7 MB of staff UI and admin codecs. This only makes sense in the demo, where both must share one in-memory runtime. |
| 4 | `ui-http-client` depends on `ui-core` **and** `ui-admin-core` | `HttpClients` imports `mpbuilder.admin.port.BackofficeClient`, `ui.components.NetworkActivity`, `ui.files.*` | The transport adapter depends on the apps it serves. Everything that uses HTTP (calculator, editor) depends on backoffice UI sources. |
| 5 | `BackofficeClient` is a 1:1 copy of `BackofficeFacade` | 155 methods, `fromFacade` is pure delegation (~560 lines); the storefront already uses `StorefrontFacade` directly | Every backoffice operation is written three times (facade, client port, HTTP client). |
| 6 | `backend.sample` mixes three concerns | in-memory repositories (`InMemory*Repository`), demo fixtures (`SampleCustomers`, `SampleIdentity`, ...), composition root (`SampleShowcaseRuntime`), plus test-only `ShowcaseFacade` / `DomainBridges` | Each context's Postgres contract test depends on *all* of `sample` (the `includeSampleInTests` flag exists because of this). |
| 7 | Two hand-written composition roots | `SampleShowcaseRuntime.make` and `PostgresRuntime.services` both call `StorefrontFacade.make` (13 args) / `BackofficeFacade.make` (11 args), register handlers and bridge capacity into pricing | Wiring drifts. There are already two capacity bridges: `DomainBridges.toDynamicPricingContext` (with `busyPeriods`) and `ManufacturingCapacityBridge.toDynamicPricingContext`. |
| 8 | `ui-core` is a catch-all | domain-free kit (`ComboBox`, `DataTable`, `Icons`, `Loaders`), domain widgets (`ArtworkComponents`, `CompanyLookup`, `PriceMatrixView`), storefront app, configurator, calculator view, one 2,604-line `AppTheme` (storefront + calculator stylesheets) and one `Translations` bundle | The backoffice and the studio depend on the whole storefront. Nothing can be reused without the rest. |
| 9 | BFF contract and implementation share one module | `StorefrontFacade.scala` holds the `trait` (lines 26–339) **and** `StorefrontFacadeLive` (339–1695) | Nothing stops UI code from calling `StorefrontFacade.make`. Keeping `*Live` out of the production bundles depends on code review. |
| 10 | Folder ≠ role | `backend/` holds domain, infrastructure, wiring and entrypoints; `modules/` holds only UI | The layout does not tell you what may depend on what. |

## 4. Target Layout

```
platform/                         JVM infrastructure wrapping 3rd-party libs into Kyo APIs (was backend/platform; unchanged)

modules/                          bounded contexts — domain + adapters, nothing else
  shared/                         kernel: ids, Money, LocalizedString, EventBus, Validation   (was backend/shared)
  api-kernel/                     transport kernel shared by both BFF APIs                     (was backend/api-kernel)
  json/                           kyo-schema codecs (later per context, §9.1)                  (was backend/json)
  catalog/        01-c-core  02-o-db  02-o-memory
  pricing/        01-c-core  02-o-db  02-o-memory
  customers/      01-c-core  02-o-db  02-o-memory  02-o-ares
  identity/       01-c-core  02-o-db  02-o-memory
  artwork/        01-c-core  02-o-db  02-o-memory
  ordering/       01-c-core  02-o-db  02-o-memory
  manufacturing/  01-c-core            02-o-memory
  design/         01-c-core  02-o-db  02-o-memory  02-o-pdf
  notifications/  01-c-core  02-o-db  02-o-memory  02-o-templates  02-o-email  02-i-events
  storefront/     01-c-api   01-c-core  01-i-http-api  02-i-http      (BFF: contract | *Live | wire DTOs | routes)
  backoffice/     01-c-api   01-c-core  01-i-http-api  02-i-http

ui/                               Kyo UI — cross-compiled libraries, no entrypoints, no adapter choice
  kit/                            domain-free: theme tokens & base sheet, generic components, AppI18n, Loaders, NetworkActivity
  shared/                         domain widgets shared by apps: ArtworkComponents, CompanyLookup, LineSpecFormat,
                                  PriceMatrixView, upload ports (UploadTransport, BlobLinks, PickedFiles)
  browser/                        JS-only DOM glue: hash routing, localStorage, theme, file picker, splitter
  http-client/                    HttpStorefrontFacade / HttpBackofficeFacade / upload transport (JVM + fetch)
  configurator/                   product configurator (shared by storefront & calculator)
  storefront/                     storefront state + views + own stylesheet & i18n bundle (+ scala-js: studio iframe glue)
  calculator/                     CalculatorView + calculator stylesheet
  backoffice/                     backoffice state + views + i18n + theme             (was ui-admin-core)
  studio/                         Design Studio controller + views (+ scala-js: BrowserEditor, IndexedDbStores) (was ui-editor-core)

apps/                             composition roots — the ONLY place that picks adapters
  runtime/                        cross (JVM + JS)
    wiring/                       AppAssembly: one service graph over any ContextAdapters + ACL bridges   (was app-wiring + half of sample)
    seed/                         catalog & pricing bootstrap data                                       (was catalog-seed)
    demo-data/                    demo customers, staff, orders, artworks, company registry fixtures
    showcase/                     in-memory runtime = AppAssembly(02-o-memory) + demo-data              (was SampleShowcaseRuntime)
  server/                         JVM
    core/                         ApiHttpServer, SystemRoutes, AppRuntime, Throttles, HttpConfig        (was app-server)
    prod/                         ProdMain + ConfigReaders + PostgresRuntime (= staging, different env)  (was app)
    dev/                          MemoryMain, DevPostgresMain + dev seeders                              (was app-dev)
  web/                            JS — one Mill module = one main.js
    demo/                         GitHub Pages: unified storefront + #/admin over showcase (no http-client)  (was ui)
    demo-calculator/              GitHub Pages: calculator over showcase (no http-client)
    storefront/                   production storefront over HTTP (no showcase, no backoffice)
    backoffice/                   production backoffice over HTTP (no showcase)                         (was ui-admin)
    calculator/                   production embeddable widget over HTTP (no showcase)                  (was ui-calculator)
    studio/                       Design Studio page, same bundle on both sites                         (was ui-editor)
```

### Dependency rules (enforced by the module graph and `./mill verifyDeps`)

```mermaid
graph TD
  subgraph modules
    SH[shared]
    CORE["ctx/01-c-core"] --> SH
    MEM["ctx/02-o-memory"] --> CORE
    DB["ctx/02-o-db"] --> CORE
    API["bff/01-c-api<br/>facade traits + models"] --> CORE
    LIVE["bff/01-c-core<br/>*FacadeLive"] --> API
    WIRE_API["bff/01-i-http-api"] --> API
    ROUTES["bff/02-i-http"] --> WIRE_API
  end
  DB --> PLAT[platform]
  subgraph ui
    KIT[ui.kit]
    USH[ui.shared] --> KIT
    USH --> API
    CONF[ui.configurator] --> USH
    SF[ui.storefront] --> CONF
    CALC[ui.calculator] --> CONF
    BO[ui.backoffice] --> USH
    STU[ui.studio] --> USH
    HC[ui.http-client] --> USH
    HC --> WIRE_API
    BR[ui.browser] --> KIT
  end
  subgraph apps
    AS["runtime.wiring<br/>AppAssembly"] --> LIVE
    SHOW[runtime.showcase] --> AS
    SHOW --> MEM
    SRV["server.prod / server.dev"] --> ROUTES
    SRV --> DB
    SRV --> AS
    WP["web.storefront / backoffice / calculator"] --> HC
    WP --> SF
    WP --> BR
    WD["web.demo / demo-calculator"] --> SHOW
    WD --> SF
    WD --> BO
    WD --> BR
  end
```

1. `modules/<ctx>/01-c-core` → `modules/shared` only (unchanged).
2. `modules/<ctx>/02-*` → its own core (+ `platform` for JVM adapters, + `json` for JSONB). Never another context's
   adapters. The one cross-context exception is explicit: `notifications/02-i-events` (the `EventBus` ACL) reads the
   `ordering` and `artwork` cores' events (`crossContextAdapterDeps` in `build.mill`).
3. `modules/<bff>/01-c-api` → domain cores (models only, by convention). `01-c-core` (`*Live`) → `01-c-api`. Only
   `apps/*` may depend on a BFF `01-c-core`; `02-i-http` binds routes to the trait and gets the `*Live` instance from
   the server.
4. `ui/*` → `ui/*`, `modules/<bff>/01-c-api`, domain cores, `json` where a client-side codec is needed (studio).
   **Never** `*Live`, `02-o-memory`, `02-o-db`, `apps/*`. `ui/http-client` is the only `ui` module that sees
   `01-i-http-api`.
5. `apps/web/{storefront,backoffice,calculator,studio}` → `ui/*` + `ui/http-client` + `ui/browser`. **No** `apps/runtime`.
6. `apps/web/demo*` → `ui/*` + `ui/browser` + `apps/runtime/showcase`. **No** `ui/http-client`.
7. `apps/server/*` → `modules/**` + `platform` + `apps/runtime/{wiring,seed}`; only `server/dev` may see
   `demo-data` / `showcase`. This replaces today's "`backend.app` MUST NOT depend on `backend.sample`" comment.

Plus: `ui/kit` depends on nothing in `modules/` (it is domain-free).

Rules 5 and 6 are what the bundle numbers in §2 depend on. With the graph shaped this way most violations are compile
errors, not review comments. The rest are guarded by `./mill verifyDeps` (root `build.mill`, first step of the CI
`build` job): it walks every main module's transitive `moduleDeps` / `compileModuleDeps` / `runModuleDeps` (test
modules are exempt) and fails with the offending path, e.g.
`[5: production web bundles never depend on apps.runtime.*] apps.web.storefront → apps.runtime.showcase.js`.

## 5. Module-by-Module Moves

| Today | Target | Notes |
|---|---|---|
| `backend/platform` | `platform/` | unchanged content |
| `backend/shared`, `backend/<ctx>/**` | `modules/shared`, `modules/<ctx>/**` | `git mv`, package names unchanged |
| `backend/json`, `backend/api-kernel` | `modules/json`, `modules/api-kernel` | |
| `backend/storefront`, `backend/backoffice` | `modules/<bff>/01-c-api` + `01-c-core` | split the `trait` + `*Models` + `PriceMatrixTiers` from `*FacadeLive` + translators |
| `backend/<bff>/01-i-http-api`, `02-i-http` | `modules/<bff>/01-i-http-api`, `02-i-http` | `01-i-http-api` now depends on `01-c-api` only |
| `backend/sample` `InMemory*Repository`, `*SampleWiring` | `modules/<ctx>/02-o-memory` | cross; `ContextDbModule` tests depend on their own `02-o-memory`, `includeSampleInTests` disappears |
| `backend/sample` `Sample*` fixtures, `SampleCompanyRegistry` | `apps/runtime/demo-data` | |
| `backend/sample` `SampleShowcaseRuntime` | `apps/runtime/showcase` | becomes `AppAssembly` + memory adapters + fixtures |
| `backend/sample` `ShowcaseFacade`, `DomainBridges` | test sources of `apps/runtime/showcase` | used only by `Sample*Spec`; merge the capacity bridge into `ManufacturingCapacityBridge(busyPeriods)` |
| `backend/sample/src/test` (`StorefrontFacadeSpec`, `BackofficeFacadeSpec`, ...) | `apps/runtime/showcase` tests | they are full-graph facade tests |
| `backend/app-wiring` | `apps/runtime/wiring` | + new `AppAssembly` |
| `backend/catalog-seed` | `apps/runtime/seed` | |
| `backend/app-server`, `app`, `app-dev` | `apps/server/core`, `prod`, `dev` | |
| `modules/ui-core` | `ui/kit`, `ui/shared`, `ui/configurator`, `ui/storefront`, `ui/calculator` | `AppTheme` and `Translations` split along the same lines (§7) |
| `modules/ui-admin-core` | `ui/backoffice` | `BackofficeClient` deleted (§7) |
| `modules/ui-editor-core` | `ui/studio` | |
| `modules/ui-browser`, `ui-http-client` | `ui/browser`, `ui/http-client` | `http-client` no longer depends on any app |
| `modules/ui` | `apps/web/demo` | in-memory only |
| *(new)* | `apps/web/storefront` | HTTP only |
| `modules/ui-admin` | `apps/web/backoffice` | HTTP only |
| `modules/ui-calculator` | `apps/web/calculator` + `apps/web/demo-calculator` | `MPCalculator.mount` JS API unchanged |
| `modules/ui-editor` | `apps/web/studio` | |
| `ui-core` / `ui-admin-core` JVM UI tests | `ui/storefront`, `ui/backoffice` tests; unified storefront→backoffice E2E in a test-only `ui/e2e` (JVM) on `apps.runtime.showcase.jvm` | |

Mill namespaces follow the folders: `./mill apps.web.storefront.fullLinkJS`,
`./mill 'modules.ordering.02-o-db.test'`, `./mill ui.backoffice.jvm.test`, `./mill apps.server.dev.run`.
Each top folder gets its own `package.mill`, like `backend/` today. The shared traits stay in `build.mill`.

## 6. Frontend Apps & Deployments

| Site | Path | Module | Mode |
|---|---|---|---|
| GitHub Pages | `/` (+ `/#/admin`) | `apps/web/demo` | in-memory showcase, storefront + backoffice share one runtime |
| GitHub Pages | `/calculator/` | `apps/web/demo-calculator` | in-memory showcase |
| GitHub Pages | `/editor/` | `apps/web/studio` | IndexedDB (local-first) |
| Docker / staging / prod | `/` | `apps/web/storefront` | HTTP |
| Docker / staging / prod | `/admin/` | `apps/web/backoffice` | HTTP |
| Docker / staging / prod | `/calculator/` | `apps/web/calculator` | HTTP (`apiBaseUrl` mount option) |
| Docker / staging / prod | `/editor/` | `apps/web/studio` | IndexedDB + HTTP sync |

- **Drop the standalone backoffice demo** (`/admin/` on GitHub Pages). It boots its own separate in-memory runtime,
  so it never sees orders placed in the storefront demo. The unified demo's `#/admin` already covers it. Redirect
  `/admin/` → `/#/admin` on Pages.
- **Boot code lives in the `ui/*` libraries, not in the entrypoints.** Each app exposes something like
  `StorefrontBoot.run(ports: StorefrontPorts, host: StorefrontHost)`, where the ports are the facade, uploads, blob
  links and network activity, and the host is the browser glue. Each `apps/web/*` `Main` is then ~20–40 lines that
  build the ports. Today `modules/ui/Main.scala` is 342 lines, mostly storefront glue. The design-studio iframe
  opener moves to `ui/storefront/src/main/scala-js`.
- **Demo-only coupling stays in `apps/web/demo`**: `onOpenAdmin` / `onBackToStorefront`, backoffice → storefront
  `refreshCatalog`, `demoOtpCode`, `BrowserBlobStore`, `ProductionPdfDispatcher.loop`. In production, "Open admin"
  is a plain link to `/admin/`.
- **Production apps default `apiBaseUrl` to the page origin.** Same-origin Caddy deployments then no longer need
  `/env-config.js`. It stays only as an override for a cross-origin API.
- `scripts/dev.scala`: `site` builds the Pages set and `site-prod` builds the Docker set (`--prod` already meant
  `fullLinkJS`).
  `frontend` serves the demo bundles and `frontend-api` / `fullstack` serve the production bundles against the local
  API. `Dockerfile.web` copies the `--prod` site.

## 7. UI Library Split Details

- **`ui/kit`** (depends ONLY on kyo-ui, kyo-i18n; no `modules/*`, so it can be published as open-source components): `ActionMenu`, `ComboBox`, `ConfirmDialog`,
  `Controls`, `DataTable`, `Icons`, `LoadingIndicators`, `NetworkActivity`, `SignalOps`, `SplitRatio`, `TabBar`,
  `ToastState`, `FileDropRegistry`, `task/Loaders`, `ThemeController`, and the `AppTheme` palette, tokens and base
  sheet (`themeStylesheet`, `motionStylesheet`, `documentCss`). Also the i18n machinery (`AppI18n`, bundle
  composition) and the keys used by kit components.
- **`ui/shared`**: domain-aware widgets used by more than one app (`ArtworkComponents`, `CompanyLookup`,
  `LineSpecFormat`, `PriceMatrixView`, `ProductionNoteEditor`, the domain parts of `CommonComponents`), the upload
  ports (`files/*`), and their i18n keys.
- **`ui/configurator`**, **`ui/storefront`**, **`ui/calculator`**: each owns its stylesheet section (`AppTheme` today
  holds the storefront and `calculatorStylesheet` side by side) and its Fluent bundle. `ui/backoffice` composes
  kit + shared + its own bundle instead of the whole storefront `Translations`.
- **Delete `BackofficeClient`** (and `BackofficeClient.fromFacade`). `ui/backoffice` takes a `BackofficeFacade`
  like the storefront takes a `StorefrontFacade`. `BackofficeUploads.issueOf` moves next to `UploadIssue` in
  `ui/shared`. `HttpClients.backoffice` returns the `HttpBackofficeFacade` directly.
  *Done* ([changelog](../changelog/2026-12-09-remove-backoffice-client.md)): until `ui-core` is split,
  `UploadIssue.fromBackoffice` and `UploadTransport.ofBackoffice` live in `ui/core` (`mpbuilder.ui.files`), and
  `ui/http-client` no longer depends on `ui/backoffice`.

*Done* ([changelog](../changelog/2026-12-09-split-ui-core.md)), with these refinements:

- **Kit i18n is generic.** `AppI18n[L]` takes the host's language type and a `L => Locale` mapping; `ui/shared`'s
  `Languages` maps `mpbuilder.shared.Language` and builds every app's runtime (`Languages.init(lang, bundles*)`).
  Kit components need no Fluent keys: their few strings (data table chrome, language / theme switches) ship as
  built-in EN/CS `KitLabels` picked by `Locale`, because they render inside attributes of already reactive views.
- **Domain bits left the kit:** `BadgeTone`/badges and `QrCodeVisual` moved into the kit, the domain labels stay in
  `ui/shared` `CommonComponents`; `FileDropRegistry` is `DropZoneRegistry[BrowserPickedFile]`; the price-matrix
  skeleton moved from `LoadingIndicators` to `PriceMatrixView`.
- **CSS & keys by ownership.** Every stylesheet rule, `documentCss` line and Fluent key sits in the lowest library
  whose components use it (kit → shared → configurator → storefront / calculator; backoffice and studio sit on
  shared). App pages render `StorefrontTheme.pageStylesheet`, `AdminTheme.adminStylesheet`,
  `CalculatorTheme.widgetStylesheet` and, for the studio, kit + shared. `ui.e2e.test` asserts EN/CS parity and that
  no key is defined by two bundles.
- **`ui/e2e`** (JVM tests only) holds the storefront → backoffice flows that used to live in `BackofficeUiSpec`.

Honest caveat: this split saves **no bundle bytes by itself**. Scala.js DCE is whole-program, so code that is
unreachable today is already dropped (e.g. `CalculatorView` contributes 0 KB to `ui`). What the split buys:

- the dependency rules in §4
- smaller incremental compiles: editing a backoffice view no longer recompiles the storefront, calculator or studio
- reuse of the kit without the storefront
- clear ownership of CSS and i18n keys

## 8. Backend Runtimes

| Runtime | Entrypoint | Adapters | Data |
|---|---|---|---|
| in-memory | `apps/server/dev` `MemoryMain` | `02-o-memory` | `seed` + `demo-data` |
| dev Postgres | `apps/server/dev` `DevPostgresMain` | `02-o-db` | `seed` + `demo-data` seeders |
| staging | `apps/server/prod` `ProdMain` | `02-o-db`, ARES, GCS/file blobs, SMTP | `seed` only |
| production | `apps/server/prod` `ProdMain` | same as staging | `seed` only |
| browser demo | `apps/web/demo*` | `02-o-memory` (JS) | `seed` + `demo-data` |

**Staging is not a module.** It is the production binary and the production web bundles with a different
environment (`ConfigReaders`), as `deploy/staging` already does. A module per environment would only add ways for
staging to drift from production.

**`AppAssembly`** (cross, `apps/runtime/wiring`) replaces the duplicated halves of `SampleShowcaseRuntime.make` and
`PostgresRuntime.services`:

```scala
/** Per-context services built over one adapter family (memory or Postgres). */
trait ContextAdapters:
  def catalog: CatalogService < Sync
  def pricing(capacity: DynamicPricingContext < Async): PricingService < Sync
  def customers(bus: EventBus): CustomerService
  // ... identity, artwork, ordering, design, notifications, ids

object AppAssembly:
  /** EventBus, notification handler registration, capacity bridge, StorefrontFacade & BackofficeFacade. */
  def assemble(adapters: ContextAdapters, companyRegistry: CompanyRegistry, ...): Assembled < Async
```

`showcase` = `AppAssembly.assemble(MemoryAdapters(demoData))`, and `PostgresRuntime` =
`AppAssembly.assemble(PostgresAdapters(db))` plus readiness and housekeeping. The two facade constructors are then
called from exactly one place.

## 9. Beyond the Layout (next levers, in order)

### 9.1 JSON codec footprint: 40–44 % of every production bundle after the split

Codec code in the HTTP-only prototypes (JSON codecs + `kyo-schema` + API DTOs):

| Bundle | Codec bytes | Share of bundle |
|---|---|---|
| storefront | 3.3 MB of 8.2 MB | 40 % |
| backoffice | 4.1 MB of 9.3 MB | 44 % |
| calculator | 2.3 MB of 5.4 MB | 43 % |

`CatalogCodecs` alone is 721–993 KB for ~27 `Schema.derived` givens, about 27–37 KB per type. The `given`s are
lazy, so this is not eager initialization: the bytes are reachable, and each derived schema expands to a lot of
code. Things to investigate, cheapest first:

1. Check whether `Schema.derived` re-derives nested types inline instead of summoning the sibling `given`s. Link
   one type in isolation and diff the `fastLinkJS` output. If it does, reordering givens or making the nested
   instances explicit could shrink the codecs several-fold.
2. Check whether the client needs the full `Schema` (encoder + decoder + `Structure` metadata) or whether a
   decode-only / encode-only codec is enough per direction.
3. Report the expansion size upstream (add to [kyo-ecosystem-findings.md](kyo-ecosystem-findings.md)).
4. Only then consider splitting `modules/json` per context (`modules/<ctx>/01-c-json`). That cleans up the graph,
   but because DCE is per `given` it does not save bytes on its own.

Even the demo bundles still carry 257–282 KB of `kyo-schema` with no HTTP at all (part of it is the backoffice
`AgreementJson` import/export). Worth tracing once 9.1 is under way.

### 9.2 Smaller items, already listed in [storefront-js-bundle-size.md](storefront-js-bundle-size.md) §4

- Kyo `Frame` literals (~1 MB raw)
- `ESVersion.ES2021` output
- precompressed `zstd` / `gzip` sidecars with content-hashed `main.<hash>.js` and immutable caching

## 10. Migration Plan

Each step keeps `./mill __.compile __.test` green and EN/CS complete.

| PR | Scope | Bundle effect | Risk |
|---|---|---|---|
| 1 | **Mechanical move** to `platform/ modules/ ui/ apps/`: `git mv`, new `package.mill` files, `dev.scala` / Docker / CI / CLAUDE.md / skills paths. No code changes — **done** (PR "move modules (1/6)") | none | low (large diff, but only renames) |
| 2 | **Entrypoint split**: `apps/web/{demo,demo-calculator,storefront,backoffice,calculator,studio}`, boot code moved into `ui/*`, remove every `apiBaseUrl match`, same-origin default, `site` / `site-prod`, `Dockerfile.web`, drop the `/admin/` demo — **done** (stacked PR "one web bundle per app × mode (4/6)", measured in §2) | **all of §2** | medium (deploy pipeline) |
| 3 | **Delete `BackofficeClient`**, make `ui/http-client` independent of the apps — **done** | none (–560 lines) | low |
| 4 | **Split `ui-core`** into `kit / shared / configurator / storefront / calculator`, split `AppTheme` and `Translations` — **done** (stacked PR "split ui/core (3/6)") | none (compile time, graph) | medium (CSS & i18n keys) |
| 5 | **Backend runtime**: `02-o-memory` per context, `demo-data`, `AppAssembly`, merge capacity bridges, move facade specs. **Done** (`refactor/memory-adapters-app-assembly`, see [changelog](../changelog/2026-12-09-memory-adapters-app-assembly.md)) | none on prod; small on the demo | medium |
| 6 | **BFF contract split** (`01-c-api` / `01-c-core`) + `verifyDeps` CI check — **done** (`refactor/bff-api-split-dep-guard`, see [changelog](../changelog/2026-12-10-bff-api-split-dep-guard.md)) | none (storefront `fullLinkJS` unchanged); enforces rules 1–7 | low |
| 7 | **Codec footprint** investigation (§9.1) | likely the largest remaining win | unknown |

PR 2 can also land *before* PR 1 under today's names (`ui-storefront`, etc.) if the size win is wanted first. It
is a self-contained change. Doing the move first avoids renaming the new modules twice.

### 10.1 As landed — deviations from the plan

- **Order and stacking.** The PRs landed as one stack: move (1/6) → `BackofficeClient` (2/6) → `ui-core` split (3/6)
  → web bundles per mode (4/6) → `02-o-memory` / `AppAssembly` (5/6) → BFF split + guard (6/6). Table row numbers
  above are the plan's, not the stack's. PR 5 was first written in parallel on top of PR 1 and then joined the stack
  by merging PR 4's branch into it (no history rewrite).
- **`ui/e2e`** is a JVM test module (`ui.e2e.test`) that did not exist in the plan's tree: it holds the
  storefront → backoffice flows and the EN/CS bundle-completeness / single-owner check over one
  `SampleShowcaseRuntime`. Its main module is empty, so the guard treats it as a `ui.*` module with no deps beyond `ui/*`.
- **`scripts/dev.scala site-prod`**, not `site --prod`: `--prod` already meant `fullLinkJS` (§6).
- **`/env-config.js` survives** in `Dockerfile.web`: same-origin production apps no longer need it, but the Design
  Studio uses it to find the API at all (the same bundle runs local-only on GitHub Pages), and it remains the
  override for a cross-origin API.
- **Contract specs see fixtures.** `02-o-db` test modules depend on `apps.runtime.seed` (catalog, pricing) or
  `apps.runtime.demo-data` (customers, ordering, artwork) through `ContextDbModule.contractFixtures`, since their specs
  round-trip the real sample records. Test modules are exempt from rules 1–7.
- **`02-i-http` does not depend on `*Live`** (the diagram used to draw `ROUTES --> LIVE`): routes take the facade
  trait, and `apps/server` passes the `*Live` built by `AppAssembly`.
- **Facade factories moved to the implementation**: `StorefrontFacade.make` / `BackofficeFacade.make` became
  `StorefrontFacadeLive.make` / `BackofficeFacadeLive.make` in `01-c-core`, so the `01-c-api` companion is gone and
  nothing outside `apps/` can construct a facade.
- **No BFF unit tests to move.** The facade specs are full-graph composition tests and stay in
  `apps/runtime/showcase` (PR 5); the BFF `01-c-core` modules have no test module.
- **The guard covers more than rules 4–7**: also rule 1 (context cores), rule 2 (adapters, with the
  `02-i-events` exception), rule 3 (BFF `01-c-api` / `01-c-core` consumers), "only `ui/http-client` sees
  `01-i-http-api`", `ui/kit` domain-free, and `apps.web.studio` under rule 5.

## 11. Considered & Rejected

- **Splitting each domain core into `model` and `service` modules** so that production web apps cannot see
  `*ServiceLive`. Production bundles already drop the services through DCE (domain cores fall from 1056 KB to
  319 KB in the storefront prototype), and the split would double the number of context modules. The BFF
  `01-c-api` split gives the useful guarantee at the facade boundary for a fraction of the churn.
- **Keeping the runtime switch and relying on Scala.js module splitting** (`ModuleSplitStyle`) to load one branch
  lazily. That needs ES modules, which disables Closure (see
  [visual-editor-architecture.md](visual-editor-architecture.md)) and costs more than it saves.
- **A module per environment** (staging/prod): environments are configuration (§8).
- **Moving the backend out of Scala.js entirely** (HTTP-only frontends). The static GitHub Pages demo is a stated
  goal (PLAN.md, "zero-backend static demo"). The split keeps it at no cost to production.
