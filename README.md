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
| Domain & effects | Kyo 1.0.0-RC7 (`kyo-core`, `kyo-combinators`: `Async`, `Abort`, `AtomicRef`, `Clock`), error-accumulating `Validation`, opaque types with smart constructors |
| UI | Kyo UI 1.0.0-RC7 (`kyo-ui`, `kyo-i18n` Fluent bundles), cross-compiled to JVM (tests) and Scala.js |
| Persistence | PostgreSQL 17 via `kyo-sql` (native wire driver + pool; relational tables, JSONB only for catalog/pricing configuration), schema-per-context migrations |
| HTTP API | `kyo-http` typed routes + server (generated OpenAPI / Swagger UI), kyo-http client (JVM) / `fetch` (browser), `kyo-schema` JSON |
| Testing | `kyo-test`, Kyo UI JVM render tests, `kyo-pod` throwaway PostgreSQL containers |
| CI/CD | GitHub Actions → GitHub Pages (static demo) |

### Stack alternatives

`develop` runs Kyo from UI to database. The same platform is also implemented on eight other stacks, each on its own
branch, to compare them on real code. Servers measured in one session on 2026-12-29 (12-core
Apple M6), the bundles of Kyo, Ox and TypeScript on 2026-12-26:

| Stack (branch) | Scope | Catalog, 65 KB JSON | Price quote | Server start | Idle memory | Browser bundles (gzip) |
|---|---|---:|---:|---:|---:|---:|
| [Kyo](alternatives/kyo.md) (`develop`) | Full stack | 36.5 k req/s | 87.8 k req/s | 1.8 s | 956 MiB | 7.36 MB |
| [ZIO + Laminar](alternatives/zio.md) (`zio`) | Full stack | 74.0 k | 83.2 k | 2.5 s | 369 MiB | 4.12 MB |
| [cats-effect + Laminar](alternatives/cats.md) (`cats`) | Full stack | 39.9 k | 65.5 k | 2.4 s | 374 MiB | 4.38 MB |
| [Ox + Laminar](alternatives/ox.md) (`ox`) | Full stack | 42.2 k | 88.4 k | 3.1 s | 561 MiB | 3.51 MB |
| [TypeScript + SolidJS](alternatives/typescript.md) (`typescript`) | Full stack, no PDF | 5.9 k | 22.3 k | 0.4 s | 180 MiB | **1.33 MB** |
| [Rust](alternatives/rust.md) (`rust`) | Backend, no PDF | **87.6 k** | **125.8 k** | **< 0.1 s** | **16 MiB** | — |
| [Go](alternatives/go.md) (`go`) | Backend, no PDF | 45.7 k | 117.1 k | **< 0.1 s** | 23 MiB | — |
| [Scala Native + cats-effect](alternatives/cats-native.md) (`cats-native`) | Backend, no PDF | 6.3 k | 32.9 k | **< 0.1 s** | 28 MiB | — |
| [Scala Native + Kyo](alternatives/kyo-native.md) (`kyo-native`) | Backend, experimental | 3.1 k | 10.3 k | 0.9 s | 1 122 MiB | — |

**In short:** Rust is the fastest and leanest server but adds a second language. Go does too; it is
close to Rust except on large JSON, and much quicker to build. ZIO is the strongest full stack on the
JVM. TypeScript has the smallest bundles and the fastest builds, but one process uses only one CPU core.

More: [comparison and rules](alternatives/README.md) · [all benchmarks](alternatives/benchmarks.md) ·
[library findings](alternatives/findings/README.md)

## Architecture

A **cross-compiled modular monolith** (hexagonal / DDD): every bounded context compiles to both the
JVM and Scala.js, so the browser demo runs the exact same domain, pricing, rules and checkout logic as
the server.

```
platform/                        JVM infrastructure: kyo-sql pool, migrations, blob storage, mail, PDF engine

modules/                         Bounded contexts — domain + adapters only
├── shared/                      Kernel: opaque IDs, Money, LocalizedString, EventBus, BlobStorage, IdSequence
├── catalog|pricing|customers|identity|ordering|artwork|manufacturing|design|notifications/
│   ├── 01-c-core/               Domain + public API; depends ONLY on shared (JVM + JS)
│   └── 02-*/                    Adapters: 02-o-db (kyo-sql PostgreSQL + migrations), 02-o-memory (in-memory), 02-o-ares, 02-o-pdf, ...
├── storefront/                  Customer BFF: 01-c-api (StorefrontFacade trait + models), 01-c-core (StorefrontFacadeLive),
│                                01-i-http-api (/api/v1/storefront, JVM + JS), 02-i-http routes
├── backoffice/                  Staff RBAC BFF: 01-c-api (BackofficeFacade trait + models), 01-c-core (BackofficeFacadeLive),
│                                01-i-http-api (/api/v1/admin), 02-i-http routes
├── api-kernel/                  Shared transport helpers: error envelope, status mapping, health; kyo-http helpers (JVM)
└── json/                        kyo-schema codecs (HTTP wire + JSONB documents)

ui/                              Kyo UI libraries (JVM + JS) — no entrypoints
├── kit/                         Domain-free components, theme tokens, AppI18n, Loaders (no modules.* dependency)
├── shared/                      Domain widgets shared by apps, upload ports, Language ↔ locale
├── configurator/                Product configurator (storefront & calculator)
├── storefront/                  Storefront state & views
├── calculator/                  Calculator widget view
├── backoffice/                  Backoffice views
├── studio/                      Design Studio controller & views
├── browser/                     DOM / localStorage glue (JS)
├── http-client/                 HTTP implementations of the facades
└── e2e/                         JVM tests spanning apps (storefront → backoffice, i18n bundles)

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
with the showcase data. See **[HOW_TO_RUN.md](HOW_TO_RUN.md)** for all runner options, manual `./mill` commands,
server environment variables, and demo logins.

### Tests

```bash
./mill __.test                               # everything (~140 tests; DB suites need Docker)
./mill apps.runtime.showcase.jvm.test               # cross-context domain & facade tests
./mill ui.backoffice.jvm.test                # Kyo UI render tests (RBAC, i18n)
./mill ui.e2e.test                           # storefront → backoffice intake E2E, EN/CS bundle completeness
./mill 'modules.ordering.02-o-db.test'       # same contract against in-memory and PostgreSQL
./mill apps.server.prod.test                      # live HTTP end-to-end, memory and PostgreSQL modes
```

## Documentation

- **[HOW_TO_RUN.md](HOW_TO_RUN.md)**: local development guide (`scripts/dev.scala`, manual `./mill` commands, env vars)
- **[docs/README.md](docs/README.md)**: evergreen documentation index (features, architecture, guides)
- **[alternatives/](alternatives/README.md)**: the platform on other stacks, with benchmarks and library findings
- **[PLAN.md](PLAN.md)**: forward-looking roadmap and future ideas
- **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**: `platform / modules / ui / apps` layering and dependency rules
- **[docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md)**: persistence, HTTP API and blob storage design
- **[modules/design/README.md](modules/design/README.md)**: Design Studio architecture, document model and manufacturing PDF pipeline
- **[AGENTS.md](AGENTS.md)** (`CLAUDE.md`): build commands and coding conventions for contributors and AI assistants
- **[.dev/](.dev/README.md)**: troubleshooting, tactical backlog, work history, and archived plans

## License

MIT, see [LICENSE](LICENSE).
