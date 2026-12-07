# CLAUDE.md

This file provides guidance to AI assistants and developers when working with code in this repository.

## Development Stage: Prefer Breaking Changes

The platform is under active development and **has never been deployed to production** — there are no external API consumers, no production databases, and no persisted user data to protect (the GitHub Pages site is an in-memory demo). Optimise for the cleanest design, not for compatibility:

- **Change things at the root.** Rename, reshape or delete types, fields, facade/port methods, HTTP routes and DTOs directly, and update every call site in the same change. Don't add deprecated aliases, overloads, adapters, shims, feature flags, `Option` fields kept "for old data", or parallel `v2` APIs.
- **Prefer a generic rewrite over a special case.** If a cleaner, more general abstraction makes the task (and future ones) simpler, do the rewrite rather than bolting another branch onto the old shape.
- **Delete dead code** you make obsolete instead of leaving it around "just in case".
- **Migrations & formats:** SQL migrations may be edited, squashed or renumbered rather than stacking corrective `V<n>` files (afterwards reset local databases, e.g. `docker compose down -v`; test databases are recreated per run). Likewise `DesignDocument` changes don't need decode migrations for old formats unless one is trivial — the rules below about never editing applied migrations and bumping format versions apply once there is a real deployment.
- **Still required:** keep everything compiling and all tests green, keep EN & CS translations complete, respect bounded-context boundaries, and update affected docs. Mention notable breaking changes in the PR description / changelog.

## Prerequisites & Stack

- **JDK 25** (required by `io.getkyo:kyo-ui:1.0.0-RC7`, which targets JVM class file version 69.0) — **handled automatically**: `build.mill` pins `//| mill-jvm-version: temurin:25.0.1`, so `./mill` downloads (via Coursier, cached) and runs on Temurin 25 whatever `java`/`JAVA_HOME` the shell has. Just run `./mill …`; don't switch JDKs, `sdk use`, or export `JAVA_HOME` first. Never change it back to `system`.
- **Scala 3.9.0**, **Scala.js 1.22.0**, **Mill 1.1.3**
- **Kyo 1.0.0-RC7 everywhere**: `kyo-core` + `kyo-combinators` (effects), `kyo-schema-json` (JSON), `kyo-sql-postgres` (PostgreSQL 17, native wire driver), `kyo-http` (routes, server, OpenAPI, JVM client), `kyo-test` (tests), `kyo-pod` (test containers), `kyo-ui` + `kyo-i18n` (UI). No ZIO, Tapir, Magnum, Flyway, JDBC or jsoniter.
- **Docker or Podman** must be running for the `02-o-db`, `platform` and `app` test suites (kyo-pod), or set `TEST_DATABASE_URL` to an existing PostgreSQL (role with `CREATEDB`)

## Build & Test Commands

This project uses **Mill** (`build.mill`).

