# AGENTS.md

Guidance for AI assistants (Claude, Codex, Copilot, Cursor, …) and contributors on the **`go`** branch: the **`zio`** stack (ZIO 2 + Laminar) plus a Go backend. (`CLAUDE.md` imports this file via `@AGENTS.md`.)

## Development Stage: Prefer Breaking Changes

This platform is under active development and **has never been deployed to production** (no external API consumers, no production databases, no persisted user data; GitHub Pages is an in-memory demo). Optimize for the cleanest design, not compatibility:

- **Change at the root.** Rename, reshape, or delete types, fields, facade/port methods, HTTP routes, and DTOs directly, updating all call sites in the same change. No deprecated aliases, shims, adapters, feature flags, `Option` fields kept "for old data", or parallel `v2` APIs.
- **Prefer a generic rewrite over a special case** and **delete dead code** you make obsolete.
- **Migrations & document formats:** SQL migrations may be edited, squashed, or renumbered instead of stacking corrective `V<n>` files (reset local DBs with `docker compose down -v`; test DBs are recreated per run). `DesignDocument` changes do not need decode migrations for old formats unless trivial. (Strict append-only migrations and format bumps apply only once deployed to production.)
- **Still required:** everything compiles, all tests stay green, EN & CS translations stay complete, bounded-context boundaries hold (`./mill verifyDeps`), and affected docs are updated. Call out notable breaking changes in PR descriptions / changelogs.

## Go Backend (`go/`)

`go/` is a wire-compatible rewrite of the whole JVM backend in Go; it serves the unchanged Scala.js frontend. Start with [go/README.md](go/README.md); the rules for its code are in [go/CONVENTIONS.md](go/CONVENTIONS.md). The Scala sources stay the specification. Everything below describes them, so change both sides together. Only manufacturing PDFs are stubbed in Go.

```bash
cd go && gofmt -l . && go vet ./... && go test -race ./...     # Docker must run for the PostgreSQL tests
go run ./cmd/mp-server dev-memory                              # http://localhost:8080

# The Scala end-to-end spec against the Go server (from the repository root)
(cd go && go build -o ../out/mp-server ./cmd/mp-server)
GO_SERVER_BIN=$PWD/out/mp-server ./mill apps.server.dev.test.testOnly mpbuilder.app.dev.PlatformE2ESpec
```

## Prerequisites & Stack

