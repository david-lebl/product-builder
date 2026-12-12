# Product Builder

> ⚠️ **Note**: This project was built with the assistance of an LLM (Large Language Model).

A domain-driven print-shop platform: customers configure and price print products, upload artwork
with automated preflight (or design it online in the built-in Design Studio) and place orders; staff
accept, review and progress those orders and manage the catalog, pricing, customers and store settings
in a role-based backoffice.

**🌐 Live Demo (runs fully in the browser, no backend):** [https://david-lebl.github.io/product-builder/](https://david-lebl.github.io/product-builder/)

| App | URL |
|---|---|
| Storefront + Staff Backoffice (`#/admin`) | [david-lebl.github.io/product-builder](https://david-lebl.github.io/product-builder/) |
| Embeddable price calculator | [david-lebl.github.io/product-builder/calculator/](https://david-lebl.github.io/product-builder/calculator/) |
| Design Studio (visual editor) | [david-lebl.github.io/product-builder/editor/](https://david-lebl.github.io/product-builder/editor/) |

Orders placed in the storefront land immediately in Staff Order Intake: both run on one shared
in-memory runtime. Demo staff login: `admin@printshop.cz` / `staff1234`; demo customer:
`jan@printshoppro.cz` / `demo1234`.

| Storefront Catalog | Product Configurator |
|:---:|:---:|
| ![Storefront Catalog](docs/screenshots/storefront-catalog.png) | ![Product Configurator](docs/screenshots/product-configurator.png) |

| Staff Backoffice | Embeddable Price Calculator |
|:---:|:---:|
| ![Staff Backoffice](docs/screenshots/staff-backoffice.png) | ![Embeddable Price Calculator](docs/screenshots/price-calculator.png) |

| Design Studio Editor | Design Studio Templates |
|:---:|:---:|
| ![Design Studio Editor](docs/screenshots/design-studio-editor.png) | ![Design Studio Templates](docs/screenshots/design-studio-templates.png) |

## What It Does

**Storefront**
- **Product configurator** for 15 products in 5 groups (sheet print, large format, bound, specialty & packaging, promotional): materials, printing methods, ink configuration, finishes and specs, guided by a declarative compatibility rule engine with press-sheet imposition.
- **Live pricing** with a detailed breakdown, speed tiers (express / standard / economy) driven by shop-floor capacity, promo codes and **B2B dual pricing** (list vs. agreement price) for signed-in business customers.
- **Artwork upload** per product component with automated **prepress preflight** (resolution, bleed, trim size, colour space, page count, fonts, transparency), plus revisions after ordering.
- **Design online**: no print file? Each printable component can open the Design Studio and attach the finished design as its artwork.
- **Cart and checkout** with shop pickup or courier delivery; payment by QR bank transfer, card, or invoice on account (net terms for approved B2B accounts); password or passwordless sign-in (OTP by e-mail, IČO or DIČ).
- **My account**: order history, addresses, payment instructions, artwork status.

**Staff backoffice** (RBAC: Operator, Prepress, Manager, Admin)
- **Order intake**: queue, accept / hold / resume / cancel, manual stage progression (`Accepted → InProduction → ReadyForDispatch → Dispatched → Completed`), payment confirmation, line edits, internal notes, and an immutable audit timeline.
- **Artwork review**: approve, request changes or reject, upload corrected revisions, re-run preflight.
- **Catalog manager** for categories, presets, materials, finishes, printing methods, rules and showcases, with in-use protection and catalog versioning.
- **Pricing manager** for pricelists, B2B agreements, promo codes, cost sheets and a live margin simulator.
- **Customers** (approvals, tiers, credit terms, notes, audit trail), **staff directory**, and **store settings** (pickup locations, couriers, bank accounts).

**Design Studio** (visual editor): design business cards, flyers, posters, postcards, wall and desk calendars and photo books in the browser.
- **Templates** per product type, plus text (heading, body, handwritten), photos, clipart, shapes, backgrounds and layouts.
- **Print-true document model**: geometry in millimetres relative to the trim box, fonts in points, with bleed and safe-margin guides and live **print checks**.
- **Multi-page documents** (front/back, 13-page calendars with generated month grids, photo books), undo/redo and autosave on the device (IndexedDB).
- Runs standalone at `/editor/` or embedded in the storefront configurator, where the finished design becomes the line's artwork.

**Embeddable calculator**: a standalone widget (`MPCalculator.mount(selector, config)`) that prices products on any website, with e-mail ordering.

All UI copy is available in **English and Czech**.

## Tech Stack

| Area | Technology |
|---|---|
| Language & build | Scala 3.9.0, Scala.js 1.22.0, Mill 1.1.3, JDK 25 |
| Domain & effects | cats-effect 3 (`IO`, `EitherT[IO, E, A]` for typed errors, `Ref`, `Resource`), cats, fs2 byte streams, error-accumulating `Validation`, opaque types with smart constructors |
| UI | Laminar 17.2.1 (Airstream) on Scala.js, workflows on the same cats-effect `IO` as the backend, Fluent (EN/CS) bundles, per-library CSS strings |
| Persistence | PostgreSQL 17 via Doobie + HikariCP (relational tables, JSONB only for catalog/pricing configuration), schema-per-context migrations |
| HTTP API | Tapir endpoints on http4s Ember (generated OpenAPI / Swagger UI), Ember client (JVM) / `fetch` (browser), circe JSON |
| Testing | munit via `CESpec` (JVM and Scala.js), Laminar UI tests on Node + jsdom (`npm ci`), Testcontainers PostgreSQL |
| CI/CD | GitHub Actions → GitHub Pages (static demo) |

### Stack alternatives

The table above is this branch: `cats-backend` with the `laminar-ui` frontend on cats-effect, no Kyo left
([changelog](docs/changelog/2026-12-12-laminar-ui-on-cats-effect.md)). `develop` runs Kyo on both sides. The same platform with **one layer rewritten on another stack** lives on long-lived
`<stack>-<layer>` branches. They are compared, with the library bugs each rewrite found, in
**[docs/stack-alternatives/](docs/stack-alternatives/README.md)**, so the platform can switch stacks from facts and the
findings can go back to the open-source libraries.

| Layer | Branch | Stack | Status |
|---|---|---|---|
| backend | [`kyo-backend`](https://github.com/david-lebl/product-builder/tree/kyo-backend) | Kyo (kyo-http, kyo-sql, kyo-schema, kyo-test) | on `develop` |
| backend | [`zio-backend`](https://github.com/david-lebl/product-builder/tree/zio-backend) | ZIO 2 (zio-http, Magnum, jsoniter-scala, ZIO Test); Kyo UI via kyo-zio | alternative ([details & benchmarks](docs/stack-alternatives/backend/zio-backend.md)) |
| backend | [`cats-backend`](https://github.com/david-lebl/product-builder/tree/cats-backend) | cats-effect 3 (http4s + Tapir, Doobie, circe, fs2, munit); Kyo UI via a `Cats` bridge, then (follow-up) the Laminar UI on `IO`, no Kyo | alternative ([details & benchmarks](docs/stack-alternatives/backend/cats-backend.md)) |
| UI | [`kyo-ui`](https://github.com/david-lebl/product-builder/tree/kyo-ui) | Kyo UI (kyo-ui, kyo-i18n), JVM render tests | on `develop` |
| UI | [`laminar-ui`](https://github.com/david-lebl/product-builder/tree/laminar-ui) | Laminar (Airstream) over the Kyo facades, Node + jsdom tests | alternative ([details & comparison](docs/stack-alternatives/ui/laminar-ui.md)) |

## Architecture

A **cross-compiled modular monolith** (hexagonal / DDD): every bounded context compiles to both the
JVM and Scala.js, so the browser demo runs the exact same domain, pricing, rules and checkout logic as
the server.

```
platform/                        JVM infrastructure: Doobie/Hikari pool, migrations, blob storage, mail, PDF engine

modules/                         Bounded contexts — domain + adapters only
├── shared/                      Kernel: opaque IDs, Money, LocalizedString, EventBus, BlobStorage, IdSequence
├── catalog|pricing|customers|identity|ordering|artwork|manufacturing|design|notifications/
│   ├── 01-c-core/               Domain + public API; depends ONLY on shared (JVM + JS)
│   └── 02-*/                    Adapters: 02-o-db (Doobie PostgreSQL + migrations), 02-o-memory (in-memory), 02-o-ares, 02-o-pdf, ...
├── storefront/                  Customer BFF: 01-c-api (StorefrontFacade trait + models), 01-c-core (StorefrontFacadeLive),
│                                01-i-http-api (/api/v1/storefront, JVM + JS), 02-i-http routes
├── backoffice/                  Staff RBAC BFF: 01-c-api (BackofficeFacade trait + models), 01-c-core (BackofficeFacadeLive),
│                                01-i-http-api (/api/v1/admin), 02-i-http routes
├── api-kernel/                  Shared transport helpers: error envelope, status mapping, health; Tapir server helpers (JVM)
└── json/                        circe codecs (HTTP wire + JSONB documents)

ui/                              Laminar UI libraries (Scala.js) — no entrypoints
├── kit/                         Domain-free components, theme tokens, AppI18n, Loaders (no modules.* dependency)
├── ports/                       DOM-free upload / blob-link / network-activity ports (shared with http-client)
├── shared/                      Domain widgets shared by apps, upload state, Language ↔ locale
├── configurator/                Product configurator (storefront & calculator)
├── storefront/                  Storefront state & views
├── calculator/                  Calculator widget view
├── backoffice/                  Backoffice views
├── studio/                      Design Studio controller & views
├── browser/                     DOM / localStorage glue (JS)
├── http-client/                 HTTP implementations of the facades
└── e2e/                         Tests spanning apps (storefront → backoffice, i18n bundles)

apps/                            Composition roots
├── runtime/                     wiring (AppAssembly + ACL bridges), seed (bootstrap data), demo-data, showcase (in-memory runtime)
├── server/                      core (HTTP server assembly), prod (ProdMain), dev (MemoryMain, DevPostgresMain)
└── web/                         one main.js per app × mode: demo, demo-calculator (Pages, in-memory) ·
                                 storefront, backoffice, calculator (Docker, HTTP) · studio (both)
```

The UI talks to transport-agnostic BFF facades (`StorefrontFacade`, `BackofficeFacade`) and runs in one of
two modes **with no view changes** — each its own Scala.js bundle, so neither links the other half:

- **Static demo** (GitHub Pages, `apps/web/demo*`): the backend runs inside the browser on the in-memory sample runtime.
- **Production** (Docker image, `apps/web/{storefront,backoffice,calculator}`): the same facades over the HTTP API
  backed by PostgreSQL, on the page's origin (or `window.__API_BASE_URL__` for an API elsewhere).

Key principles: **rules and pricing as data** (inspectable ADTs interpreted by engines), **error
accumulation** with `Validation`, **bounded-context isolation** enforced by the build (`./mill verifyDeps`
checks the module-graph layering rules in CI), and **one
PostgreSQL schema per context**, each with its own migrations.

## Getting Started

> Quick start: see **[HOW_TO_RUN.md](HOW_TO_RUN.md)** for the one-command [`scripts/dev.scala`](scripts/dev.scala) runner covering all frontend, backend, and PostgreSQL combinations.

**Prerequisites:** Mill 1.1.3 (`./mill` wrapper included; it auto-downloads the JDK 25 pinned in `build.mill`,
so any installed `java` works), `scala-cli` (for [`scripts/dev.scala`](scripts/dev.scala)), and Docker
(or Podman) for PostgreSQL and the database tests.

### Static demo (no backend)

```bash
./scripts/dev.scala frontend                # http://localhost:3000/ (storefront), /#/admin (backoffice), /calculator/, /editor/
```

### API server

```bash
./scripts/dev.scala backend                 # in-memory storage; http://localhost:8080/docs (Swagger UI), /openapi.json
./scripts/dev.scala backend-db              # starts PostgreSQL via Docker Compose and runs with --storage=postgres
```

To run the frontend connected to the API server, use `./scripts/dev.scala frontend-api` (in-memory)
or `./scripts/dev.scala fullstack` (PostgreSQL). On first boot the database is migrated and seeded
with the showcase data. See **[HOW_TO_RUN.md](HOW_TO_RUN.md)** for all runner options and
**[docs/running-the-platform.md](docs/running-the-platform.md)** for manual `./mill` commands,
server flags, and demo logins.

### Tests

```bash
./mill __.test                               # everything (~140 tests; DB suites need Docker)
./mill apps.runtime.showcase.jvm.test               # cross-context domain & facade tests
./mill ui.backoffice.test                    # Laminar UI tests on Node + jsdom (RBAC, i18n; `npm ci` first)
./mill ui.e2e.test                           # storefront → backoffice intake E2E, EN/CS bundle completeness
./mill 'modules.ordering.02-o-db.test'       # same contract against in-memory and PostgreSQL
./mill apps.server.prod.test                      # live HTTP end-to-end, memory and PostgreSQL modes
```

## Documentation

- **[HOW_TO_RUN.md](HOW_TO_RUN.md)**: one-command local development guide (`scripts/dev.scala`)
- **[docs/INDEX.md](docs/INDEX.md)**: master index of all documentation (start here)
- **[PLAN.md](PLAN.md)**: goals and roadmap status; details in [docs_roadmap/platform_roadmap.md](docs_roadmap/platform_roadmap.md)
- **[docs/backend-persistence-and-http-api.md](docs/backend-persistence-and-http-api.md)**: persistence, HTTP API and blob storage design
- **[docs/stack-alternatives/](docs/stack-alternatives/README.md)**: the backend and UI on other stacks (`zio-backend`, `cats-backend`, `laminar-ui`, …), benchmarks, comparisons and library findings
- **[docs/running-the-platform.md](docs/running-the-platform.md)**: running the server and frontends
- **[docs/analysis/visual-editor-architecture.md](docs/analysis/visual-editor-architecture.md)**: Design Studio architecture, document model and storefront embedding
- **[guides/scala_3_modulith_boilerplate.md](guides/scala_3_modulith_boilerplate.md)**: the module and layer conventions
- **[CLAUDE.md](CLAUDE.md)**: build commands and coding conventions for contributors and AI assistants
- **[docs/troubleshooting.md](docs/troubleshooting.md)** and **[docs/changelog/](docs/changelog/)**: known issues and work history

## License

MIT, see [LICENSE](LICENSE).