```bash
# Compile everything (JVM + Scala.js)
./mill __.compile

# Run all tests (all backend bounded contexts + Kyo UI JVM tests)
./mill __.test

# Targeted test suites
./mill backend.storefront.jvm.test
./mill backend.sample.jvm.test
./mill ui-core.jvm.test
./mill ui-admin-core.jvm.test
./mill 'backend.pricing.01-c-core.jvm.test'

# Persistence contract tests (in-memory vs PostgreSQL via kyo-pod / TEST_DATABASE_URL) & live HTTP E2E
./mill 'backend.ordering.02-o-db.test'
./mill backend.app.test
./mill backend.app-dev.test

# Formatting (scalafmt, .scalafmt.conf) — CI runs checkFormatAll (report-only for now)
./mill mill.scalalib.scalafmt/checkFormatAll
./mill mill.scalalib.scalafmt/reformatAll

# Assemble static site locally (4 fullLinkJS bundles → out/site/)
./scripts/dev.scala site                # static in-memory demo (GitHub Pages: ui-demo, ui-admin-demo, ui-calculator-demo, ui-editor)
./scripts/dev.scala site --mode=api     # production HTTP-only (Docker web image: ui, ui-admin, ui-calculator, ui-editor)

# Run local dev server (zero-copy serving from modules/*/src/main/resources & out/; supports --watch)
./scripts/dev.scala frontend --watch      # in-memory demo bundles (ui-demo, ui-admin-demo, ui-calculator-demo, ui-editor)
./scripts/dev.scala frontend-api --watch  # HTTP-only bundles (ui, ui-admin, ui-calculator, ui-editor) + backend API

# Run the API server (kyo-http; Swagger UI at http://localhost:8080/docs, OpenAPI at /openapi.json)
./mill backend.app-dev.run                                                     # zero-DB in-memory (MemoryMain)
docker compose up -d postgres && ./mill backend.app-dev.runMain mpbuilder.app.dev.DevPostgresMain  # local Postgres + demo seeds
DATABASE_URL=postgresql://localhost:5432/printcraft ./mill backend.app.run     # production binary (ProdMain, catalog/pricing bootstrap only)

# Build Scala.js bundles (HTTP production vs. static in-memory demo)
./mill ui.fastLinkJS                    # Dev HTTP Storefront SPA → out/ui/fastLinkJS.dest/main.js
./mill ui.fullLinkJS                    # Prod HTTP Storefront SPA → out/ui/fullLinkJS.dest/main.js
./mill ui-demo.fullLinkJS               # Static Demo Storefront SPA → out/ui-demo/fullLinkJS.dest/main.js
./mill ui-admin.fastLinkJS              # Dev HTTP Standalone Backoffice SPA → out/ui-admin/fastLinkJS.dest/main.js
./mill ui-admin.fullLinkJS              # Prod HTTP Standalone Backoffice SPA → out/ui-admin/fullLinkJS.dest/main.js
./mill ui-admin-demo.fullLinkJS         # Static Demo Backoffice SPA → out/ui-admin-demo/fullLinkJS.dest/main.js
./mill ui-calculator.fastLinkJS         # Dev HTTP Calculator Widget → out/ui-calculator/fastLinkJS.dest/main.js
./mill ui-calculator.fullLinkJS         # Prod HTTP Calculator Widget → out/ui-calculator/fullLinkJS.dest/main.js
./mill ui-calculator-demo.fullLinkJS    # Static Demo Calculator Widget → out/ui-calculator-demo/fullLinkJS.dest/main.js
./mill ui-editor.fastLinkJS             # Dev Design Studio (visual editor) page → out/ui-editor/fastLinkJS.dest/main.js
./mill ui-editor.fullLinkJS             # Prod Design Studio → out/ui-editor/fullLinkJS.dest/main.js (deployed to out/site/editor/)
./mill ui-editor-core.jvm.test          # Editor controller/view tests
./mill 'backend.design.01-c-core.jvm.test'
```

## Architecture Overview

The repository is split into a **cross-compiled (JVM + Scala.js) modular monolith** under `backend/` and a **Kyo UI frontend** under `modules/`:

### Backend Modular Monolith (`backend/`)

All backend modules cross-compile to both `.jvm` and `.js` so the static frontend can execute the exact same domain, pricing, rule, auth, cart, checkout, and backoffice order-intake logic client-side via `backend.sample.js`, while keeping clean boundaries for future persistence and REST / GraphQL / Kyo server-push deployment:

