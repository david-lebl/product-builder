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
| Runtime & build | Node 24 (runs the `.ts` sources directly), pnpm workspaces, TypeScript 7 (typecheck only), Vite 8, Biome 2 |
| Domain | Plain TypeScript: `Result<A, E>` + `async`/`await`, branded types, `_tag` unions, immutable data; no effect library |
| Schemas | Zod 4: one definition gives the type, the wire / JSONB decoder and the OpenAPI schema |
| Persistence | PostgreSQL 17 via postgres.js tagged templates (relational tables, JSONB only for catalog/pricing configuration and documents), plain SQL migrations, one schema per context |
| HTTP API | Fastify 5; one endpoint contract drives the routes, the typed `fetch` client and OpenAPI / Swagger UI |
| UI | SolidJS 1.9 (fine-grained signals), CSS strings, Fluent i18n (`@fluent/bundle`) |
| Testing | Vitest 5: Node suites, jsdom UI suites, throwaway PostgreSQL containers via Testcontainers |
| CI/CD | GitHub Actions → GitHub Pages (static demo), GHCR images |

This branch is the **TypeScript** implementation of the platform. The same bounded contexts, BFF contracts, URLs,
features, copy and look also exist on other stacks in dedicated branches; the comparison and benchmarks are maintained
on `develop`: [alternatives/README.md](https://github.com/david-lebl/product-builder/blob/develop/alternatives/README.md).
One difference: manufacturing PDFs come from a **stub renderer** here, so this branch produces no print-ready PDFs yet
(see [modules/design/README.md](modules/design/README.md)).

## Architecture

An **isomorphic modular monolith** (hexagonal / DDD): the domain, pricing, rules and checkout logic use no Node API, so
the browser demo runs exactly the same code as the server.

```
platform/                        Node infrastructure: config, db (postgres.js pool, migrations), blob storage, mail

modules/                         Bounded contexts — domain + adapters only
├── shared/                      Kernel: Result, branded ids, Money, LocalizedString, EventBus, BlobStorage, IdSequence
├── catalog|pricing|customers|identity|ordering|artwork|manufacturing|design|notifications/
│   ├── 01-c-core/               Domain + public API; depends ONLY on shared
│   └── 02-*/                    Adapters: 02-o-db (PostgreSQL + migrations), 02-o-memory (in-memory), 02-o-ares, 02-o-pdf, ...
├── storefront/                  Customer BFF: 01-c-api (StorefrontFacade + models), 01-c-core (its implementation),
│                                01-i-http-api (/api/v1/storefront contract), 02-i-http (routes)
├── backoffice/                  Staff RBAC BFF: the same four parts, /api/v1/admin
└── api-kernel/                  Endpoint contracts, typed client; server side: routes, OpenAPI, rate limiter

ui/                              Solid UI libraries — no entrypoints
├── kit/                         Domain-free components, reactive helpers (ref, derived, run, Loaders), theme CSS, i18n
├── testkit/                     jsdom mount & interaction helpers (tests only)
├── files/                       Upload ports (UploadTransport, PickedFiles, BlobLinks)
├── shared/                      Domain widgets shared by apps, browser glue (hash routing, localStorage, blob store)
├── configurator/                Product configurator (storefront & calculator)
├── storefront/                  Storefront state, views & boot
├── calculator/                  Calculator widget view & boot
├── backoffice/                  Backoffice state, views & boot
├── studio/                      Design Studio controller, views & browser bridge
├── http-client/                 HTTP implementations of the facades & upload transport
└── e2e/                         jsdom tests spanning apps (storefront → backoffice, i18n bundles)

apps/                            Composition roots
├── runtime/                     wiring (assembleApp + context bridges), seed (bootstrap data), demo-data, showcase (in-memory runtime)
├── server/                      core (HTTP server assembly), prod (main.ts), dev (memory-main.ts, postgres-main.ts)
└── web/                         one main.js per app × mode: demo, demo-calculator (Pages, in-memory) ·
                                 storefront, backoffice, calculator (Docker, HTTP) · studio (both)

fixtures/                        Golden values & HTTP exchanges recorded from the original implementation (tests only)
```

The UI talks to transport-agnostic BFF facades (`StorefrontFacade`, `BackofficeFacade`) and runs in one of
two modes **with no view changes** — each its own bundle, so neither ships the other half:

- **Static demo** (GitHub Pages, `apps/web/demo*`): the backend runs inside the browser on the in-memory showcase.
- **Production** (Docker image, `apps/web/{storefront,backoffice,calculator}`): the same facades over the HTTP API
  backed by PostgreSQL, on the page's origin (or `window.__API_BASE_URL__` for an API elsewhere).

Key principles: **rules and pricing as data** (inspectable unions interpreted by engines), **expected failures as
values** (`Result`, configuration errors accumulated), **bounded-context isolation** enforced by `pnpm verify-deps`
in CI, and **one PostgreSQL schema per context**, each with its own migrations.

## Getting Started

**Prerequisites:** Node.js 24, pnpm (the version pinned in `package.json`, e.g. through `corepack enable`), and Docker
(or Podman) for PostgreSQL and the database tests.

```bash
pnpm install

pnpm dev:web --mode demo      # static demo, no backend: http://localhost:3000/ (/#/admin, /calculator/, /editor/)

pnpm dev:server               # in-memory API: http://localhost:8080/docs (Swagger UI), /openapi.json
pnpm dev:web                  # production apps on :3000 with the API proxied (/, /admin/, /calculator/, /editor/)
```

With PostgreSQL instead of the in-memory server:

```bash
docker compose up -d postgres
node --watch apps/server/dev/src/postgres-main.ts   # migrates and seeds the demo data on first boot
```

See **[HOW_TO_RUN.md](HOW_TO_RUN.md)** for every combination, server environment variables and demo logins.

### Checks and tests

```bash
pnpm verify-deps                          # layering rules + undeclared imports
pnpm typecheck
pnpm test                                 # everything (the database suites need Docker)
pnpm vitest run --project ui              # jsdom UI suites only (--project node: the rest)
pnpm vitest run modules/ordering/02-o-db  # one folder: the same contract against in-memory and PostgreSQL
pnpm lint
```

## Documentation

- **[HOW_TO_RUN.md](HOW_TO_RUN.md)**: local development guide (commands, builds, environment variables)
- **[docs/README.md](docs/README.md)**: documentation index (features, architecture, guides, archive)
- **[PLAN.md](PLAN.md)**: forward-looking roadmap and future ideas
- **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**: `platform / modules / ui / apps` layering and dependency rules
- **[docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md)**: persistence, HTTP API and blob storage design
- **[modules/design/README.md](modules/design/README.md)**: Design Studio architecture, document model and manufacturing PDF pipeline
- **[AGENTS.md](AGENTS.md)** (`CLAUDE.md`): commands and coding conventions for contributors and AI assistants
- **[docs/guides/troubleshooting.md](docs/guides/troubleshooting.md)** and **[docs/changelog/](docs/changelog/)**: known issues and work history

## License

MIT, see [LICENSE](LICENSE).
