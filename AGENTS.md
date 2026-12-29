# AGENTS.md

Guidance for AI assistants (Claude, Codex, Copilot, Cursor, …) and contributors. (`CLAUDE.md` imports this file via `@AGENTS.md`.)

## Development Stage: Prefer Breaking Changes

This platform is under active development and **has never been deployed to production** (no external API consumers, no production databases, no persisted user data; GitHub Pages is an in-memory demo). Optimize for the cleanest design, not compatibility:

- **Change at the root.** Rename, reshape, or delete types, fields, facade/port methods, HTTP routes, and DTOs directly, updating all call sites in the same change. No deprecated aliases, shims, adapters, feature flags, `Option` fields kept "for old data", or parallel `v2` APIs.
- **Prefer a generic rewrite over a special case** and **delete dead code** you make obsolete.
- **Migrations & document formats:** SQL migrations may be edited, squashed, or renumbered instead of stacking corrective `V<n>` files (reset local DBs with `docker compose down -v`; test DBs are recreated per run). `DesignDocument` changes do not need decode migrations for old formats unless trivial. (Strict append-only migrations and format bumps apply only once deployed to production.)
- **Still required:** everything compiles, all tests stay green, EN & CS translations stay complete, bounded-context boundaries hold (`./mill verifyDeps`), and affected docs are updated. Call out notable breaking changes in PR descriptions / changelogs.

## Prerequisites & Stack

- **JDK 25** (required by `kyo-ui:1.0.0-RC7`, class file version 69.0) — **handled automatically** by `//| mill-jvm-version: temurin:25.0.1` in `build.mill`. Just run `./mill …`; do not switch JDKs, run `sdk use`, or export `JAVA_HOME`, and never revert it to `system`.
- **Scala 3.9.0**, **Scala.js 1.22.0**, **Mill 1.1.3**
- **Kyo 1.0.0-RC7 everywhere:** `kyo-core`, `kyo-combinators`, `kyo-schema-json`, `kyo-sql-postgres` (PostgreSQL 17 native wire driver), `kyo-http`, `kyo-test`, `kyo-pod`, `kyo-ui`, `kyo-i18n`. No ZIO, Tapir, Magnum, Flyway, JDBC, or jsoniter.
- **Docker or Podman** must be running for `02-o-db`, `platform.db`, and `apps.server.*` tests (`kyo-pod`), or set `TEST_DATABASE_URL` to a PostgreSQL instance whose role has `CREATEDB`.

## Build, Test & Run Commands