- **`backend/shared`** — Top kernel: pure primitives, cross-context opaque IDs, measurements, `Money`, `Language`, `LocalizedString`, `EventBus`.
- **`backend/catalog/01-c-core`** — Product Catalog, Capabilities, Compatibility Rules, Imposition, Configuration & Admin CRUD with `EntityInUse` guards.
- **`backend/pricing/01-c-core`** — Commercial Pricing, Customer Agreements, Promo Codes, Production Cost Sheets & Margin Analysis.
- **`backend/customers/01-c-core`** — Customer Accounts, Organizations, B2B Approvals, Tiers, Credit Terms & Internal Notes.
- **`backend/artwork/01-c-core`** — Artwork Assets, Revisions & Prepress Preflight.
- **`backend/ordering/01-c-core`** — Shopping Cart, Order Placement, Manual Order Intake Lifecycle (`Accepted`, `OnHold`/`Resume`, `InProduction`, `ReadyForDispatch`, `Dispatched`, `Completed`, `Cancelled`), `OrderStatusEvent` Audit Trail & Delivery/Bank Settings.
- **`backend/manufacturing/01-c-core`** — Shop-Floor Manufacturing Workflows, Capacity & Fulfilment.
- **`backend/identity/01-c-core`** — Identity, Authentication (Password + Passwordless OTP), Sessions & Staff Directory Management.
- **`backend/notifications/01-c-core`** — Channel-agnostic customer notifications: `NotificationChannel` (`Email | Sms | WhatsApp`), `RecipientAddress`, typed `NotificationContent`, `RenderedMessage`, outbox `NotificationService` (delivery log, retries, `NotificationDispatcher`), `NotificationRenderer` & `NotificationSender` ports + `LoggingNotificationSender`. Zero templates or provider SDKs in core.
- **`backend/notifications/02-*`** — `02-o-templates` (JVM + JS): EN/CS `EmailNotificationRenderer` & `BrandingSettings`. `02-i-events` (JVM + JS): `CustomerNotificationHandler` ACL on `EventBus`. `02-o-db` (JVM): PostgreSQL outbox (channel, address, JSONB `payload`). `02-o-email` (JVM): thin `EmailNotificationSender` over `backend/platform`'s `MailClient`. See `.claude/skills/platform-and-adapters/SKILL.md` and `docs/analysis/customer-notifications.md`.
- **`backend/design/01-c-core`** — Customer Design Projects (Visual Editor): print document model (mm / pt, trim-relative), templates & presets, calendar math, preflight, shared SVG renderer (`DesignSvg`), `DesignService` (revisions, device/customer ownership, submit-freeze).
- **`backend/storefront`** — Storefront BFF / Application Orchestration Facade (`StorefrontFacade`). Depends only on public context APIs.
- **`backend/backoffice`** — Role-based Staff Backoffice & Order Intake BFF (`BackofficeFacade`). Enforces `Operator` / `Prepress` / `Manager` / `Admin` RBAC across all contexts. Depends only on public context APIs.
- **`backend/json`** (JVM + JS) — kyo-schema `Schema`s for all public domain types (HTTP wire + JSONB configuration documents); opaque types decode through smart constructors (`JsonSupport.validated`).
- **`backend/platform`** (JVM) — Shared JVM infrastructure wrapping third-party libraries/providers into Kyo APIs + `*Config`: composable env-var reader `EnvReader` (`mpbuilder.platform.config`; Kyo `System.Parser` types, `EnvReader.product[Config]` accumulates all errors), kyo-sql `Database` (pool), `Migrations`, `PostgresIdSequence`, `blob` (`LocalFileBlobStorage`, `GcsBlobStorage` / `GcsBlobConfig`), `SqlColumns`/`SharedColumns`, `SqlWhere`, and `mail` (`MailClient`, `SmtpClient` / `SmtpConfig`, `FileDropMailClient`).
- **`backend/customers/02-o-ares`** (JVM + JS) — `AresCompanyRegistry`: the `CompanyRegistry` port (IČO / DIČ company autofill) over the Czech ARES REST API; kyo-http client on the JVM, `window.fetch` in the browser (ARES allows any origin). See `docs/company-registry-autofill.md`.
- **`backend/<context>/02-o-db`** (JVM) — kyo-sql PostgreSQL repository adapters (relational tables for identity/customers/ordering/artwork; JSONB documents for catalog/pricing configuration) + migrations for identity, customers, catalog, pricing, ordering, artwork (manufacturing stays in-memory).
- **`backend/api-kernel`** (JVM + JS) — Transport kernel shared by both BFF APIs (`mpbuilder.api`): `ApiError` envelope, `ApiConventions.statusOf`, `HealthStatus`; JVM-only `src/main/scala-jvm` adds `ApiServer` kyo-http helpers (bearer extraction, opaque path codecs, `.doc`).
- **`backend/storefront/01-i-http-api`** & **`backend/backoffice/01-i-http-api`** (JVM + JS) — Each BFF's wire DTOs, schemas & URL layout (`StorefrontApi` / `BackofficeApi`, `mpbuilder.<bff>.http.api`).
- **`backend/storefront/02-i-http`** & **`backend/backoffice/02-i-http`** (JVM) — kyo-http `HttpRoute`s + handlers binding each API to its facade (`mpbuilder.<bff>.http`), one error envelope type per HTTP status.
- **`backend/catalog-seed`** (JVM + JS) — Catalog & pricing bootstrap data ONLY (`SampleCatalog`, `SampleRules`, `SamplePricelist`, `SampleAgreements`, `SamplePromoCodes`, `SampleCostSheets`), shared by `backend.app` and `backend.sample`.
- **`backend/app-wiring`** (JVM + JS) — Cross-context ACL adapters (`CustomerServiceLookupAdapter`, `NotificationOtpDelivery`, `ManufacturingCapacityBridge`) and temporary in-memory `InMemoryManufacturing`, shared by `backend.app` and `backend.sample`.
- **`backend/app-server`** (JVM) — Shared HTTP server assembly & runtime lifecycle (`ApiHttpServer`, `SystemRoutes`, `AppRuntime`, `AppServer.run`, `Throttles`, `HttpConfig`). Knows nothing about Postgres, `sample`, or config loading.
- **`backend/app`** (JVM) — Production composition root (`mpbuilder.app.ProdMain`, `./mill backend.app.assembly`), `ConfigReaders` (the ONLY place mapping env vars → typed config, also used by `app-dev`), `ProdConfig`, `MailConfig`/`BlobConfig` (`file` default or `gcs`), `PostgresRuntime` (always Postgres + ARES + configured blobs + catalog/pricing bootstrap only; zero dependency on `backend.sample`).
- **`backend/app-dev`** (JVM) — Local development entrypoints (`MemoryMain`, `DevPostgresMain`) with `MemoryConfig`, `DevPostgresConfig`, and full demo seeding (`DemoSeeder` + `mpbuilder.<ctx>.dev.*DevSeeder`, `backend.sample.jvm`).
- **`backend/sample`** — Sample showcase demo data (demo B2B accounts, 4 seeded demo orders, demo staff accounts), in-memory adapters (`AtomicRef`), `*SampleWiring` constructors, and `SampleShowcaseRuntime.make` (→ `ShowcaseRuntime`).

