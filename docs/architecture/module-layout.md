# Module Layout — `platform/` · `modules/` · `ui/` · `apps/`

The repository is organized as a modular monolith with four top-level folders, each owning its own `package.mill`. Mill module paths mirror the directory structure (for example, `modules/ordering/02-o-db` → `modules.ordering.02-o-db`).

> Historical migration notes and before/after bundle-size measurements live in [archive/module-layout-restructure.md](../archive/module-layout-restructure.md).

## 1. Top-Level Folders

| Folder | Role | Allowed Dependencies |
|---|---|---|
| `platform/` | JVM infrastructure submodules (`config`, `db`, `blob`, `mail`, `pdf`) wrapping third-party libraries into Kyo APIs + `*Config` — each pulls only its own SDK | `modules/shared` (and other `platform/*`) |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters), the shared kernels (`shared`, `api-kernel`, `json`), and the Storefront / Backoffice BFFs | Context core: `modules/shared` only; context adapter: own core, `modules/shared`, `modules/json`, `platform/*` (+ explicit `crossContextAdapterDeps`); BFF `01-c-api`: `modules/shared` & context cores |
| `ui/` | Cross-compiled Kyo UI libraries — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api`, domain cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`) — never a BFF `01-c-core`, `02-o-*`, `02-i-http`, or `apps/` |
| `apps/` | Composition roots — the **only** layer that picks adapters: `runtime/` (`AppAssembly`, seed, demo-data, showcase), `server/` (JVM API servers), `web/` (Scala.js bundles) | Anything, except: production web bundles never `apps/runtime/*`; demo web bundles never `ui/http-client`; `apps/server/prod` never `showcase` or `demo-data`. Only `apps/` may depend on a BFF `01-c-core`. |

### Directory Structure

```text
platform/                         JVM infrastructure submodules (each pulls only its own SDK)
  config/                         EnvReader over Kyo System.Parser
  db/                             kyo-sql Database pool, Migrations, PostgresIdSequence, SqlColumns, SqlWhere
  blob/                           LocalFileBlobStorage, GcsBlobStorage
  mail/                           MailClient, SmtpClient, FileDropMailClient, FilteredMailClient
  pdf/                            PDFBox primitives, Chromium HTML→PDF, Ghostscript CMYK/ICC

modules/                          bounded contexts + shared kernels + BFFs
  shared/                         top kernel: opaque IDs, Money, LocalizedString, EventBus, Validation, Effects
  api-kernel/                     transport kernel shared by both BFF APIs (ApiError, ApiConventions, ApiServer)
  json/                           kyo-schema codecs for public domain types (HTTP wire + JSONB)
  catalog/        01-c-core  02-o-db  02-o-memory
  pricing/        01-c-core  02-o-db  02-o-memory
  customers/      01-c-core  02-o-db  02-o-memory  02-o-ares
  identity/       01-c-core  02-o-db  02-o-memory
  artwork/        01-c-core  02-o-db  02-o-memory
  ordering/       01-c-core  02-o-db  02-o-memory
  manufacturing/  01-c-core            02-o-memory
  design/         01-c-core  02-o-db  02-o-memory  02-o-pdf
  notifications/  01-c-core  02-o-db  02-o-memory  02-o-templates  02-o-email  02-i-events
  storefront/     01-c-api   01-c-core  01-i-http-api  02-i-http
  backoffice/     01-c-api   01-c-core  01-i-http-api  02-i-http

ui/                               cross-compiled Kyo UI libraries (no entrypoints)
  kit/                            domain-free components, theme tokens, AppI18n, KitLabels, Loaders, NetworkActivity
  shared/                         shared domain widgets, upload ports, Languages, SharedTranslations, SharedTheme
  browser/                        JS-only DOM / localStorage / hash routing / file-picker glue
  http-client/                    HttpStorefrontFacade, HttpBackofficeFacade, upload transport (JVM kyo-http / JS fetch)
  configurator/                   product configurator shared by storefront & calculator
  storefront/                     storefront state, views, theme, i18n (+ scala-js StorefrontBoot & studio iframe glue)
  calculator/                     embeddable calculator view, theme, i18n (+ scala-js CalculatorBoot)
  backoffice/                     staff backoffice state, views, theme, i18n (+ scala-js BackofficeBoot)
  studio/                         Design Studio editor controller, views, theme, i18n (+ scala-js BrowserEditor, IndexedDB)
  e2e/                            JVM-only cross-app UI tests (storefront → backoffice flows, EN/CS bundle completeness)

apps/                             composition roots
  runtime/                        cross-compiled (JVM + JS)
    wiring/                       AppAssembly: single service graph over any ContextAdapters + ACL bridges
    seed/                         bootstrap catalog & pricing data (used by prod and dev)
    demo-data/                    demo customers, staff, orders, artworks, company registry fixtures (dev/demo only)
    showcase/                     in-memory runtime: AppAssembly over MemoryAdapters + demo-data
  server/                         JVM
    core/                         ApiHttpServer, SystemRoutes, AppRuntime, AppServer, Throttles, HttpConfig
    prod/                         ProdMain, ConfigReaders, PostgresAdapters, PostgresRuntime (prod & staging binary)
    dev/                          MemoryMain, DevPostgresMain, demo seeders
  web/                            Scala.js — one Mill module = one main.js bundle
    demo/                         GitHub Pages: unified storefront + #/admin over showcase
    demo-calculator/              GitHub Pages: calculator widget over showcase
    storefront/                   Docker: production storefront over HTTP
    backoffice/                   Docker: production backoffice over HTTP (/admin/)
    calculator/                   Docker: production embeddable calculator over HTTP (/calculator/)
    studio/                       both sites: Design Studio (/editor/)
```

