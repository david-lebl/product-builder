# Module Layout — `platform/` · `modules/` · `ui/` · `apps/`

A modular monolith in four top-level folders. Every folder with a `package.json` is a pnpm workspace package `@mpb/<name>` with sources in `src/` and tests in `test/`; dependencies between packages are declared in `package.json` (`workspace:*`) and only a package's `exports` can be imported.

## 1. Top-Level Folders

| Folder | Role | Allowed dependencies |
|---|---|---|
| `platform/` | Node infrastructure (`config`, `db`, `blob`, `mail`) wrapping third-party libraries — each pulls only its own SDK | `modules/shared`, other `platform/*` |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters), the kernels `shared` and `api-kernel`, and the Storefront / Backoffice BFFs | Context core: `modules/shared` only; context adapter: own core, `modules/shared`, `platform/*` (+ `crossContextAdapterDeps`); BFF `01-c-api`: `modules/shared` & context cores |
| `ui/` | Solid libraries — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api`, context cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`) — never a BFF `01-c-core`, a `02-*` adapter or `apps/` |
| `apps/` | Composition roots — the **only** layer that picks adapters: `runtime/`, `server/`, `web/` | Anything, except: production web bundles never `apps/runtime/*`; demo bundles never `ui/http-client`; `apps/server/prod` never `showcase` or `demo-data` |
| `fixtures/` | `@mpb/golden`: recorded values and HTTP exchanges, used by tests only | |

### Directory structure

```text
platform/
  config/                         EnvReader: typed, error-accumulating environment variables
  db/                             Database (postgres.js pool), migrations, postgresIdSequence, ./testing
  blob/                           local file and Google Cloud Storage adapters of BlobStorage
  mail/                           MailClient: SMTP, file drop, recipient filter

modules/
  shared/                         Result, branded ids, Money, decimals, LocalizedString, EventBus, BlobStorage, IdSequence
  api-kernel/                     endpoint contracts, typed client, error envelope; ./server: routes, OpenAPI, RateLimiter
  catalog/        01-c-core  02-o-db  02-o-memory
  pricing/        01-c-core  02-o-db  02-o-memory
  customers/      01-c-core  02-o-db  02-o-memory  02-o-ares
  identity/       01-c-core  02-o-db  02-o-memory
  artwork/        01-c-core  02-o-db  02-o-memory
  ordering/       01-c-core  02-o-db  02-o-memory
  manufacturing/  01-c-core           02-o-memory
  design/         01-c-core  02-o-db  02-o-memory  02-o-pdf
  notifications/  01-c-core  02-o-db  02-o-memory  02-o-templates  02-o-email  02-i-events
  storefront/     01-c-api   01-c-core  01-i-http-api  02-i-http
  backoffice/     01-c-api   01-c-core  01-i-http-api  02-i-http

ui/
  kit/                            domain-free components, theme tokens, AppI18n, ref / derived / run / Loaders
  testkit/                        jsdom mount and interaction helpers (tests only)
  files/                          upload ports: UploadTransport, FileSlicer, UploadIssue, BlobLinks
  shared/                         shared domain widgets, browser glue, Languages, SharedTheme
  http-client/                    HTTP implementations of the facades and the upload transport
  configurator/                   product configurator shared by storefront & calculator
  storefront/  calculator/  backoffice/  studio/
  e2e/                            tests spanning apps (storefront → backoffice, EN/CS bundle completeness)

apps/
  runtime/
    wiring/                       assembleApp: the single service graph over any ContextAdapters
    seed/                         bootstrap catalog & pricing data (production and dev)
    demo-data/                    demo customers, staff, orders, artworks, company registry fixtures (dev/demo only)
    showcase/                     createShowcaseRuntime: assembleApp over the memory adapters + demo-data
  server/
    core/                         createApiServer, system routes, AppRuntime, runServer
    prod/                         main.ts, ConfigReaders, createPostgresAdapters, openPostgresRuntime
    dev/                          memory-main.ts, postgres-main.ts, demo seeder
  web/                            one folder = one main.js bundle (see section 6)
```