### Frontend (`modules/`)

- **`modules/ui-core`** (`ui-core.jvm`, `ui-core.js`) — Cross-compiled Kyo UI library with **zero** `org.scalajs.dom` imports and **zero** dependency on `backend.sample`. Talks to `StorefrontFacade` directly. Contains `Translations` (EN/CS Fluent), `AppTheme`, shared `ConfiguratorView`, `StorefrontApp`, and `CalculatorView`, plus JVM UI tests in `StorefrontUiSpec.scala`.
- **`modules/ui-admin-core`** (`ui-admin-core.jvm`, `ui-admin-core.js`) — Cross-compiled Kyo UI Backoffice library with **zero** `org.scalajs.dom` imports and **zero** dependency on `backend.sample`. Contains:
  - `mpbuilder.admin.port.BackofficeClient` — Pure Kyo async port (`BackofficeClient.fromFacade`).
  - `mpbuilder.admin.i18n.AdminTranslations` — EN/CS Fluent bundles composed with `Translations`.
  - `mpbuilder.admin.theme.AdminTheme` — Responsive sidebar/topbar/KPI/table/timeline `kyo.Stylesheet`.
  - `mpbuilder.admin.views` — Staff Login, Operations Dashboard, Order Intake Queue, Order Detail (manual stage controls, artwork review, staff notes, audit timeline), Catalog Manager, Pricing & Live Margin Simulator, Customer Manager & B2B Approvals, and Staff Directory & Store Delivery/Bank Settings.
  - JVM UI test suite in `modules/ui-admin-core/src/test/scala/mpbuilder/admin/BackofficeUiSpec.scala` covering RBAC, EN/CS i18n, and unified Storefront → Backoffice E2E order flow.