## 2. Dependency Graph & `./mill verifyDeps`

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
  DB --> PLAT["platform.*"]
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

Layering rules are enforced automatically by `./mill verifyDeps` (defined at the bottom of `build.mill` and run first in CI, before compilation). It walks every **main** module's transitive `moduleDeps`, `compileModuleDeps`, and `runModuleDeps` (test modules are exempt) and fails with the shortest offending dependency path:

0. **Platform submodule isolation:** `platform.*` depends **only** on `modules.shared` and other `platform.*` submodules.
1. **Context core isolation:** `modules.<ctx>.01-c-core` depends **only** on `modules.shared`.
2. **Context adapter isolation:** `modules.<ctx>.02-*` depends directly only on its own context, `modules.shared`, `modules.json`, `platform.*`, and explicit entries in `crossContextAdapterDeps` in `build.mill` (currently only `modules.notifications.02-i-events` → `modules.ordering.01-c-core`, `modules.artwork.01-c-core` for the `EventBus` ACL). It can never depend on another context's adapters, `ui.*`, or `apps.*`.
3. **BFF contract vs implementation:** `modules.<bff>.01-c-api` depends only on `modules.shared` and context `01-c-core`s. Only composition roots (`apps.*`) may depend on a BFF `01-c-core` (`*FacadeLive`); everything else programs against `01-c-api`.
4. **UI layer boundaries:** `ui.*` never depends on a BFF `01-c-core`, any `02-o-*` / `02-i-http` adapter, or `apps.*`. Only `ui.http-client` may depend on a BFF `01-i-http-api`. `ui.kit` is domain-free and may not depend on anything under `modules.*`.
5. **Production web bundle purity:** `apps.web.{storefront,backoffice,calculator,studio}` never depend on `apps.runtime.*` (preventing in-memory services or demo fixtures from entering production JS bundles).
6. **Demo web bundle purity:** `apps.web.demo*` never depend on `ui.http-client` (keeping HTTP transport and wire codecs out of the static demo bundles).
7. **Production server purity:** `apps.server.prod` never depends on `apps.runtime.showcase` or `apps.runtime.demo-data`.
8. **Kit catalog purity:** `apps.web.kit-catalog` depends only on `ui.kit` (the catalog doubles as the compile-time proof that the kit is self-contained).