- **JDK 25** — **handled automatically** by `//| mill-jvm-version: temurin:25.0.1` in `build.mill`. Just run `./mill …`; do not switch JDKs, run `sdk use`, or export `JAVA_HOME`, and never revert it to `system`.
- **Scala 3.9.0**, **Scala.js 1.22.0**, **Mill 1.1.3**
- **Backend (ZIO-native):** ZIO 2 + `zio-streams`, `zio-prelude` (`Validation`), `jsoniter-scala` (JSON: wire, JSONB, browser), `zio-schema` (JVM only, OpenAPI description), Magnum (`magnumzio`, `magnumpg`) over PostgreSQL JDBC + HikariCP (PostgreSQL 17), `zio-http` (Endpoint API, Netty server, OpenAPI, JVM client), ZIO Test (`mpbuilder.testkit.ZSpec`), Testcontainers. Zero Kyo anywhere.
- **UI (Laminar 17.2.1 + ZIO on Scala.js):** Airstream signals + `VarRef`, `UiRuntime`, `Loaders`, pure-Scala Fluent i18n (`AppI18n`), plain CSS themes, ZIO Test + `jsdom` (`ui/testkit`'s `Dom`).
- **Node.js + `npm ci`** at repo root is required to run Scala.js UI test suites (`ui.*.test`).
- **Docker or Podman** must be running for `02-o-db`, `platform.db`, and `apps.server.*` tests (Testcontainers; colima socket auto-detected), or set `TEST_DATABASE_URL` to a PostgreSQL instance whose role has `CREATEDB`.

## Build, Test & Run Commands

```bash
# Core checks
./mill verifyDeps                        # module-graph layering rules (fast, no compilation; CI runs first)
./mill __.compile                        # compile everything (JVM + Scala.js)
./mill __.test                           # run all tests (backend JVM + Scala.js Laminar UI on jsdom; npm ci first)
./mill mill.scalalib.scalafmt/checkFormatAll   # formatting check (.scalafmt.conf); reformatAll to fix

# Targeted test suites
./mill apps.runtime.showcase.jvm.test    # full-graph StorefrontFacade / BackofficeFacade specs
./mill ui.kit.test                       # also: ui.storefront, ui.calculator, ui.backoffice, ui.studio (.test)
./mill ui.e2e.test                       # storefront → backoffice flows + EN/CS Fluent bundle parity
./mill 'modules.pricing.01-c-core.jvm.test'
./mill 'modules.ordering.02-o-db.test'   # in-memory vs Postgres persistence contract tests
./mill apps.server.prod.test             # live HTTP E2E (also apps.server.dev.test)

# Scala.js bundles (out/apps/web/<module>/{fastLinkJS,fullLinkJS}.dest/main.js)
# Mill 1.x runs only the first task in `./mill a b` — use wildcards for fastLinkJS,
# and link ONE bundle per ./mill invocation for fullLinkJS (OOM guard).
./mill 'apps.web._.fastLinkJS'           # all 6 bundles: demo, demo-calculator, storefront, backoffice, calculator, studio
./mill apps.web.storefront.fullLinkJS    # single production bundle

# Local dev servers & static site assembly (see HOW_TO_RUN.md for env vars & demo logins)
./scripts/dev.scala frontend --watch     # demo bundles (in-memory showcase)
./scripts/dev.scala frontend-api --watch # production bundles against local in-memory API
./scripts/dev.scala site                 # GitHub Pages demo → out/site/ (add --fast for fastLinkJS; site-prod for Docker)
./mill apps.server.dev.run               # zero-DB in-memory API (Swagger UI at :8080/docs, OpenAPI at /openapi.json)
```

## Architecture at a Glance

Four top-level folders, each with its own `package.mill` (Mill paths mirror folders, e.g. `modules/ordering/02-o-db` → `modules.ordering.02-o-db`):

| Folder | Role | Allowed dependencies |
|---|---|---|
| `platform/` | JVM infrastructure (`config`, `db`, `blob`, `mail`, `pdf`) wrapping SDKs into ZIO APIs + plain `*Config` | `modules/shared`, other `platform/*` |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters), shared kernels (`shared`, `api-kernel`, `json`, `testkit`), and Storefront / Backoffice BFFs (`01-c-api` · `01-c-core` · `01-i-http-api` · `02-i-http`) | Context core: `modules/shared` only; adapter: own core, `shared`, `json`, `platform/*` (+ explicit `crossContextAdapterDeps` in `build.mill`); BFF `01-c-api`: context cores |
| `ui/` | Laminar + ZIO UI libraries (`kit`, `files`, `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`, `http-client`, `testkit`, `e2e`) — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api`, domain cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`). Never BFF `01-c-core`, `02-o-*`, `02-i-http`, or `apps/` |
| `apps/` | Composition roots — the ONLY layer that picks adapters: `runtime/` (`AppAssembly`, `seed`, `demo-data`, `showcase`), `server/` (`core`, `prod`, `dev`), `web/` (one bundle per app × mode) | Production web bundles never `apps/runtime/*`; demo web bundles never `ui/http-client`; `apps/server/prod` never `showcase`/`demo-data`. Only `apps/` may depend on BFF `01-c-core` |

`./mill verifyDeps` (defined at the bottom of `build.mill`) enforces every rule above on main modules. Full module tree, dependency diagram, and web bundle table: **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**.

## Conventions, Preferred Style & Common Pitfalls