- **`modules/ui-browser`** (`ui-browser`, JS only) — `BrowserGlue`: DOM / `localStorage` glue shared by the SPAs (language & theme detection, master-detail splitter, artwork file bridge, scroll handling).
- **`modules/ui`** (`ui`, `ui-demo`) — Storefront Scala.js SPA (`#/catalog`, `#/builder`, `#/checkout`, `#/account`), sharing `StorefrontBoot` and `resources/`. `ui` (`scala-http/…/Main.scala`) is the HTTP-only production bundle (zero `backend.sample` / `ares`); `ui-demo` (`scala-demo/…/Main.scala`) is the static in-memory demo bundle (zero `ui-http-client`). Zero dependency on Backoffice (`ui-admin-core`, `backend.backoffice`); links to standalone Backoffice at `admin/index.html`.
- **`modules/ui-admin`** (`ui-admin`, `ui-admin-demo`) — Standalone deployable Scala.js Backoffice SPA (`out/site/admin/`), sharing `AdminBoot` and `resources/`. `ui-admin` is HTTP-only (zero `backend.sample` / `ares`); `ui-admin-demo` is the static in-memory demo (zero `ui-http-client`).
- **`modules/ui-http-client`** (`ui-http-client.{jvm,js}`, `ui-http-client.storefront.{jvm,js}`, `ui-http-client.backoffice.{jvm,js}`) — Shared HTTP transport (`HttpTransport`, `ApiCaller`; kyo-http client on JVM `src/main/scala-jvm`, `window.fetch` in browser `src/main/scala-js`) plus decoupled `HttpStorefrontFacade` (`StorefrontHttpClients`) and `HttpBackofficeFacade` (`BackofficeHttpClients`) submodules so storefront bundles have zero dependency on `ui-admin-core` or `backend.backoffice`. HTTP production bundles read `window.__API_BASE_URL__` (calculator: `apiBaseUrl` mount option), defaulting to `"/"`.
- **`modules/ui-editor-core`** (`ui-editor-core.jvm`, `ui-editor-core.js`) — Kyo UI Design Studio (`EditorController`, views, `EditorTranslations`, `EditorTheme.css`). Shared sources are DOM-free; `src/main/scala-js` holds the browser glue (`BrowserEditor` pointer/keyboard/drop bridge, `IndexedDbStores`).
- **`modules/ui-editor`** (`ui-editor`) — Design Studio page (`mpbuilder.editor.EditorMain`, `out/site/editor/`), standalone or embedded by the storefront in an iframe via `EmbedProtocol` (query params in, `postMessage` out). Never linked into the storefront/calculator/backoffice bundles (Kyo UI node ids collide across runtimes; ES-module splitting disables Closure — see `docs/analysis/visual-editor-architecture.md`).
- **`modules/ui-calculator`** (`ui-calculator`, `ui-calculator-demo`) — Standalone embeddable Scala.js widget (`mpbuilder.calculator.CalculatorWidget`) exporting global `MPCalculator.mount(selector, config)` without a main initializer, sharing `CalculatorBoot` and `resources/`. `ui-calculator` is HTTP-only; `ui-calculator-demo` is static in-memory.

## Domain & UI Conventions