## 2. Dependency Rules: `pnpm verify-deps`

```mermaid
graph TD
  subgraph modules
    SH[shared]
    CORE["ctx/01-c-core"] --> SH
    MEM["ctx/02-o-memory"] --> CORE
    DB["ctx/02-o-db"] --> CORE
    API["bff/01-c-api<br/>facade type + models"] --> CORE
    LIVE["bff/01-c-core<br/>create*Facade"] --> API
    WIRE_API["bff/01-i-http-api"] --> API
    ROUTES["bff/02-i-http"] --> WIRE_API
  end
  DB --> PLAT["platform/*"]
  subgraph ui
    KIT[ui/kit]
    USH[ui/shared] --> KIT
    USH --> API
    CONF[ui/configurator] --> USH
    SF[ui/storefront] --> CONF
    CALC[ui/calculator] --> CONF
    BO[ui/backoffice] --> USH
    STU[ui/studio] --> USH
    HC[ui/http-client] --> WIRE_API
  end
  subgraph apps
    AS["runtime/wiring<br/>assembleApp"] --> LIVE
    SHOW[runtime/showcase] --> AS
    SHOW --> MEM
    SRV["server/prod, server/dev"] --> ROUTES
    SRV --> DB
    SRV --> AS
    WP["web/storefront, backoffice, calculator"] --> HC
    WP --> SF
    WD["web/demo, demo-calculator"] --> SHOW
    WD --> SF
    WD --> BO
  end
```