## 3. Bounded Context Conventions (`01-c-core` vs `02-*`)

Every bounded context under `modules/<ctx>/` follows a numbered hexagonal naming convention (`01-` = core/contract, `02-` = adapters; `c` = core, `i` = inbound, `o` = outbound):

- **`01-c-core` (JVM + JS, `DomainCoreModule`):** Pure domain models, value objects, validation rules, domain services, and repository/outbound port traits (`private[<ctx>]`). Cross-compiles to both JVM and Scala.js and depends strictly on `modules/shared`.
- **`02-o-memory` (JVM + JS, `ContextMemoryModule`):** Reference in-memory (`AtomicRef`) repository adapters and service constructors (`<Ctx>Memory`). Depends only on its own `01-c-core`; seed data is passed in as plain parameters. Serves both the browser showcase and the reference side of every `02-o-db` contract test.
- **`02-o-db` (JVM, `ContextDbModule`):** PostgreSQL repository adapters (kyo-sql) and per-schema SQL migrations (`db/migration/<ctx>/V*.sql`). Its test suite runs the same behavioural contract against both `02-o-memory` and PostgreSQL (`kyo-pod` or `TEST_DATABASE_URL`).
- **Specialized adapters (`02-o-*` / `02-i-*`):**
  - `customers/02-o-ares` (JVM + JS): Czech ARES company registry lookup (`kyo-http` on JVM, `window.fetch` in JS).
  - `design/02-o-pdf` (JVM): 3-stage manufacturing PDF renderer over `platform.pdf`.
  - `notifications/02-o-templates` (JVM + JS): EN/CS email templates and branding.
  - `notifications/02-o-email` (JVM): `EmailNotificationSender` over `platform.mail`'s `MailClient`.
  - `notifications/02-i-events` (JVM + JS): `EventBus` ACL translating ordering/artwork events into customer notifications.

## 4. BFF Split (`01-c-api` · `01-c-core` · `01-i-http-api` · `02-i-http`)

The two backends-for-frontends (`modules/storefront` and `modules/backoffice`) are each split into four modules so consumers only see the contract they need:

- **`01-c-api` (JVM + JS):** The facade trait (`StorefrontFacade` / `BackofficeFacade`) and its view/command/error models. Consumed by `ui/*`, `01-i-http-api`, `02-i-http`, and `ui/http-client`.
- **`01-c-core` (JVM + JS):** The live implementation (`StorefrontFacadeLive` / `BackofficeFacadeLive` and their `.make` factories) plus translators. Orchestrates public context APIs; **only `apps/`** (`AppAssembly`) depends on it.
- **`01-i-http-api` (JVM + JS):** HTTP wire DTOs, kyo-schema codecs, and URL route definitions (`StorefrontApi` / `BackofficeApi`). Shared by `02-i-http` (server) and `ui/http-client` (client).
- **`02-i-http` (JVM):** kyo-http `HttpRoute`s and handlers bound to the `01-c-api` facade trait (the server supplies the `*FacadeLive` instance at startup).

## 5. UI Library Purity (`ui/`)

All `ui/*` libraries (except the JS-only `ui/browser` and JVM-only `ui/e2e`) cross-compile to JVM and Scala.js so UI logic, RBAC, and translations are tested directly on the JVM:

