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

`develop` runs Kyo end to end (backend + Kyo UI). The exact same platform — same bounded contexts, BFF contracts,
URLs, features, copy and look — is also implemented end to end on **ZIO + Laminar**, **cats-effect + Laminar**,
**Ox + Tapir + Laminar** and **TypeScript** on dedicated branches, plus wire-compatible **Rust** and **Scala Native
(`cats-native`)** backend ports (unchanged Scala.js frontend). Full comparisons, benchmarks and upstream library
findings live in **[alternatives/](alternatives/README.md)**.

| Stack | Branch | Backend & effects | Frontend & tests | Status |
|---|---|---|---|---|
| **Kyo** | [`develop`](https://github.com/david-lebl/product-builder/tree/develop) | Kyo 1.0.0-RC7 (`kyo-http`, `kyo-sql`, `kyo-schema`, `kyo-test`) | Kyo UI (`kyo-ui`, `kyo-i18n`), JVM tests | **on `develop`** ([details](alternatives/kyo.md)) |
| **ZIO + Laminar** | [`zio`](https://github.com/david-lebl/product-builder/tree/zio) | ZIO 2 (`zio-http`, Magnum, jsoniter-scala, ZIO Test) | Laminar 17 + ZIO, Node + jsdom tests | alternative ([details](alternatives/zio.md)) |
| **cats-effect + Laminar** | [`cats`](https://github.com/david-lebl/product-builder/tree/cats) | cats-effect 3 (http4s Ember, shared Tapir + sttp4, Doobie, circe, fs2, munit) | Laminar 17 + `IO`, Node + jsdom tests | alternative ([details](alternatives/cats.md)) |
| **Ox + Tapir + Laminar** | [`ox`](https://github.com/david-lebl/product-builder/tree/ox) | Ox 1.1.3 (JDK 25 Loom, Tapir Netty Sync + shared sttp4, direct Magnum, jsoniter-scala, munit) | Laminar 17 + `Future` (zero effect runtime in JS), Node + jsdom tests | alternative ([details](alternatives/ox.md)) |
| **Rust (backend)** | [`rust`](https://github.com/david-lebl/product-builder/tree/rust) | Rust 1.100 (tokio 1.55, axum 0.8, sqlx 0.8, serde, lettre; PDF stubbed) | Unchanged Scala.js frontend (`ui/` + `apps/web/`) | backend alternative ([details](alternatives/rust.md)) |
| **Scala Native (`cats-native`)** | [`cats-native`](https://github.com/david-lebl/product-builder/tree/cats-native) | Scala 3.9.0 + Scala Native 0.5.14 (cats-effect 3.7, http4s Ember, Tapir, Skunk 2.0, fs2-io SMTP & GCS REST; PDF stubbed) | Unchanged Scala.js Laminar frontend (`ui/` + `apps/web/`, shared Scala cores) | backend alternative ([details](alternatives/scala-native-cats.md)) |
| **Scala Native (`kyo-native`)** | [`kyo-native`](https://github.com/david-lebl/product-builder/tree/kyo-native) | Scala 3.9.0 + Scala Native 0.5.14 (Kyo 1.0.0-RC7: `kyo-http`, `kyo-sql-postgres`, `kyo-schema`, embedded SQL migrations; PDF/GCS/SMTP stubbed) | Unchanged Scala.js Kyo UI frontend (`ui/` + `apps/web/`); UI tests run natively | backend + UI-test alternative ([details](alternatives/scala-native-kyo.md)) |
| **TypeScript** | [`typescript`](https://github.com/david-lebl/product-builder/tree/typescript) | Node 24, `async`/`await` + `Result` (Fastify, Zod, postgres.js) | SolidJS 1.9, jsdom tests | alternative, PDF rendering is a stub ([details](alternatives/typescript.md)) |

**Headline benchmarks** (12-core Apple Silicon, JDK 25, Mill 1.1.3, Rust 1.100; server rows from a 5-way 3-round Gatling 3.16 session — full tables in **[alternatives/benchmarks.md](alternatives/benchmarks.md)**):

| Metric | Kyo (`develop`) | ZIO + Laminar (`zio`) | cats-effect + Laminar (`cats`) | Ox + Tapir + Laminar (`ox`)\*\* | Rust (backend) |
|---|---:|---:|---:|---:|---:|
| `GET /healthz` (req/s, p99) | 153.2 k (0.41 ms) | 160.5 k (0.64 ms) | 128.0 k (1.34 ms) | 93.1 k (0.73 ms) | **186.3 k** (0.29 ms) |
| `GET /storefront/catalog` ~65 KB JSON | 31.1 k (3.10 ms) | 68.5 k (1.80 ms) | 13.6 k (6.74 ms) | 34.2 k (3.10 ms) | **79.0 k** (1.32 ms) |
| `POST /builder/preset-quote` | 87.9 k (0.84 ms) | 101.8 k (1.26 ms) | 55.1 k (1.95 ms) | 69.9 k (2.21 ms) | **123.1 k** (0.72 ms) |
| 16 MiB HTTP upload | 87 MiB/s | 194 MiB/s | 206 MiB/s | 194 MiB/s | **310 MiB/s** |
| Server start → `/healthz` 200 | 1.79 s | 2.55 s | 2.10 s | 2.68 s | **0.03 s** |
| Server RSS (idle / after load) | 0.95 / 0.73 GB | 0.36 / 0.36 GB | 0.37 / 1.00 GB | 0.55 / 0.85 GB | **16 / 19 MB** |
| Prod artifact / `/openapi.json` | 124.9 MB / 32.8 MB | 117.2 MB / 0.42 MB | 145.5 MB / **0.28 MB** | 151.3 MB / 0.29 MB | **34.3 MB** / 0.88 MB (static) |
| All 6 browser bundles `fullLinkJS` (gzip) | 7.29 MB | 3.65 MB (−50 %) | **3.44 MB** (−53 %)\* / 3.73 MB (Tapir) | **3.51 MB** (−52 %, Tapir) | — (Scala.js FE) |
| `fullLinkJS` link time (all 6 bundles) | 151 s | 60 s (−60 %) | **57 s**\* (−62 %) | 62 s (−59 %) | — (Scala.js FE) |
| Clean UI compile (`ui/` + `apps/web/`) | 231 s median | 43.7 s (−81 %) | — | **13.2 s** (−94 %) | — (Scala.js FE) |

*\*`cats` hand-rolled HTTP client (#319) is 3.44 MB gzip; `cats` with shared cross-compiled Tapir endpoints + sttp4
(#321) is 3.73 MB gzip (~+70 KB per HTTP bundle). \*\*`ox` ran with Netty/Tapir SLF4J DEBUG logging in the 5-way
session (see [alternatives/benchmarks.md](alternatives/benchmarks.md)).*

**TypeScript** was measured in a separate session, side by side with `zio` (4–12 % faster there than above): catalog
5.8 k vs 76.9 k req/s, quotes 23.0 k vs 110.2 k req/s (one Node process uses one core), start 0.25–0.48 s vs 2.35–2.44 s, idle
RSS 0.18 vs 0.37 GB. Its six browser bundles total **1.33 MB** gzip.

**Scala Native (`cats-native`)** was measured in a separate session side by side with JVM `cats` (`ReleaseFast`, Immix
GC): start **0.03 s** vs 1.84 s (**61× faster**), idle RSS **29 MB** vs 348 MB (**12× less**), post-load RSS **394 MB**
vs 1.92 GB (**4.9× less**), 16 MiB uploads **202** vs 218 MiB/s (93 % of JVM), prod binary **45.0 MB** (no JRE), and
peak throughput 59.3 k / 6.3 k / 33.1 k vs 138.2 k / 18.1 k / 64.2 k req/s (0.35×–0.52× JVM) with 6×–8× lower max tail
latency (10–14 ms vs 61–124 ms).

**Scala Native (`kyo-native`)** compiles the exact `develop` Kyo backend (zero domain/DB rewrites) with Scala Native
0.5.14 (`ReleaseFast`, Immix GC): warm start **0.89–0.91 s** (1.49 s cold, ~2× faster than JVM Kyo), `/healthz`
**122.0 k req/s** (p99 0.61 ms, 2× faster than `cats-native`), and **92 MB** prod binary (no JRE), but Kyo's 32.8 MB
startup OpenAPI spec keeps idle RSS at **1.12 GB** and Immix stop-the-world GC pauses (9.4–15.5 s) limit JSON-heavy
endpoints to **1.52 k** (`catalog`) / **10.3 k** (`preset-quote`) req/s and 16 MiB uploads to **51 MiB/s** (fresh
server; `LargeAllocator` OOMs after sustained load).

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
- **[docs/README.md](docs/README.md)**: documentation index (features, architecture, guides, archive)
- **[alternatives/](alternatives/README.md)**: full-stack and backend alternatives (`zio` = ZIO + Laminar, `cats` = cats-effect + Laminar, `cats-native` = Scala Native + cats-effect, `ox` = Ox + Tapir + Laminar, `rust` = Rust backend, `typescript` = Node + SolidJS), [benchmarks](alternatives/benchmarks.md) and [library findings](alternatives/findings/README.md)
- **[PLAN.md](PLAN.md)**: forward-looking roadmap and future ideas
- **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**: `platform / modules / ui / apps` layering and dependency rules
- **[docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md)**: persistence, HTTP API and blob storage design
- **[modules/design/README.md](modules/design/README.md)**: Design Studio architecture, document model and manufacturing PDF pipeline
- **[AGENTS.md](AGENTS.md)** (`CLAUDE.md`): build commands and coding conventions for contributors and AI assistants
- **[docs/guides/troubleshooting.md](docs/guides/troubleshooting.md)** and **[docs/changelog/](docs/changelog/)**: known issues and work history

## License

MIT, see [LICENSE](LICENSE).