- **Bounded context isolation** — Every `backend/<context>/01-c-core` depends ONLY on `backend/shared` (zero cross-core dependencies).
- **Opaque types with smart constructors** — IDs and value objects use Scala 3 opaque types validated via `mpbuilder.shared.Validation[E, A]` (error-accumulating; Kyo has none). Use `.unsafe(...)` only in tests/sample fixtures.
- **Kyo effects** — Service methods return `A < Async` or `A < (Async & Abort[E])`; wire services with plain constructors (`XServiceLive.make`, `*SampleWiring`, `SampleShowcaseRuntime.make`), not `Layer`s. Shared helpers live in `mpbuilder.shared.Effects` (`orFail`, `someOrFail`, `.either`, `.as`, `ref.update`, `Effects.traverse`, …) plus kyo-combinators (`mapAbort`, `orPanic`, `*>`). **Never discard an effect** (`-Wvalue-discard` is on): `ref.updateAndGet(f)` in a `Unit < Async` method silently never runs — use `ref.update(f)` / `.unit`. Mixed pure/effect `if`/`match` branches need an `A < S` ascription. Tests use kyo-test (`class XSpec extends Test[Any]`).
- **Money** — `Money` is an opaque type over `BigDecimal` (`HALF_UP` rounding). Never use `Double` for monetary calculations.
- **i18n** — UI copy lives in `Translations.scala` & `AdminTranslations.scala` (`kyo-i18n` Fluent bundles, EN & CS); domain entities use `LocalizedString`. Every UI change must keep EN & CS complete without missing-key markers (`‹` / `›`).
- **Persistence** — Repository ports stay `private[context]`; Postgres adapters live in `mpbuilder.<ctx>.db`. Transactional data (identity, customers, ordering, artwork, pricing promo codes) is **relational**: one column per field, ADTs as discriminator + payload columns with `CHECK`s, collections in child tables; read via private snake_case `*Row` case classes (`given SqlNaming = SqlNaming.SnakeCase`) and bind domain types with `SqlColumns`/`SharedColumns`. List/search ports take the filter (`search(OrderFilter)`) and Postgres evaluates it in SQL; the reference semantics live in the core (`OrderSearch`/`CustomerSearch`) and the contract spec checks both agree. Use a `JSONB` column (`Sql.jsonColumn`, kyo-schema `Schema` from `backend/json`) only for document-shaped configuration (catalog, pricelists, customer agreements, cost sheets) and frozen snapshots read back whole (order-line `ProductSnapshot`, `LocalizedString`). New tables go in a new `V<n>__*.sql` under `db/migration/<ctx>/` **and** must be appended to the context's `MigrationSet` (never edit applied migrations — checksums are verified). Every repository change must keep its in-memory/Postgres contract spec green.
- **Facade IDs & files** — Facades draw IDs from `IdSequence`. Artwork bytes are stored by `ArtworkService` via `BlobStorage` (`BlobIngest`, checked against `ArtworkStoragePolicy`), never in aggregates.
- **Design documents** — Geometry in mm relative to the trim box, fonts in pt, never pixels; images are `AssetId` references (content-addressed), never bytes. New document fields need defaults; breaking changes bump `DesignDocument.CurrentFormatVersion` with a migration in `DesignCodecs.decodeDocument`. Kyo UI's base CSS makes `div`/`header`/`section` flex **columns** — set `flex-direction:row` explicitly for row layouts.
- **Event handlers never await network I/O** — Kyo UI runs all event handlers sequentially on ONE drain fiber, so an awaiting handler freezes every later click. Handlers only set signals; loads *observe* them via `mpbuilder.ui.task.Loaders` (`latest` / `observe` = Kyo's `Signal.observe` + `Fiber.init`: each key value gets its own `Scope`, closed — interrupting its loads — before the next value), started under the page's `Scope`. Tests await loads with `settled`.
- **Kyo UI cross-platform purity** — Never import `org.scalajs.dom` or `backend.sample` inside `modules/ui-core` or `modules/ui-admin-core`. Browser-only glue (clipboard, `localStorage`, `window.location.hash`, `mailto:`) is injected via callbacks from `modules/ui`, `modules/ui-admin`, and `modules/ui-calculator` (shared pieces live in `modules/ui-browser`).

## Key Paths

| Area | Path |
|---|---|
| Build definition | `build.mill` |
| Backend bounded contexts | `backend/{shared,catalog,pricing,customers,artwork,ordering,manufacturing,identity}/` |
| Storefront BFF facade | `backend/storefront/src/main/scala/mpbuilder/storefront/` |
| Backoffice BFF facade | `backend/backoffice/src/main/scala/mpbuilder/backoffice/` |
| Sample showcase runtime | `backend/sample/src/main/scala/mpbuilder/sample/SampleShowcaseRuntime.scala` |
| SPA browser glue | `modules/ui-browser/src/main/scala/mpbuilder/ui/browser/BrowserGlue.scala` |
| BackofficeClient port | `modules/ui-admin-core/src/main/scala/mpbuilder/admin/port/BackofficeClient.scala` |
| i18n (EN/CS Fluent) | `modules/ui-core/src/main/scala/mpbuilder/ui/i18n/Translations.scala`, `modules/ui-admin-core/src/main/scala/mpbuilder/admin/i18n/AdminTranslations.scala` |
| Responsive Kyo Stylesheets | `modules/ui-core/src/main/scala/mpbuilder/ui/theme/AppTheme.scala`, `modules/ui-admin-core/src/main/scala/mpbuilder/admin/theme/AdminTheme.scala` |
| Shared Configurator | `modules/ui-core/src/main/scala/mpbuilder/ui/configurator/` |
| Storefront Views | `modules/ui-core/src/main/scala/mpbuilder/ui/storefront/` |
| Backoffice Views | `modules/ui-admin-core/src/main/scala/mpbuilder/admin/views/` |
| Calculator View | `modules/ui-core/src/main/scala/mpbuilder/ui/calculator/CalculatorView.scala` |
| JVM UI Tests | `modules/ui-core/src/test/scala/mpbuilder/ui/StorefrontUiSpec.scala`, `modules/ui-admin-core/src/test/scala/mpbuilder/admin/BackofficeUiSpec.scala` |
| Storefront SPA entrypoints | `modules/ui/src/main/{scala/mpbuilder/ui/StorefrontBoot.scala,scala-http/mpbuilder/ui/Main.scala,scala-demo/mpbuilder/ui/Main.scala}` |
| Standalone Admin SPA | `modules/ui-admin/src/main/{scala/mpbuilder/admin/AdminBoot.scala,scala-http/mpbuilder/admin/AdminMain.scala,scala-demo/mpbuilder/admin/AdminMain.scala}` |
| JSON codecs | `backend/json/src/main/scala/mpbuilder/json/` |
| DB platform & migrations | `backend/platform/src/main/scala/mpbuilder/platform/`, `backend/*/02-o-db/src/main/resources/db/migration/` |
| HTTP API DTOs / routes / server | `backend/{storefront,backoffice}/01-i-http-api/`, `backend/{storefront,backoffice}/02-i-http/`, `backend/api-kernel/`, `backend/app/…/mpbuilder/app/http/` |
| HTTP clients | `modules/ui-http-client/src/main/scala/mpbuilder/httpclient/` |
| Customer notifications | `backend/notifications/`, `backend/platform/src/main/scala/mpbuilder/platform/mail/`, `docs/analysis/customer-notifications.md` |
| Design Studio (editor) | `backend/design/01-c-core/`, `modules/ui-editor-core/`, `modules/ui-editor/`, `docs/analysis/visual-editor-architecture.md` |
| Calculator JS export | `modules/ui-calculator/src/main/{scala/mpbuilder/calculator/CalculatorBoot.scala,scala-http/mpbuilder/calculator/CalculatorWidget.scala,scala-demo/mpbuilder/calculator/CalculatorWidget.scala}` |

## Documentation Knowledge Base

Structured documentation lives in `docs/` with a master index at **[docs/INDEX.md](docs/INDEX.md)**.
