# AGENTS.md

This file provides guidance to AI assistants (Claude, Codex, Copilot, Cursor, …) and developers when working with code in this repository. (`CLAUDE.md` imports this file via `@AGENTS.md`.)

## Development Stage: Prefer Breaking Changes

The platform is under active development and **has never been deployed to production** — there are no external API consumers, no production databases, and no persisted user data to protect (the GitHub Pages site is an in-memory demo). Optimise for the cleanest design, not for compatibility:

- **Change things at the root.** Rename, reshape or delete types, fields, facade/port methods, HTTP routes and DTOs directly, and update every call site in the same change. Don't add deprecated aliases, overloads, adapters, shims, feature flags, `Option` fields kept "for old data", or parallel `v2` APIs.
- **Prefer a generic rewrite over a special case.** If a cleaner, more general abstraction makes the task (and future ones) simpler, do the rewrite rather than bolting another branch onto the old shape.
- **Delete dead code** you make obsolete instead of leaving it around "just in case".
- **Migrations & formats:** SQL migrations may be edited, squashed or renumbered rather than stacking corrective `V<n>` files (afterwards reset local databases, e.g. `docker compose down -v`; test databases are recreated per run). Likewise `DesignDocument` changes don't need decode migrations for old formats unless one is trivial — the rules below about never editing applied migrations and bumping format versions apply once there is a real deployment.
- **Still required:** keep everything compiling and all tests green, keep EN & CS translations complete, respect bounded-context boundaries, and update affected docs. Mention notable breaking changes in the PR description / changelog.

## Prerequisites & Stack