`scripts/verify-deps.ts` (the first check of CI's build job) walks each package's transitive `dependencies` (`devDependencies` are exempt) and fails with the shortest offending path. It also reports every import that is not declared in the package's `package.json`. The rules:

1. **Platform isolation:** `platform/*` depends only on `modules/shared` and other `platform/*`.
2. **Core isolation:** a context's `01-c-core` depends only on `modules/shared`.
3. **Adapter isolation:** a context's `02-*` depends directly only on its own context, `modules/shared`, `platform/*` and explicit entries in `crossContextAdapterDeps` (currently only `modules/notifications/02-i-events` → the ordering and artwork cores, for the `EventBus` ACL). It never sees another context's adapters, `ui/*` or `apps/*`.
4. **BFF contract vs implementation:** `01-c-api` depends only on `modules/shared` and context cores. Only `apps/*` may depend on a BFF `01-c-core`; everything else programs against `01-c-api`.
5. **UI boundaries:** `ui/*` never depends on adapters or `apps/*`; only `ui/http-client` may see a BFF `01-i-http-api`; `ui/kit` is domain-free.
6. **Production web bundles** (`apps/web/{storefront,backoffice,calculator,studio}`) never depend on `apps/runtime/*`.
7. **Demo web bundles** (`apps/web/demo*`) never depend on `ui/http-client`.
8. **Production server** (`apps/server/prod`) never depends on `apps/runtime/showcase` or `apps/runtime/demo-data`.

## 3. Bounded Context Conventions (`01-c-core` vs `02-*`)

Folder names are numbered hexagonal layers (`01-` = core/contract, `02-` = adapters; `c` = core, `i` = inbound, `o` = outbound):

- **`01-c-core`:** domain models (Zod schemas), rules, services and outbound ports. Isomorphic: no Node API. The main export is the context's public API; repository ports, for its own adapters only, are the separate export `@mpb/<ctx>-core/ports`.
- **`02-o-memory`:** in-memory repositories and a `createMemory…Service(s)` factory; seed data is passed in as plain parameters. Isomorphic; serves the browser showcase and is the reference side of every `02-o-db` contract test.
- **`02-o-db`:** PostgreSQL repositories, a `createPostgres…Service(s)` factory and the schema's SQL migrations (`migrations/V*.sql`, listed in the exported `MigrationSet`). Its tests run the same behavioural contract against both `02-o-memory` and PostgreSQL.
- **Specialized adapters:**
  - `customers/02-o-ares`: Czech ARES company registry lookup on `fetch` (Node and browser).
  - `design/02-o-pdf`: the manufacturing PDF renderer; a stub so far (see [modules/design/README.md](../../modules/design/README.md)).
  - `notifications/02-o-templates`: EN/CS e-mail templates and branding (isomorphic).
  - `notifications/02-o-email`: `NotificationSender` over `platform/mail`'s `MailClient`.
  - `notifications/02-i-events`: `EventBus` ACL turning ordering/artwork events into customer notifications.

## 4. BFF Split (`01-c-api` · `01-c-core` · `01-i-http-api` · `02-i-http`)

The two backends-for-frontends (`modules/storefront`, `modules/backoffice`) are each split into four packages so consumers only see the contract they need:

- **`01-c-api`:** the facade type (`StorefrontFacade` / `BackofficeFacade`) and its view/command/error models. Consumed by `ui/*` and the HTTP packages.
- **`01-c-core`:** the implementation (`createStorefrontFacade` / `createBackofficeFacade`), orchestrating the contexts' public APIs; used only by `apps/runtime/wiring`.
- **`01-i-http-api`:** the HTTP contract (`StorefrontApi` / `BackofficeApi`): request schemas and endpoint definitions, shared by the server and `ui/http-client`.
- **`02-i-http`:** Fastify handlers calling the facade (`registerStorefrontRoutes` / `registerBackofficeRoutes`).

## 5. UI Libraries (`ui/`)

- **Domain-free kit (`ui/kit`):** no dependency on `modules/*`. Components, theme, reactive helpers and i18n runtime; API in its [README](../../ui/kit/README.md).
- **State and views are separate:** state classes and controllers hold `Ref`s and talk to the facade type; components render them. Browser-only code (hash routing, `localStorage`, file pickers) lives in `ui/shared/src/browser` and each library's `*-boot.tsx`; the app passes everything environment-specific as ports (`StorefrontPorts`, `BackofficePorts`).
- **Lowest-owner CSS and i18n:** rules and Fluent keys live in the lowest library whose components use them (`kit` → `shared` → `configurator` → `storefront` / `calculator`; `backoffice` and `studio` sit on `shared`). `ui/e2e` verifies EN/CS parity and single ownership of every key.

## 6. Composition Roots (`apps/`) & Per-Mode Web Bundles

- **Single service graph (`apps/runtime/wiring`):** `assembleApp(adapters, options)` wires the `EventBus`, the cross-context bridges and both facades once. `apps/runtime/showcase` runs it over the memory adapters, `apps/server/prod` over the PostgreSQL ones.
- **Servers (`apps/server/*`):** `core` holds the Fastify server, system routes, throttles and lifecycle; `prod` is the one binary for staging and production, configured only by environment variables (`ConfigReaders`); `dev` adds the in-memory and the demo-seeded PostgreSQL entrypoints. `pnpm build:server` bundles `prod` into a single file.
- **Per-mode web bundles (`apps/web/*`):** each is a thin `src/main.tsx` for one **app × mode** pair plus its static `index.html`, with no runtime mode switch. `scripts/web-apps.ts` lists the two sites made of them.

| Folder | Site & path | Mode |
|---|---|---|
| `apps/web/demo` | GitHub Pages `/` (+ `#/admin`; `/admin/` redirects here) | In-memory showcase shared by storefront and backoffice |
| `apps/web/demo-calculator` | GitHub Pages `/calculator/` | In-memory showcase |
| `apps/web/storefront` | Docker `/` | HTTP |
| `apps/web/backoffice` | Docker `/admin/` | HTTP |
| `apps/web/calculator` | Docker `/calculator/` | HTTP (`apiBaseUrl` mount option or page origin) |
| `apps/web/studio` | Both sites `/editor/` | IndexedDB, + HTTP sync when given an API (`__API_BASE_URL__` / `?api=`) |

Demo-only coupling (storefront ↔ backoffice switching, catalog refresh after admin mutations, demo OTP codes, browser blob store, in-page PDF queue) stays inside `apps/web/demo`. The Design Studio is always its own bundle, embedded by the storefront via an iframe.