```bash
# Core checks
./mill verifyDeps                        # module-graph layering rules (fast, no compilation; CI runs first)
./mill __.compile                        # compile everything (JVM + Scala.js)
./mill __.test                           # run all test suites (backend + JVM UI + DB)
./mill mill.scalalib.scalafmt/checkFormatAll   # formatting check (.scalafmt.conf); reformatAll to fix

# Targeted test suites
./mill apps.runtime.showcase.jvm.test    # full-graph StorefrontFacade / BackofficeFacade specs
./mill ui.kit.jvm.test                   # also: ui.storefront, ui.calculator, ui.backoffice, ui.studio (.jvm.test)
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
| `platform/` | JVM infrastructure (`config`, `db`, `blob`, `mail`, `pdf`) wrapping SDKs into Kyo APIs + plain `*Config` | `modules/shared`, other `platform/*` |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters), shared kernels (`shared`, `api-kernel`, `json`), and Storefront / Backoffice BFFs (`01-c-api` · `01-c-core` · `01-i-http-api` · `02-i-http`) | Context core: `modules/shared` only; adapter: own core, `shared`, `json`, `platform/*` (+ explicit `crossContextAdapterDeps` in `build.mill`); BFF `01-c-api`: context cores |
| `ui/` | Cross-compiled Kyo UI libraries (`kit`, `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`, `http-client`, `browser`, `e2e`) — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api`, domain cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`). Never BFF `01-c-core`, `02-o-*`, `02-i-http`, or `apps/` |
| `apps/` | Composition roots — the ONLY layer that picks adapters: `runtime/` (`AppAssembly`, `seed`, `demo-data`, `showcase`), `server/` (`core`, `prod`, `dev`), `web/` (one bundle per app × mode) | Production web bundles never `apps/runtime/*`; demo web bundles never `ui/http-client`; `apps/server/prod` never `showcase`/`demo-data`. Only `apps/` may depend on BFF `01-c-core` |

`./mill verifyDeps` (defined at the bottom of `build.mill`) enforces every rule above on main modules. Full module tree, dependency diagram, and web bundle table: **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**.

## Conventions, Preferred Style & Common Pitfalls

### Domain & Kyo Backend
- **Context isolation:** Every `modules/<ctx>/01-c-core` depends only on `modules/shared` and cross-compiles to JVM + JS.
- **Opaque types & Money:** Validate IDs and value objects via `mpbuilder.shared.Validation[E, A]` (use `.unsafe` only in tests/fixtures). `Money` wraps `BigDecimal` (`HALF_UP`) — never use `Double` for money.
- **Plain wiring, no `Layer`s:** Services return `A < Async` or `A < (Async & Abort[E])` and wire via plain constructors (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`). Use helpers in `mpbuilder.shared.Effects` + `kyo-combinators`.
- **Never discard Kyo effects (`-Wvalue-discard`):** Calling `ref.updateAndGet(f)` inside a `Unit < Async` method compiles via value discarding and silently never runs — use `ref.update(f)` or `.unit`.
- **Mixed pure/effect branches:** An `if`/`match` returning `pure` in one branch and `Abort.fail(...)` in another fails to compile in `for`-comprehensions unless ascribed (`: A < Abort[E]`).
- **Persistence:** Repository ports are `private[<ctx>]`. Transactional data is relational (`*Row` + `given SqlNaming = SqlNaming.SnakeCase` + `SqlColumns`/`SharedColumns`, SQL-side `search(*Filter)`); reserve `JSONB` (`Sql.jsonColumn`) for document-shaped config and frozen snapshots. Keep `02-o-memory` and `02-o-db` contract specs green; wire new runtime services once in `AppAssembly` + `ContextAdapters`. New migrations must also be registered in the context's `MigrationSet`.
- **HTTP routes (`kyo-http`):** `.error[T]` requires non-generic concrete case classes (`ConcreteTag`). Split large route builders into helper methods concatenated with `++` to avoid the JVM 64 KB `<init>` limit.
- **IDs, files & design docs:** Facades draw IDs from `IdSequence`. Artwork bytes stream to `BlobStorage` via staged uploads (`beginUpload` → `PUT` parts → `FileUpload`); aggregates store `StoredFile` keys, never URLs. Design documents use mm relative to trim box and pt for fonts (never px), with content-addressed `AssetId` refs.

### Kyo UI & Scala.js
- **Event handlers never await network I/O:** Kyo UI runs all DOM event handlers sequentially on one drain fiber — awaiting I/O freezes every later click. Handlers only set signals; loads observe them via `mpbuilder.ui.kit.task.Loaders` (`latest` / `observe`) under a `Scope`.
- **Cross-platform purity:** Shared `src/main/scala` in `ui/*` never imports `org.scalajs.dom` or `apps.runtime.showcase`; `ui/kit` never imports `modules.*`. Browser glue lives in `ui/browser` and each library's `src/main/scala-js` boot code.
- **i18n (EN & CS Fluent):** Every Fluent key and CSS rule belongs to the lowest UI library that uses it (`KitLabels` for kit; `*Translations` for others; `LocalizedString` for domain entities). Keep EN & CS complete (`ui.e2e.test` enforces parity and single ownership).
- **Kyo UI & Scala.js gotchas:**
  - Base CSS makes `div`/`header`/`section` flex columns — set `flex-direction: row` explicitly. `Style.row` does not override `Style.displayNone`; use `Style.display(Display.flex).row`.
  - `<select>` needs `option.value(v).selected(v == current)(label)` (setting `select.value` alone snaps back).
  - Splatting mixed child lists needs `UI.fragment(list*)`; heterogeneous `signal.render` branches need `: UI`.
  - Scala.js targets ES2015: never use Unicode-property regex (`\p{L}`, `\p{M}`), lookbehinds, or named groups in cross-compiled code (passes JVM tests, crashes in browser).

### Testing
- Tests use `kyo-test` (`class XSpec extends Test[Any]`).
- **No `sleep`-based synchronization:** Await async UI loads with `state.settled` / `configurator.settled` and concurrent backend work with latches/promises.

## Skills & Documentation

- **Skills** (canonical under `.agents/skills/`, symlinked at `.claude/skills/` — read before matching work):
  - [.agents/skills/feature-workflow/SKILL.md](.agents/skills/feature-workflow/SKILL.md) — risk-tiered (S/M/L) feature pipeline: spec-with-defaults confirmation, vertical slices, review loops, selective checks, and `.dev/backlog/` capture.
  - [.agents/skills/code-review/SKILL.md](.agents/skills/code-review/SKILL.md) — dual-axis (white-box + black-box) review checklist across spec, DDD/architecture, Kyo/UI pitfalls, security, and test strength.
  - [.agents/skills/platform-and-adapters/SKILL.md](.agents/skills/platform-and-adapters/SKILL.md) — deciding where backend code belongs (`01-c-core` vs `02-*` vs `platform/*`).
  - [.agents/skills/scala-ddd-style/SKILL.md](.agents/skills/scala-ddd-style/SKILL.md) — Scala 3 / DDD / FP house rules (ADTs, opaque types, illegal states unrepresentable, pure transitions, review checklist).
  - [.agents/skills/kyo-backend-and-persistence/SKILL.md](.agents/skills/kyo-backend-and-persistence/SKILL.md) — Kyo effects, PostgreSQL (`kyo-sql`) persistence, `kyo-http` routes, and contract tests.
  - [.agents/skills/kyo-ui-development/SKILL.md](.agents/skills/kyo-ui-development/SKILL.md) — Kyo UI idioms, `Loaders`, Scala.js ES2015 gotchas, CSS/i18n ownership.
  - [.agents/skills/add-product-or-pricing/SKILL.md](.agents/skills/add-product-or-pricing/SKILL.md) — checklist for adding products, materials, finishes, compatibility rules, or pricing rules.
  - [.agents/skills/verify-and-pr/SKILL.md](.agents/skills/verify-and-pr/SKILL.md) — pre-commit / pre-PR verification workflow (`verifyDeps`, tests, scalafmt, Scala.js linking).
  - [.agents/skills/pr-description-style/SKILL.md](.agents/skills/pr-description-style/SKILL.md) — writing reviewer-first PR titles and descriptions (map & decisions, not diff inventory).
  - [.agents/skills/post-work-docs/SKILL.md](.agents/skills/post-work-docs/SKILL.md) — post-task changelog, troubleshooting, backlog, and doc updates.
- **Evergreen docs index:** **[docs/README.md](docs/README.md)**
  - [docs/architecture/module-layout.md](docs/architecture/module-layout.md) — full module map, dependency graph, `verifyDeps` rules, web bundles.
  - [docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md) — PostgreSQL, kyo-sql, kyo-http, OpenAPI, uploads.
  - [docs/architecture/ui-design-system.md](docs/architecture/ui-design-system.md) — `ui/kit` tokens, themes, icons, loading UX.
  - [docs/guides/style-and-lessons-learned.md](docs/guides/style-and-lessons-learned.md) — preferred engineering style and recurring mistakes distilled from past sessions.
  - [docs/features/README.md](docs/features/README.md) — business & feature specs; module-local READMEs (`modules/{design,artwork,notifications}/README.md`); [HOW_TO_RUN.md](HOW_TO_RUN.md).
- **Volatile dev memory:** **[.dev/README.md](.dev/README.md)** — [.dev/backlog/](.dev/backlog/README.md) (opportunistic tech debt & cleanups — capture here instead of polluting feature PRs), [.dev/troubleshooting/](.dev/troubleshooting/README.md) (indexed build, Kyo, Scala.js, pricing, and Docker issues), `.dev/changelog/`, `.dev/archive/`.
- **Stack alternatives:** `develop` is the Kyo stack. Other stacks live on long-lived branches (`zio`, `cats`, `ox`, `typescript`, `rust`, `go`, `cats-native`, `kyo-native`) with their own `AGENTS.md`; [alternatives/](alternatives/README.md) is maintained on `develop` only.