### Domain & ZIO Backend
- **Context isolation:** Every `modules/<ctx>/01-c-core` depends only on `modules/shared` and cross-compiles to JVM + JS.
- **Opaque types & Money:** Validate IDs and value objects via `zio.prelude.Validation[E, A]` (`.unsafe` only in tests/fixtures; non-empty lists use `zio.NonEmptyChunk`). `Money` wraps `BigDecimal` (`HALF_UP`) — never use `Double` for money.
- **Plain wiring, no `ZLayer`s:** Services return `UIO[A]` or `IO[E, A]` and wire via plain constructors (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`). Use helpers in `mpbuilder.shared.Effects`.
- **Never nest or discard effects:** `.map(x => zioEffect)` produces `ZIO[…, ZIO[…]]` whose inner effect silently never runs — use `flatMap` (`-Wvalue-discard` is enabled). `.either`/`catchAll` do not catch defects; loops that must survive defects use `.exit`/`catchAllCause`.
- **JSON (`jsoniter-scala` + `zio-schema`):** Import with `import mpbuilder.json.JsonSupport.{*, given}`. Every enum, sealed trait, and opaque type needs its own `given` (otherwise nested types inherit the enclosing config or dealias bypassing smart constructors). Route modules must `import ApiServer.given` or `zio-http` silently falls back to Schema JSON (`EndpointCodecsSpec` verifies this).
- **Persistence (Magnum):** Repository ports are `private[<ctx>]`. Transactional data is relational (`*Row derives DbCodec` by column position, `SqlColumns`/`SharedColumns`, SQL-side `search(*Filter)`); reserve JSONB for document-shaped config and frozen snapshots. Beware `sql"..."` string escapes (`'\s+'` becomes `'s+'`). Keep `02-o-memory` and `02-o-db` contract specs green; register new migrations in `MigrationSet`.
- **HTTP (`zio-http`):** Never use `inStream[Byte]` for binary uploads (validates byte-by-byte); use `inStream[Chunk[Byte]]` with our octet-stream codec. List CORS headers in both cases (`Middleware.cors` matches case-sensitively). Re-price checkout/quick-order items server-side; never trust client prices.
- **IDs, files & design docs:** Draw IDs from `IdSequence`. Stream artwork via staged uploads into `BlobStorage`; store `StoredFile` keys, never URLs. Design documents use mm relative to trim box and pt for fonts (never px), with `AssetId` refs.

### Laminar + ZIO UI & Scala.js
- **Event handlers never await network I/O:** Handlers use `.run(program: => UIO[Unit])` / `.runWith` (runs synchronous state updates immediately inside the event, forks async work). Background loads observe state via `mpbuilder.ui.kit.task.Loaders` under a `Scope`.
- **Laminar gotchas:** Build reactive regions with `onMountInsert` / `signal.render` (never reuse a bare `child <--` modifier across remounts — it renders empty). Guard `Subscription.kill()` with `!sub.isKilled`. Base CSS makes `div`/`header`/`section` flex columns (set `flexDirection.row` explicitly). Watch `L.*` short-name clashes (`L.label`, `L.title`).
- **Cross-platform & kit purity:** `ui/kit` never imports `modules.*`; no `ui/*` main module depends on `apps.runtime.showcase`. Keep EN & CS Fluent translations complete in the lowest owning UI library (`ui.e2e.test` enforces parity and single ownership).
- **Scala.js ES2015:** Never use Unicode-property regex (`\p{L}`, `\p{M}`), lookbehinds, or named groups in cross-compiled code.

### Testing
- All tests (JVM and Scala.js/jsdom) extend `mpbuilder.testkit.ZSpec` as an **`object`** (a `class` spec silently runs zero tests in ZIO Test).
- **No `sleep`-based synchronization:** Await UI loads with `state.settled` / `configurator.settled` and concurrent backend work with latches/promises (`ManualClock` for time control).

## Skills & Documentation

- **Skills** (canonical under `.agents/skills/`, symlinked at `.claude/skills/` — read before matching work):
  - [.agents/skills/feature-workflow/SKILL.md](.agents/skills/feature-workflow/SKILL.md) — risk-tiered (S/M/L) feature pipeline: spec-with-defaults confirmation, vertical slices, review loops, selective checks, and `.dev/backlog/` capture.
  - [.agents/skills/code-review/SKILL.md](.agents/skills/code-review/SKILL.md) — dual-axis (white-box + black-box) review checklist across spec, DDD/architecture, ZIO/Laminar pitfalls, security, and test strength.
  - [.agents/skills/platform-and-adapters/SKILL.md](.agents/skills/platform-and-adapters/SKILL.md) — deciding where backend code belongs (`01-c-core` vs `02-*` vs `platform/*`).
  - [.agents/skills/scala-ddd-style/SKILL.md](.agents/skills/scala-ddd-style/SKILL.md) — Scala 3 / DDD / FP house rules (ADTs, opaque types, illegal states unrepresentable, pure transitions, review checklist).
  - [.agents/skills/zio-backend-and-persistence/SKILL.md](.agents/skills/zio-backend-and-persistence/SKILL.md) — ZIO effects, jsoniter-scala, Magnum/PostgreSQL persistence, zio-http routes, and contract tests.
  - [.agents/skills/laminar-zio-ui-development/SKILL.md](.agents/skills/laminar-zio-ui-development/SKILL.md) — Laminar + ZIO reactive idioms, `VarRef`/`Loaders`, jsdom tests, Scala.js gotchas, CSS/i18n ownership.
  - [.agents/skills/add-product-or-pricing/SKILL.md](.agents/skills/add-product-or-pricing/SKILL.md) — checklist for adding products, materials, finishes, compatibility rules, or pricing rules.
  - [.agents/skills/verify-and-pr/SKILL.md](.agents/skills/verify-and-pr/SKILL.md) — pre-commit / pre-PR verification workflow (`verifyDeps`, tests, scalafmt, Scala.js linking).
  - [.agents/skills/pr-description-style/SKILL.md](.agents/skills/pr-description-style/SKILL.md) — writing reviewer-first PR titles and descriptions (map & decisions, not diff inventory).
  - [.agents/skills/post-work-docs/SKILL.md](.agents/skills/post-work-docs/SKILL.md) — post-task changelog, troubleshooting, backlog, and doc updates.
- **Evergreen docs index:** **[docs/README.md](docs/README.md)**
  - [docs/architecture/module-layout.md](docs/architecture/module-layout.md) — full module map, dependency graph, `verifyDeps` rules, web bundles.
  - [docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md) — PostgreSQL/Magnum, zio-http, OpenAPI, uploads.
  - [docs/architecture/ui-design-system.md](docs/architecture/ui-design-system.md) — `ui/kit` tokens, themes, icons, loading UX.
  - [docs/guides/style-and-lessons-learned.md](docs/guides/style-and-lessons-learned.md) — preferred engineering style and recurring mistakes distilled from past sessions.
  - [docs/features/README.md](docs/features/README.md) — business & feature specs; module-local READMEs (`modules/{design,artwork,notifications}/README.md`); [HOW_TO_RUN.md](HOW_TO_RUN.md).
- **Volatile dev memory:** **[.dev/README.md](.dev/README.md)** — [.dev/backlog/](.dev/backlog/README.md) (opportunistic tech debt & cleanups — capture here instead of polluting feature PRs), [.dev/troubleshooting/](.dev/troubleshooting/README.md) (indexed build, ZIO, Laminar, Scala.js, pricing, and Docker issues), `.dev/changelog/`, `.dev/archive/`.
- **Stack alternatives:** This branch is `zio` (ZIO + Laminar). Other stacks live on `develop` (Kyo), `cats` (cats-effect + Laminar), `ox`, `typescript`, `rust`, `cats-native`, `kyo-native`; `alternatives/` is maintained on `develop` only.