- **JDK 25** — **handled automatically**: `build.mill` pins `//| mill-jvm-version: temurin:25.0.1`, so `./mill` downloads (via Coursier, cached) and runs on Temurin 25 whatever `java`/`JAVA_HOME` the shell has. Just run `./mill …`; don't switch JDKs, `sdk use`, or export `JAVA_HOME` first. Never change it back to `system`.
- **Scala 3.9.0**, **Scala.js 1.22.0**, **Mill 1.1.3**
- **Backend: ZIO-native libraries only** — ZIO 2 + `zio-streams` (effects), `zio-prelude` (`Validation`), `jsoniter-scala` (JSON: wire, JSONB, browser), `zio-schema` (JVM only: describes the JSON for OpenAPI), Magnum (`magnumzio`, `magnumpg`) over the PostgreSQL JDBC driver + HikariCP (PostgreSQL 17), `zio-http` (Endpoint API routes, Netty server, generated OpenAPI, JVM client), ZIO Test (via `modules/testkit`'s `ZSpec`), Testcontainers (test databases). Zero Kyo anywhere in the project.
- **UI: Laminar 17.2.1 + ZIO (Scala.js)** — Airstream signals + `VarRef` (ZIO `Ref`-like API over Laminar `Var`), `UiRuntime` (runs ZIO programs from Laminar event handlers and tracks fibers), `Loaders` (Airstream observation + scoped ZIO fibers), pure-Scala Fluent i18n (`AppI18n`), plain CSS stylesheets, ZIO Test + `jsdom` (via `ui/testkit`'s `Dom` and root `package.json`).
- **Node.js + `npm ci`** (for `node_modules/jsdom`) must be installed at the repository root to run the Scala.js UI test suites (`ui.*.test`).
- **Docker or Podman** must be running for the `02-o-db`, `platform.db` and `apps.server.*` test suites (Testcontainers; the build points it at the active Docker context's socket, so colima works), or set `TEST_DATABASE_URL` to an existing PostgreSQL (role with `CREATEDB`)

## Build & Test Commands

This project uses **Mill** (`build.mill`).

```bash
# Compile everything (JVM + Scala.js)
./mill __.compile

# Run all tests (all backend bounded contexts + Scala.js Laminar UI suites on jsdom, all ZIO Test)
./mill __.test

# Module-graph layering rules (no compilation, CI runs it first); prints the offending dependency path on failure
./mill verifyDeps

# Targeted test suites
./mill apps.runtime.showcase.jvm.test   # full-graph StorefrontFacade / BackofficeFacade specs
./mill ui.kit.test
./mill ui.storefront.test
./mill ui.calculator.test
./mill ui.backoffice.test
./mill ui.e2e.test   # storefront → backoffice flows + EN/CS bundle completeness
./mill 'modules.pricing.01-c-core.jvm.test'

# Persistence contract tests (in-memory vs PostgreSQL via Testcontainers / TEST_DATABASE_URL) & live HTTP E2E
./mill 'modules.ordering.02-o-db.test'
./mill apps.server.prod.test
./mill apps.server.dev.test

# Formatting (scalafmt, .scalafmt.conf) — CI runs checkFormatAll (report-only for now)
./mill mill.scalalib.scalafmt/checkFormatAll
./mill mill.scalalib.scalafmt/reformatAll

# Assemble a site locally (fullLinkJS, one bundle per Mill invocation; add --fast for fastLinkJS)
./scripts/dev.scala site        # GitHub Pages demo set → out/site/ (demo, demo-calculator, studio, /admin/ → /#/admin redirect)
./scripts/dev.scala site-prod   # Docker image set → out/site-prod/ (storefront, backoffice, calculator, studio)

# Run local dev server (zero-copy serving from apps/web/*/src/main/resources & out/; supports --watch)
./scripts/dev.scala frontend --watch       # demo bundles, in-memory showcase
./scripts/dev.scala frontend-api --watch   # production bundles against a local in-memory API

# Run the API server (zio-http; Swagger UI at http://localhost:8080/docs, OpenAPI at /openapi.json)
./mill apps.server.dev.run                                                     # zero-DB in-memory (MemoryMain)
docker compose up -d postgres && ./mill apps.server.dev.runMain mpbuilder.app.dev.DevPostgresMain  # local Postgres + demo seeds
DATABASE_URL=postgresql://localhost:5432/printcraft ./mill apps.server.prod.run     # production binary (ProdMain, catalog/pricing bootstrap only)

# Build Scala.js bundles — one module per app × mode (fastLinkJS = dev, fullLinkJS = Closure-optimised);
# output in out/apps/web/<module>/{fastLinkJS,fullLinkJS}.dest/main.js. Link ONE bundle per ./mill invocation
# for fullLinkJS (OOM guard; `./mill a b` runs only the first task in Mill 1.x — use `'apps.web._.fastLinkJS'`).
./mill apps.web.demo.fastLinkJS             # GitHub Pages: unified Storefront + #/admin over the in-memory showcase
./mill apps.web.demo-calculator.fastLinkJS  # GitHub Pages: calculator widget over the in-memory showcase
./mill apps.web.storefront.fastLinkJS       # Docker: storefront over HTTP
./mill apps.web.backoffice.fastLinkJS       # Docker: staff backoffice over HTTP (/admin/)
./mill apps.web.calculator.fastLinkJS       # Docker: calculator widget over HTTP (/calculator/)
./mill apps.web.studio.fastLinkJS           # Both sites: Design Studio (/editor/)
./mill apps.web.kit-catalog.fastLinkJS      # GitHub Pages + local `frontend`: UI kit component catalog (/kit/), depends only on ui.kit
./mill apps.web.kit-catalog.test            # Catalog jsdom spec (every section mounts, EN/CS parity, form flow)
./mill apps.web.storefront.fullLinkJS       # …same modules with fullLinkJS for production-sized bundles
./mill ui.studio.test        # Editor controller/view tests (Scala.js + jsdom)
./mill 'modules.design.01-c-core.jvm.test'
```

## Architecture Overview

The repository has four top-level folders, each with its own `package.mill` (Mill paths follow the folders: `modules/ordering/02-o-db` → `modules.ordering.02-o-db`):

| Folder | Role | May depend on |
|---|---|---|
| `platform/` | JVM infrastructure submodules (`config`, `db`, `blob`, `mail`, `pdf`) wrapping third-party libraries into ZIO APIs + `*Config` | `modules/shared` (and other `platform/*`) |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters) and the storefront / backoffice BFFs (`01-c-api` contract · `01-c-core` `*FacadeLive` · `01-i-http-api` · `02-i-http`) | context core: `modules/shared` only; context adapter: own core, `modules/shared`, `modules/json`, `platform/*` (+ the listed exceptions); BFF `01-c-api`: context cores |
| `ui/` | Laminar UI libraries (Scala.js only) + cross-compiled client modules (`ui/files`, `ui/http-client`) — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api` & domain cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`) — never a BFF `01-c-core`, `02-o-*`, `02-i-http` or `apps/` |
| `apps/` | Composition roots — the ONLY place that picks adapters: `runtime/` (`AppAssembly`, seed, demo data, in-memory showcase), `server/` (JVM API servers), `web/` (Scala.js bundles) | anything, except: `apps/web/{storefront,backoffice,calculator,studio}` never `apps/runtime`; `apps/web/demo*` never `ui/http-client`; `apps/server/prod` never `showcase` / `demo-data`. Only `apps/` may depend on a BFF `01-c-core` |

`./mill verifyDeps` (root `build.mill`, run in CI before compiling) enforces these rules on the main-module graph (test modules are exempt) — see [docs/architecture/module-layout.md](docs/architecture/module-layout.md). A new cross-context adapter dependency must be added to `crossContextAdapterDeps` in `build.mill` deliberately.

### Bounded Contexts, BFFs & Platform (`modules/`, `platform/`)

All context modules cross-compile to both `.jvm` and `.js` so the static frontend can execute the exact same domain, pricing, rule, auth, cart, checkout, and backoffice order-intake logic client-side via `apps.runtime.showcase.js`, while keeping clean boundaries for persistence and REST / GraphQL / streaming deployment:

- **`modules/shared`** — Top kernel: pure primitives, cross-context opaque IDs, measurements, `Money`, `Language`, `LocalizedString`, `EventBus`.
- **`modules/catalog/01-c-core`** — Product Catalog, Capabilities, Compatibility Rules, Imposition, Configuration & Admin CRUD with `EntityInUse` guards.
- **`modules/pricing/01-c-core`** — Commercial Pricing, Customer Agreements, Promo Codes, Production Cost Sheets & Margin Analysis.
- **`modules/customers/01-c-core`** — Customer Accounts, Organizations, B2B Approvals, Tiers, Credit Terms & Internal Notes.
- **`modules/artwork/01-c-core`** — Artwork Assets, Revisions & Prepress Preflight. See [modules/artwork/README.md](modules/artwork/README.md).
- **`modules/ordering/01-c-core`** — Shopping Cart, Order Placement, Manual Order Intake Lifecycle (`Accepted`, `OnHold`/`Resume`, `InProduction`, `ReadyForDispatch`, `Dispatched`, `Completed`, `Cancelled`), `OrderStatusEvent` Audit Trail & Delivery/Bank Settings.
- **`modules/manufacturing/01-c-core`** — Shop-Floor Manufacturing Workflows, Capacity & Fulfilment.
- **`modules/identity/01-c-core`** — Identity, Authentication (Password + Passwordless OTP), Sessions & Staff Directory Management.
- **`modules/notifications/01-c-core`** — Channel-agnostic customer notifications: `NotificationChannel` (`Email | Sms | WhatsApp`), `RecipientAddress`, typed `NotificationContent`, `RenderedMessage`, outbox `NotificationService` (delivery log, retries, `NotificationDispatcher`), `NotificationRenderer` & `NotificationSender` ports + `LoggingNotificationSender`. Zero templates or provider SDKs in core.
- **`modules/notifications/02-*`** — `02-o-templates` (JVM + JS): EN/CS `EmailNotificationRenderer` & `BrandingSettings`. `02-i-events` (JVM + JS): `CustomerNotificationHandler` ACL on `EventBus`. `02-o-db` (JVM): PostgreSQL outbox (channel, address, JSONB `payload`). `02-o-email` (JVM): thin `EmailNotificationSender` over `platform`'s `MailClient`. See [modules/notifications/README.md](modules/notifications/README.md), `.claude/skills/platform-and-adapters/SKILL.md`, and [docs/features/customer-notifications.md](docs/features/customer-notifications.md).
- **`modules/design/01-c-core`** — Customer Design Projects (Visual Editor) & Manufacturing PDF Core: print document model (mm / pt, trim-relative), templates & presets, calendar math, preflight, shared SVG renderer (`DesignSvg`), `DesignService` (revisions, `Shopper` ownership, guest→customer transfer, private asset dedup, immutable order snapshots), `DesignProductionService`, multi-RIP `ProductionProfiles`, and `PdfRenderer` port (+ `StubPdfRenderer`). See [modules/design/README.md](modules/design/README.md).
- **`modules/design/02-o-db`** (JVM) — PostgreSQL `design` schema (`projects`, `assets`, `owner_assets`, `snapshots`, `production_outputs`, `production_output_files`) & `PostgresDesignRepositories`.
- **`modules/design/02-o-pdf`** (JVM) — Real 3-stage manufacturing PDF renderer (`ProductionPdfRenderer`: Headless Chromium / Pure-JVM PDFBox → Ghostscript CMYK/ICC → Apache PDFBox `/Separation` spot cut/white layers, OCGs, `OP=true` overprint, boxes, press marks, Combined & Split Print+Cut packaging) over `mpbuilder.platform.pdf`.
- **`modules/storefront/01-c-api`** (JVM + JS) — Storefront BFF contract: the `StorefrontFacade` trait + its models (`StorefrontModels`: `StorefrontError`, `ShopperSession`, `PriceMatrix`, `PriceMatrixTiers`, `ChargeFormatter`, checkout commands, …). What every consumer (`ui/*`, `01-i-http-api`, `02-i-http`, `ui/http-client`) depends on. Depends only on the context cores.
- **`modules/storefront/01-c-core`** (JVM + JS) — `StorefrontFacadeLive` (+ `StorefrontFacadeLive.make`), `StorefrontTranslators`, `CurrencyConversionService` / `ExchangeRateProvider`. Orchestrates only public context APIs; only `apps/` (`AppAssembly`) depends on it.
- **`modules/backoffice/01-c-api`** (JVM + JS) — Backoffice BFF contract: the `BackofficeFacade` trait + `BackofficeModels` (`BackofficeError`, `StaffAuthResult`, dashboard / customer-detail / margin-simulation views, …).
- **`modules/backoffice/01-c-core`** (JVM + JS) — `BackofficeFacadeLive` (+ `BackofficeFacadeLive.make`): role-based staff backoffice & order intake over public context APIs, enforcing `Operator` / `Prepress` / `Manager` / `Admin` RBAC; only `apps/` depends on it.
- **`modules/json`** (JVM + JS) — jsoniter-scala `JsonValueCodec`s for all public domain types (HTTP wire, JSONB documents, browser storage), `mpbuilder.json.*Codecs` / `DomainCodecs.given`; opaque types decode through smart constructors (`JsonSupport.stringOpaque`, …). JVM-only `src/main/scala-jvm` holds the zio-schema `Schema`s (`mpbuilder.json.schema.*Schemas` / `DomainSchemas.given`) that describe the same JSON for OpenAPI; `JsonSchemaContractSpec` checks both agree on the fixture data.
- **`modules/testkit`** (JVM + JS, test-only dependency of backend and UI test modules) — `mpbuilder.testkit.ZSpec` (ZIO Test with the nested `"group" - { "case" in { … } }` layout, a throwing `assert` macro that prints both sides of `==`/`!=`, live environment, sequential tests) and `ManualClock`.
- **`platform/*`** (JVM) — Shared JVM infrastructure wrapping third-party libraries into ZIO APIs + `*Config`, split into focused submodules, each pulling only its own third-party SDK: **`platform/config`** (`EnvReader`: `EnvParser` typeclass over ZIO `Config` primitives, `EnvReader.product[Config]` accumulates all errors), **`platform/db`** (Magnum `Database` (HikariCP pool, `run`/`tx`/`attempt`), `Migrations`, `PostgresIdSequence`, `SqlColumns`/`SharedColumns`, `SqlWhere`, `PostgresTestSupport`), **`platform/blob`** (`LocalFileBlobStorage`, `GcsBlobStorage` / `GcsBlobConfig`), **`platform/mail`** (`MailClient`, `SmtpClient` / `SmtpConfig`, `FileDropMailClient`, `FilteredMailClient`), and **`platform/pdf`** (PDFBox primitives, Chromium HTML→PDF, Ghostscript CMYK/ICC).
- **`modules/customers/02-o-ares`** (JVM + JS) — `AresCompanyRegistry`: the `CompanyRegistry` port (IČO / DIČ company autofill) over the Czech ARES REST API; zio-http client on the JVM, `window.fetch` in the browser (ARES allows any origin). See [docs/features/company-registry-autofill.md](docs/features/company-registry-autofill.md).
- **`modules/<context>/02-o-db`** (JVM) — Magnum PostgreSQL repository adapters (relational tables for identity/customers/ordering/artwork/design; JSONB documents for catalog/pricing configuration) + migrations for identity, customers, catalog, pricing, ordering, artwork, design, notifications (manufacturing stays in-memory).
- **`modules/api-kernel`** (JVM + JS) — Transport kernel shared by both BFF APIs (`mpbuilder.api`): `ApiError` envelope, `ApiConventions.statusOf`, `HealthStatus`; JVM-only `src/main/scala-jvm` adds `ApiServer` zio-http helpers (bearer extraction, opaque path segments, per-status `Failure[E]` envelopes, `RouteRegistry` for OpenAPI, `octets` binary bodies, downloads, `.doc`) and the `RateLimiter` `HandlerAspect`.
- **`modules/storefront/01-i-http-api`** & **`modules/backoffice/01-i-http-api`** (JVM + JS) — Each BFF's wire DTOs, schemas & URL layout (`StorefrontApi` / `BackofficeApi`, `mpbuilder.<bff>.http.api`).
- **`modules/storefront/02-i-http`** & **`modules/backoffice/02-i-http`** (JVM) — zio-http `Endpoint`s + handlers binding each API to its facade trait (`mpbuilder.<bff>.http`; they see `01-c-api` only, the server passes in the `*Live` instance), one error envelope type per HTTP status.
- **`modules/<context>/02-o-memory`** (JVM + JS) — In-memory (ZIO `Ref`) repository adapters + the constructors building the context's services over them (`mpbuilder.<ctx>.memory`: `CatalogMemory`, `PricingMemory`, `CustomerMemory`, `IdentityMemory` (+ `InMemoryOtpInbox`), `ArtworkMemory`, `OrderingMemory`, `ManufacturingMemory`, `DesignMemory`, `NotificationsMemory`) for catalog, pricing, customers, identity, artwork, ordering, manufacturing, design & notifications. Depend ONLY on their own core; seed data comes in as plain parameters. They are the reference adapters of every `02-o-db` contract spec.
- **`apps/runtime/seed`** (JVM + JS) — Bootstrap data ONLY (`SampleCatalog`, `SampleRules`, `SamplePricelist`, `SampleAgreements`, `SamplePromoCodes`, `SampleCostSheets`, manufacturing `SampleSpeedPolicies`), shared by every runtime including `apps.server.prod`.
- **`apps/runtime/demo-data`** (JVM + JS) — Demo fixtures (`mpbuilder.<ctx>.demo`: `SampleCustomers`, `SampleCompanyRegistry`, `SampleIdentity` logins + `registerDemoCredentials`, `SampleManufacturing`, `SampleDeliveryCatalog`, `SampleSeedOrders`, `SampleArtworks`). Only demo runtimes (`showcase`, `apps.server.dev`) may depend on it — never `apps.server.prod`.
- **`apps/runtime/wiring`** (JVM + JS) — `mpbuilder.wiring.AppAssembly.assemble(adapters: ContextAdapters, …)`: the ONE service graph (EventBus, OTP delivery, customer-notification handler, manufacturing → pricing capacity bridge, `StorefrontFacadeLive.make` & `BackofficeFacadeLive.make`) shared by every runtime; `ContextAdapters` = per-context service constructors of one adapter family (`MemoryAdapters` in showcase, `PostgresAdapters` in `apps/server/prod`). Plus the cross-context ACL adapters (`CustomerServiceLookupAdapter`, `NotificationOtpDelivery`, `ManufacturingCapacityBridge`).
- **`apps/server/core`** (JVM) — Shared HTTP server assembly & runtime lifecycle (`ApiHttpServer`, `SystemRoutes`, `AppRuntime`, `AppServer.run`, `Throttles`, `HttpConfig`). Knows nothing about Postgres, the showcase, or config loading.
- **`apps/server/prod`** (JVM) — Production composition root (`mpbuilder.app.ProdMain`, `./mill apps.server.prod.assembly`), `ConfigReaders` (the ONLY place mapping env vars → typed config, also used by `apps/server/dev`), `ProdConfig`, `MailConfig`/`BlobConfig` (`file` default or `gcs`), `PostgresAdapters` + `PostgresRuntime` (= `AppAssembly` over Postgres, notifications dispatched in the background; staging = the same binary with a different environment; always Postgres + ARES + configured blobs + catalog/pricing bootstrap only; zero dependency on `apps.runtime.showcase` / `demo-data`).
- **`apps/server/dev`** (JVM) — Local development entrypoints (`MemoryMain`, `DevPostgresMain`) with `MemoryConfig`, `DevPostgresConfig`, and full demo seeding (`DemoSeeder` + `mpbuilder.<ctx>.dev.*DevSeeder` over `demo-data`; `MemoryMain` runs `apps.runtime.showcase.jvm`).
- **`apps/runtime/showcase`** (JVM + JS) — In-memory runtime: `SampleShowcaseRuntime.make` (→ `ShowcaseRuntime`) = `AppAssembly` over `MemoryAdapters` (`02-o-memory` + `seed` + `demo-data`, notifications sent inline). Its tests are the full-graph facade specs (`StorefrontFacadeSpec`, `BackofficeFacadeSpec`, …; test-only `ShowcaseFacade` / `DomainBridges`).

### Laminar + ZIO UI Libraries (`ui/`) & Web Bundles (`apps/web/`)

- **`ui/kit`** (`ui.kit`, Scala.js) — **Domain-free** Laminar + ZIO components, meant to be publishable as open-source: depends ONLY on Laminar & ZIO (no `modules.*`, not even `modules.shared`). Packages `mpbuilder.ui.kit.{reactive,components,theme,i18n,task}`: `reactive` (`VarRef`, `UiRuntime`, `.run` / `.runWith` event handlers, `innerHtml`, `attr`), generic components (`ActionMenu`, `Badges`, `ComboBox`, `ConfirmDialog`, `Controls`, `DataTable`, `DropZoneRegistry`, `FocusKeeper`, `Icons`, `InputFilter`, `LoadingIndicators`, `NetworkActivity`, `QrCodeVisual`, `SignalOps`, `SplitRatio`, `TabBar`, `ToastState`), `KitTheme` (palette tokens, style modifiers, kit CSS strings, `documentCss`), `ThemeController`, `AppI18n[L]` (Fluent bundles, generic in the host's language type) + `I18nBundles.compose`, `KitLabels` (built-in EN/CS copy), and `Loaders`.
- **`ui/testkit`** (`ui.testkit`, Scala.js, test-only) — `mpbuilder.ui.testkit.Dom`: mounts Laminar views into jsdom (`Dom.mount`, `Dom.renderHtml`, `page.click` / `clickText` / `fill`, `page.html` with live form values, `Dom.idle`, offline `<iframe>` guard).
- **`ui/files`** (`ui.files.jvm`, `ui.files.js`) — Cross-compiled ZIO client side of artwork uploads (`mpbuilder.ui.files`): `BrowserPickedFile`, `FileSlicer`, `UploadTransport.ofStorefront` / `ofBackoffice`, `UploadIssue`, `TransferProgress`, `BlobLinks`. Shared by `ui/shared`, `ui/http-client`, and the JVM server E2E specs.
- **`ui/shared`** (`ui.shared`, Scala.js) — Domain widgets used by more than one app (`mpbuilder.ui.shared.components`: `ArtworkComponents`, `CommonComponents`, `CompanyLookup`, `LineSpecFormat`, `PriceMatrixView`, `ProductionNoteEditor`), drop-zone upload state (`mpbuilder.ui.shared.files`: `FileUploads`), browser glue (`mpbuilder.ui.browser`: `BrowserGlue` page install / hash routing / `localStorage` / splitter / file bridge, `BrowserBlobStore`, `PickedFileRegistry`), `Languages` (`Language` ↔ locale, `Languages.init(lang, bundles*)`), `SharedTranslations` and `SharedTheme`. Depends on `ui/kit`, `ui/files.js`, BFF `01-c-api` & domain cores (never `apps.runtime.showcase`).
- **`ui/configurator`** (`mpbuilder.ui.configurator`, Scala.js) — Product configurator (`ConfiguratorState`, `ConfiguratorView`, `MaterialSearch`) + `ConfiguratorTheme` + `ConfiguratorTranslations`; shared by storefront & calculator.
- **`ui/storefront`** (`mpbuilder.ui.storefront`, Scala.js) — Storefront state, views (`StorefrontApp`, catalog, product detail, cart, checkout, account), `StorefrontBoot` (hash routing, session & language persistence) + `DesignStudioFrame` (iframe opener), `StorefrontTheme` (`pageCss`, `pageDocumentCss`) + `StorefrontTranslations`; jsdom UI tests in `StorefrontUiSpec.scala`. `mpbuilder.ui.storefront.assistant`: the assistant chat (`AssistantPort` → `AssistantController` → `AssistantPanel`, on catalog, product & builder pages) and the Phase 1 in-browser `ScriptedAssistant` (only `apps.web.demo` passes it via `StorefrontPorts.assistant` as an `AssistantSetup`, sign-in optional; see [docs/features/storefront-ai-assistant.md](docs/features/storefront-ai-assistant.md)).
- **`ui/calculator`** (`mpbuilder.ui.calculator`, Scala.js) — `CalculatorView`, `CalculatorBoot.mount`, `CalculatorTheme` + `CalculatorTranslations`; jsdom tests in `CalculatorUiSpec.scala`.
- **`ui/backoffice`** (`mpbuilder.admin`, Scala.js) — Staff backoffice & order intake talking to `BackofficeFacade` (`BackofficeBoot` + `BackofficePorts`, `AdminTranslations`, `AdminTheme`, views for Login, Dashboard, Order Intake, Order Detail, Catalog Manager, Pricing & Live Margin Simulator, Customer Manager & B2B Approvals, Staff Directory & Store Settings); jsdom UI tests in `BackofficeUiSpec.scala`, `AgreementEditorSpec.scala`, `CustomerManagerSpec.scala`.
- **`ui/studio`** (`mpbuilder.editor`, Scala.js) — Visual editor library on kit + shared (`EditorController`, views, `EditorTranslations`, `EditorTheme`, `browser.BrowserEditor` pointer/keyboard/drop bridge, `browser.IndexedDbStores`); jsdom tests in `EditorUiSpec.scala`.
- **`ui/e2e`** (`ui.e2e.test`, Scala.js tests only) — Checks spanning apps over one `SampleShowcaseRuntime`: storefront orders landing in the backoffice (`StorefrontBackofficeE2ESpec`) and EN/CS completeness + single ownership of every Fluent bundle (`TranslationBundlesSpec`).
- **`ui/http-client`** (`ui.http-client.jvm`, `ui.http-client.js`) — Pure ZIO `HttpStorefrontFacade` / `HttpBackofficeFacade` implementing the facade traits over `/api/v1` (`ApiCaller`) and `HttpUploadTransport` (`BinaryUpload`): zio-http `Client` on the JVM (`src/main/scala-jvm`), `window.fetch` + `XMLHttpRequest` in the browser (`src/main/scala-js`); `HttpClients.storefront/backoffice(baseUrl)`. `ApiBase.fromPage` (JS): `window.__API_BASE_URL__` if set (cross-origin API), else the page origin.
- **`apps/web/*`** — one Scala.js bundle per **app × mode**, each entrypoint a few dozen lines that build the ports (`StorefrontPorts` / `BackofficePorts`) and call the `ui/*` boot code (`StorefrontBoot`, `BackofficeBoot`, `CalculatorBoot`). No runtime mode switch: the production modules never have `apps.runtime.*` in their `moduleDeps`, the demo modules don't link `ui.http-client`.

  | Module | Site & path | Mode | Entrypoint |
  |---|---|---|---|
  | `apps.web.demo` | GitHub Pages `/` (+ `#/admin`; `/admin/` redirects there) | in-memory showcase; storefront + backoffice share ONE `SampleShowcaseRuntime`, so storefront orders land in staff order intake | `mpbuilder.ui.Main` |
  | `apps.web.demo-calculator` | GitHub Pages `/calculator/` | in-memory showcase | `mpbuilder.calculator.DemoCalculatorWidget` (`MPCalculator.mount`) |
  | `apps.web.storefront` | Docker `/` | HTTP; "Admin" links `/admin/` | `mpbuilder.ui.StorefrontMain` |
  | `apps.web.backoffice` | Docker `/admin/` | HTTP | `mpbuilder.admin.AdminMain` |
  | `apps.web.calculator` | Docker `/calculator/` | HTTP (`apiBaseUrl` mount option) | `mpbuilder.calculator.CalculatorWidget` (`MPCalculator.mount`) |
  | `apps.web.studio` | both, `/editor/` | IndexedDB, + HTTP sync when given an API (`__API_BASE_URL__` / `?api=`) | `mpbuilder.editor.EditorMain` |
  | `apps.web.kit-catalog` | GitHub Pages `/kit/`, local `frontend` (`--app kit`); not Docker | none (depends ONLY on `ui.kit`, enforced by `verifyDeps`) | `mpbuilder.kitcatalog.KitCatalogMain` |

  Demo-only coupling (storefront ↔ backoffice switching, `refreshCatalog` on admin mutations, `demoOtpCode`, `BrowserBlobStore`, `ProductionPdfDispatcher.loop`) stays in `apps/web/demo`. The studio stays a separate bundle (keeps storefront/demo bundle lean; ES-module splitting disables Closure — see [modules/design/README.md](modules/design/README.md)); the storefront embeds it in an iframe via `EmbedProtocol` (query params in, `postMessage` out).

## Domain & UI Conventions

- **Bounded context isolation** — Every `modules/<context>/01-c-core` depends ONLY on `modules/shared` (zero cross-core dependencies).
- **Opaque types with smart constructors** — IDs and value objects use Scala 3 opaque types validated via `zio.prelude.Validation[E, A]` (error-accumulating; non-empty lists are `zio.NonEmptyChunk`). Use `.unsafe(...)` only in tests/sample fixtures.
- **ZIO effects (backend & UI)** — Service and UI state methods return `UIO[A]` or `IO[E, A]`; wire services with plain constructors (`XServiceLive.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`, `SampleShowcaseRuntime.make`), not `ZLayer`s; server mains are `ZIOAppDefault`. Shared helpers live in `mpbuilder.shared.Effects` (`orFail`, `orAbort`, `.toIO`, `.orNone`, `.orDieAny`, `Effects.traverse`, `Effects.failWhen`, `Effects.now`, …). **Never nest or discard an effect**: `.map(x => zioEffect)` yields a `ZIO[…, ZIO[…]]` whose inner effect never runs — use `flatMap` (`-Wvalue-discard` is on; to scan for nesting, put `-Vprint:typer` in `out/scalac-extra`, compile, grep for `ZIO[…, ZIO[`, delete the file). `.either`/`catchAll` don't see defects — loops that must survive them use `.exit`/`catchAllCause`. All tests (backend JVM and UI Scala.js) extend `mpbuilder.testkit.ZSpec` as an **`object`** (`"group" - { "case" in { … } }`, throwing `assert(…)`; `ManualClock` for time control).
- **Laminar + ZIO UI** — UI state holds `VarRef[A]` (`mpbuilder.ui.kit.reactive`: an Airstream `Var` with ZIO `get`/`set`/`update`/`modify` and an implicit conversion to `StrictSignal[A]`), and calls the ZIO facades directly with no bridge layer. Laminar event handlers use `.run(program: => UIO[Unit])` and `.runWith(f: V => UIO[Unit])` on `EventProp`/`EventProcessor`, executed by `UiRuntime.run` (runs synchronously up to the first async step, then tracks the background fiber until completion; `UIO[Unit]` rejects accidentally nested effects at compile time). Views use Laminar `Node`, `child <-- …`, `children <-- …`, `FocusKeeper` (restores focus/caret across reactive re-renders), and `InputFilter` (keystroke filtering). Stylesheets are plain CSS strings (`KitTheme`, `SharedTheme`, …) plus Laminar style modifiers; base CSS makes `div`/`header`/`section` flex **columns** (set `flexDirection.row` explicitly for row layouts). UI tests mount views into jsdom via `mpbuilder.ui.testkit.Dom` (`Dom.mount`, `page.click` / `fill`, `page.html`, `state.settled`).
- **JSON** — jsoniter-scala encodes every JSON (wire, JSONB, browser); a zio-schema `Schema` only describes it for OpenAPI (JVM). Derive codecs with `JsonSupport.derived` (enums of objects only → strings, other sums → `{"Case": {…}}`, `None` left out, empty collections written) and import them with `import mpbuilder.json.JsonSupport.{*, given}` (`*` alone misses givens). **Every enum/sealed trait needs its own `given`** — a nested one without it is derived with the enclosing type's encoding; name givens of nested or collection types explicitly (`given orderViewList: JsonValueCodec[List[OrderView]]`), or exports clash. A new public type needs a codec **and** a Schema (`*Schemas`, or `*ApiSchemas` in `01-i-http-api/src/main/scala-jvm`); an endpoint body type (`List[X]` included) needs its codec in `*ApiCodecs`. Route modules import `ApiServer.given` (jsoniter-backed `HttpContentCodec`); without it zio-http silently falls back to its Schema-based JSON — `EndpointCodecsSpec` fails then.
- **Money** — `Money` is an opaque type over `BigDecimal` (`HALF_UP` rounding). Never use `Double` for monetary calculations.
- **i18n** — UI copy lives in one Fluent bundle (EN & CS) per UI library: `SharedTranslations`, `ConfiguratorTranslations`, `StorefrontTranslations`, `CalculatorTranslations`, `AdminTranslations`, `EditorTranslations`; each app composes shared + the bundles it renders via `Languages.init`. A key lives in the lowest library whose components use it (`ui.e2e.test` asserts EN/CS parity and that no key is defined twice). Kit components carry their own EN/CS copy (`KitLabels`). Domain entities use `LocalizedString`. Every UI change must keep EN & CS complete without missing-key markers (`‹` / `›`).
- **Persistence** — Repository ports stay `private[context]`; Postgres adapters live in `mpbuilder.<ctx>.db`. Transactional data (identity, customers, ordering, artwork, pricing promo codes) is **relational**: one column per field, ADTs as discriminator + payload columns with `CHECK`s, collections in child tables; read via private `*Row` case classes (`derives DbCodec`, columns by position) with Magnum's direct-style `sql"…".query[Row].run()` inside `db.run`/`db.tx`, and bind domain types with `SqlColumns`/`SharedColumns` (`DbCodec` givens). List/search ports take the filter (`search(OrderFilter)`) and Postgres evaluates it in SQL; the reference semantics live in the core (`OrderSearch`/`CustomerSearch`) and the contract spec checks both agree. Use a `JSONB` column (`SqlColumns.json[A]`, jsoniter codec from `modules/json`) only for document-shaped configuration (catalog, pricelists, customer agreements, cost sheets) and frozen snapshots read back whole (order-line `ProductSnapshot`, `LocalizedString`). New tables go in a new `V<n>__*.sql` under `db/migration/<ctx>/` **and** must be appended to the context's `MigrationSet` (never edit applied migrations — checksums are verified). Every repository change must keep its in-memory (`02-o-memory`) / Postgres contract spec green; a new runtime-wide service is wired once, in `AppAssembly` + `ContextAdapters` (both adapter families).
- **Facade IDs & files** — Facades draw IDs from `IdSequence`. Artwork bytes stream into `BlobStorage` through staged uploads (`beginUpload` → raw `PUT <bff>/uploads/{id}/parts/{n}` parts, verified by `ContentIngest` against `ArtworkStoragePolicy` and recorded by compare-and-set `StagedUploadRepository.transition`s → claimed by `FileUpload(original, preview)`), never in aggregates; aggregates keep `StoredFile` keys, never URLs (`BlobPaths.download(key)` derives them).
- **Design documents** — Geometry in mm relative to the trim box, fonts in pt, never pixels; images are `AssetId` references (content-addressed), never bytes. New document fields need defaults; breaking changes bump `DesignDocument.CurrentFormatVersion` with a migration in `DesignCodecs.decodeDocument`. The kit's base CSS makes `div`/`header`/`section` flex **columns** — set `flexDirection.row` explicitly for row layouts.
- **Background loads observe state** — Navigation and reactive loads observe signals via `mpbuilder.ui.kit.task.Loaders` (`latest` / `observe`: subscribes to an Airstream `Signal` and forks a scoped ZIO fiber per key value, closing the previous `Scope` — interrupting superseded loads — before starting the next), started under the page's `Scope`. Tests await loads with `settled` / `Dom.idle`.
- **UI library boundaries** — `ui/kit` is domain-free (never imports `mpbuilder.<domain>` or depends on `modules.*`); none of `ui/*` depends on `apps.runtime.showcase` (except in tests). Stylesheet rules and i18n keys belong to the lowest library whose components use them. Shared SPA browser glue (clipboard, `localStorage`, `window.location.hash`, `mailto:`, `BrowserBlobStore`) lives in `ui/shared`'s `mpbuilder.ui.browser` package.

## Key Paths

| Area | Path |
|---|---|
| Build definition | `build.mill` |
| Build definition per folder | `platform/package.mill`, `modules/package.mill` (+ nested), `ui/package.mill`, `apps/{runtime,server,web}/package.mill` |
| Bounded contexts | `modules/{shared,catalog,pricing,customers,artwork,ordering,manufacturing,identity,design,notifications}/` |
| Storefront BFF contract (`StorefrontFacade`, models) | `modules/storefront/01-c-api/src/main/scala/mpbuilder/storefront/` |
| Storefront BFF implementation (`StorefrontFacadeLive`) | `modules/storefront/01-c-core/src/main/scala/mpbuilder/storefront/` |
| Backoffice BFF contract (`BackofficeFacade`, models) | `modules/backoffice/01-c-api/src/main/scala/mpbuilder/backoffice/` |
| Backoffice BFF implementation (`BackofficeFacadeLive`) | `modules/backoffice/01-c-core/src/main/scala/mpbuilder/backoffice/` |
| Dependency guard (`verifyDeps`) | `build.mill` (end of file) |
| Service graph (`AppAssembly`, `ContextAdapters`) | `apps/runtime/wiring/src/main/scala/mpbuilder/wiring/` |
| In-memory adapters | `modules/*/02-o-memory/src/main/scala/mpbuilder/*/memory/` |
| Demo fixtures | `apps/runtime/demo-data/src/main/scala/mpbuilder/*/demo/` |
| Sample showcase runtime | `apps/runtime/showcase/src/main/scala/mpbuilder/sample/SampleShowcaseRuntime.scala` (+ `MemoryAdapters.scala`) |
| SPA browser glue | `ui/shared/src/main/scala/mpbuilder/ui/browser/BrowserGlue.scala` |
| Backoffice UI state (takes `BackofficeFacade`) | `ui/backoffice/src/main/scala/mpbuilder/admin/state/BackofficeState.scala` |
| i18n (EN/CS Fluent) | `ui/kit/…/kit/i18n/` (`AppI18n`, `KitLabels`), `ui/shared/…/shared/i18n/SharedTranslations.scala` (+ `Languages`), `ui/{configurator,storefront,calculator}/…/i18n/*Translations.scala`, `ui/backoffice/…/admin/i18n/AdminTranslations.scala` |
| Responsive CSS Themes | `ui/kit/…/kit/theme/KitTheme.scala`, `ui/shared/…/shared/theme/SharedTheme.scala`, `ui/configurator/…/ConfiguratorTheme.scala`, `ui/storefront/…/StorefrontTheme.scala`, `ui/calculator/…/CalculatorTheme.scala`, `ui/backoffice/…/admin/theme/AdminTheme.scala` |
| Kit (domain-free Laminar + ZIO reactive & components) | `ui/kit/src/main/scala/mpbuilder/ui/kit/` |
| UI testkit (jsdom mount & driver) | `ui/testkit/src/main/scala/mpbuilder/ui/testkit/Dom.scala` |
| Upload ports (cross-compiled ZIO) | `ui/files/src/main/scala/mpbuilder/ui/files/` |
| Shared domain widgets & browser glue | `ui/shared/src/main/scala/mpbuilder/ui/shared/` |
| Shared Configurator | `ui/configurator/src/main/scala/mpbuilder/ui/configurator/` |
| Storefront Views | `ui/storefront/src/main/scala/mpbuilder/ui/storefront/` |
| Backoffice Views | `ui/backoffice/src/main/scala/mpbuilder/admin/views/` |
| Calculator View | `ui/calculator/src/main/scala/mpbuilder/ui/calculator/CalculatorView.scala` |
| Scala.js jsdom UI Tests | `ui/storefront/src/test/scala/mpbuilder/ui/storefront/StorefrontUiSpec.scala`, `ui/calculator/src/test/…/CalculatorUiSpec.scala`, `ui/backoffice/src/test/scala/mpbuilder/admin/BackofficeUiSpec.scala`, `ui/studio/src/test/scala/mpbuilder/editor/EditorUiSpec.scala`, `ui/e2e/src/test/scala/mpbuilder/e2e/` |
| Web entrypoints (one per app × mode) | `apps/web/{demo,demo-calculator,storefront,backoffice,calculator,studio}/src/main/scala/`, `apps/web/package.mill` |
| Browser boot code | `ui/storefront/src/main/scala/…/StorefrontBoot.scala` (+ `DesignStudioFrame`), `ui/backoffice/src/main/scala/…/BackofficeBoot.scala`, `ui/calculator/src/main/scala/…/CalculatorBoot.scala`, `ui/http-client/src/main/scala-js/…/ApiBase.scala` |
| JSON codecs | `modules/json/src/main/scala/mpbuilder/json/` |
| DB platform & migrations | `platform/db/src/main/scala/mpbuilder/platform/db/`, `modules/*/02-o-db/src/main/resources/db/migration/` |
| HTTP API DTOs / routes / server | `modules/{storefront,backoffice}/01-i-http-api/`, `modules/{storefront,backoffice}/02-i-http/`, `modules/api-kernel/`, `apps/server/core/…/mpbuilder/app/http/` |
| HTTP clients | `ui/http-client/src/main/scala/mpbuilder/httpclient/` |
| Customer notifications | `modules/notifications/`, `platform/mail/src/main/scala/mpbuilder/platform/mail/`, `modules/notifications/README.md`, `docs/features/customer-notifications.md` |
| Design Studio (editor & PDF pipeline) | `modules/design/01-c-core/`, `modules/design/02-o-db/`, `modules/design/02-o-pdf/`, `platform/pdf/src/main/scala/mpbuilder/platform/pdf/`, `ui/studio/`, `apps/web/studio/`, `modules/design/README.md` |
| UI kit catalog (add a component section: one file + one line in `Sections`) | `apps/web/kit-catalog/src/main/scala/mpbuilder/kitcatalog/` |
| Calculator JS export | `apps/web/calculator/…/CalculatorWidget.scala` (HTTP), `apps/web/demo-calculator/…/DemoCalculatorWidget.scala` (showcase) |

## Documentation Knowledge Base

Structured documentation lives in `docs/` with a master index at **[docs/README.md](docs/README.md)**:
- **[docs/features/](docs/features/README.md)** — business & feature specifications (what the system does)
- **[docs/architecture/](docs/architecture/README.md)** — cross-cutting system architecture & design
- **[docs/guides/](docs/guides/README.md)** — developer guides & troubleshooting
- **Module-local READMEs** (e.g. [modules/design/README.md](modules/design/README.md), [modules/artwork/README.md](modules/artwork/README.md), [modules/notifications/README.md](modules/notifications/README.md)) — component-specific technical capabilities & boundaries

**Stack alternatives** — the same platform on other full Scala 3 stacks lives on long-lived branches (`develop` = Kyo + Kyo UI, `zio` = ZIO + Laminar, `cats` = cats-effect + Laminar); see [alternatives/](alternatives/README.md) for the rules, unified [benchmarks](alternatives/benchmarks.md), and upstream library findings in [alternatives/findings/](alternatives/findings/README.md). Work on an alternative happens on its branch, following that branch's `AGENTS.md` / `CLAUDE.md`.