- **Domain-free kit (`ui/kit`):** Zero dependencies on `modules/*` (not even `modules/shared`). Contains generic components (`ComboBox`, `DataTable`, `Controls`, `Icons`, `LoadingIndicators`, `NetworkActivity`, `ToastState`, `Loaders`), theme tokens (`KitTheme`, `ThemeController`), and generic i18n plumbing (`AppI18n[L]`, built-in EN/CS `KitLabels`).
- **No `org.scalajs.dom` in shared sources:** Shared `src/main/scala` folders across `ui/*` never import `org.scalajs.dom` and never depend on `apps/runtime/showcase`. Browser-specific code lives in `ui/browser` and in each library's `src/main/scala-js` boot module (`StorefrontBoot`, `BackofficeBoot`, `CalculatorBoot`, `BrowserEditor`), which wires DOM glue and ports into the shared views.
- **Lowest-owner CSS and i18n:** Stylesheet rules and Fluent translation keys live in the lowest UI library whose components use them (`kit` → `shared` → `configurator` → `storefront` / `calculator`; `backoffice` and `studio` sit on `shared`). `ui.e2e.test` verifies EN/CS parity and single ownership of every Fluent key.

## 6. Composition Roots (`apps/`) & Per-Mode Web Bundles

`apps/` is the only layer that selects concrete adapters and builds runnable artifacts:

- **Single service graph (`apps/runtime/wiring`):** `AppAssembly.assemble(adapters: ContextAdapters, …)` wires the `EventBus`, ACL bridges, and both `*FacadeLive` instances once. `apps/runtime/showcase` runs `AppAssembly` over `MemoryAdapters` (`02-o-memory` + `seed` + `demo-data`); `apps/server/prod` runs `AppAssembly` over `PostgresAdapters` (`02-o-db` + `seed` only).
- **Servers (`apps/server/*`):** `core` holds the shared `ApiHttpServer`, system routes, throttles, and lifecycle; `prod` (`ProdMain`) is the single binary for both staging and production (configured strictly via environment variables in `ConfigReaders`); `dev` provides `MemoryMain`, `DevPostgresMain`, and demo seeders.
- **Per-mode web bundles (`apps/web/*`):** Each Scala.js bundle is a thin entrypoint (~20–40 lines) for one **app × mode** pair, with no runtime mode switch. Because the dependency graph separates modes at compile time, production bundles cannot link in-memory services or demo fixtures, and demo bundles cannot link `ui/http-client`.

| Module | Site & Path | Mode | Entrypoint |
|---|---|---|---|
| `apps.web.demo` | GitHub Pages `/` (+ `#/admin`; `/admin/` redirects here) | In-memory showcase (storefront + backoffice share one `SampleShowcaseRuntime`) | `mpbuilder.ui.Main` |
| `apps.web.demo-calculator` | GitHub Pages `/calculator/` | In-memory showcase | `mpbuilder.calculator.DemoCalculatorWidget` |
| `apps.web.storefront` | Docker `/` | HTTP (`StorefrontFacade` via `ui/http-client`) | `mpbuilder.ui.StorefrontMain` |
| `apps.web.backoffice` | Docker `/admin/` | HTTP (`BackofficeFacade` via `ui/http-client`) | `mpbuilder.admin.AdminMain` |
| `apps.web.calculator` | Docker `/calculator/` | HTTP (`apiBaseUrl` mount option or page origin) | `mpbuilder.calculator.CalculatorWidget` |
| `apps.web.studio` | Both sites `/editor/` | IndexedDB, + HTTP sync when given an API (`__API_BASE_URL__` / `?api=`) | `mpbuilder.editor.EditorMain` |
| `apps.web.kit-catalog` | GitHub Pages `/kit/` and local `frontend` only (not in the Docker image) | none: interactive catalog of every `ui.kit` component | `mpbuilder.kitcatalog.KitCatalogMain` |

Demo-only coupling (storefront ↔ backoffice switching, catalog refresh on admin mutations, `demoOtpCode`, `BrowserBlobStore`, `ProductionPdfDispatcher.loop`) stays isolated inside `apps/web/demo`. The Design Studio (`apps/web/studio`) is always linked as its own bundle and embedded by the storefront via an iframe (`EmbedProtocol`).
