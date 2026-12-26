# AGENTS.md

Guidance for AI assistants (Claude, Codex, Copilot, Cursor, …) and contributors on the **`cats`** branch (cats-effect 3 + Typelevel + Laminar). (`CLAUDE.md` imports this file via `@AGENTS.md`.)

## Development Stage: Prefer Breaking Changes

This platform is under active development and **has never been deployed to production** (no external API consumers, no production databases, no persisted user data; GitHub Pages is an in-memory demo). Optimize for the cleanest design, not compatibility:

- **Change at the root.** Rename, reshape, or delete types, fields, facade/port methods, HTTP routes, and DTOs directly, updating all call sites in the same change. No deprecated aliases, shims, adapters, feature flags, `Option` fields kept "for old data", or parallel `v2` APIs.
- **Prefer a generic rewrite over a special case** and **delete dead code** you make obsolete.
- **Migrations & document formats:** SQL migrations may be edited, squashed or renumbered instead of stacking corrective `V<n>` files (reset local DBs with `docker compose down -v`; test DBs are recreated per run). `DesignDocument` changes do not need decode migrations for old formats unless trivial. (Strict append-only migrations and format bumps apply only once deployed to production.)
- **Still required:** everything compiles, all tests stay green, EN & CS translations stay complete, bounded-context boundaries hold (`./mill verifyDeps`), and affected docs are updated. Call out notable breaking changes in PR descriptions / changelogs.

## Prerequisites & Stack

- **JDK 25** — **handled automatically** by `//| mill-jvm-version: temurin:25.0.1` in `build.mill`. Just run `./mill …`; do not switch JDKs, run `sdk use`, or export `JAVA_HOME`, and never revert it to `system`.
- **Scala 3.9.0**, **Scala.js 1.23.0**, **Mill 1.1.3**
- **Backend (Typelevel stack):** cats-effect 3 `IO` + `EitherT[IO, E, A]`, cats, fs2 (byte streams), `jsoniter-scala` (JSON: wire, JSONB, browser), Doobie + HikariCP over PostgreSQL JDBC (PostgreSQL 17), Tapir endpoints interpreted by http4s Ember (server, OpenAPI/Swagger UI, JVM client) and sttp4 (`FetchCatsBackend` in browser), ciris (`EnvReader`), log4cats, munit + cats-effect-testkit (`mpbuilder.testkit.CESpec`), Testcontainers. Zero Kyo or ZIO anywhere.
- **UI (Laminar 17.2.1 + cats-effect on Scala.js):** Airstream signals + `scalajs-dom`, workflows on cats-effect `IO` / `EitherT` directly (`Run.handle`, `Loaders` as `Resource`), pure-Scala Fluent i18n (`AppI18n`), plain CSS themes, munit `CESpec` on Node + `jsdom`.
- **Node.js 22+ and `npm ci`** at repo root is required to run Scala.js UI test suites (`ui.*.test`).
- **Docker or Podman** must be running for `02-o-db`, `platform.db`, and `apps.server.*` tests (Testcontainers; colima socket auto-detected), or set `TEST_DATABASE_URL` to a PostgreSQL instance whose role has `CREATEDB`.

## Build, Test & Run Commands

```bash
# Core checks
./mill verifyDeps                        # module-graph layering rules (fast, no compilation; CI runs first)
./scripts/check-ui-kit-use.sh            # forbids hand-written kit classes or bare form inputs outside ui/kit (CI runs after verifyDeps)
./mill __.compile                        # compile everything (JVM + Scala.js)
./mill __.test                           # run all tests (backend JVM + Scala.js Laminar UI on jsdom; npm ci first)
./mill mill.scalalib.scalafmt/checkFormatAll   # formatting check (.scalafmt.conf); reformatAll to fix

# Targeted test suites
./mill apps.runtime.showcase.jvm.test    # full-graph StorefrontFacade / BackofficeFacade specs
./mill ui.kit.test                       # also: ui.storefront, ui.calculator, ui.backoffice, ui.studio (.test)
./mill ui.e2e.test                       # storefront → backoffice flows + EN/CS Fluent bundle parity
./mill ui.http-client.jvm.test
./mill 'modules.pricing.01-c-core.jvm.test'
./mill 'modules.ordering.02-o-db.test'   # in-memory vs Postgres persistence contract tests
./mill apps.server.prod.test             # live HTTP E2E (also apps.server.dev.test)

# Scala.js bundles (out/apps/web/<module>/{fastLinkJS,fullLinkJS}.dest/main.js)
# Mill 1.x runs only the first task in `./mill a b` — use wildcards for fastLinkJS,
# and link ONE bundle per ./mill invocation for fullLinkJS (OOM guard).
./mill 'apps.web._.fastLinkJS'           # all 7 bundles: demo, demo-calculator, storefront, backoffice, calculator, studio, kit-catalog
./mill apps.web.kit-catalog.fastLinkJS && ./scripts/kit-browser-check.scala  # UI kit catalog + browser check (chrome/firefox)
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
| `platform/` | JVM infrastructure (`config`, `db`, `blob`, `mail`, `pdf`) wrapping SDKs into `IO` / `Resource` APIs + plain `*Config` | `modules/shared`, other `platform/*` |
| `modules/` | Bounded contexts (`01-c-core` + `02-*` adapters), shared kernels (`shared`, `api-kernel`, `json`, `testkit`), and Storefront / Backoffice BFFs (`01-c-api` · `01-c-core` · `01-i-http-api` · `02-i-http`) | Context core: `modules/shared` only; adapter: own core, `shared`, `json`, `platform/*` (+ explicit `crossContextAdapterDeps` in `build.mill`); BFF `01-c-api`: context cores |
| `ui/` | Laminar + cats-effect UI libraries (`kit`, `ports`, `browser`, `shared`, `configurator`, `storefront`, `calculator`, `backoffice`, `studio`, `http-client`, `e2e`) — no entrypoints, no adapter choice | `ui/*`, BFF `01-c-api`, domain cores (`ui/kit`: nothing in `modules/`; only `ui/http-client` sees `01-i-http-api`). Never BFF `01-c-core`, `02-o-*`, `02-i-http`, or `apps/` |
| `apps/` | Composition roots — the ONLY layer that picks adapters: `runtime/` (`AppAssembly`, `seed`, `demo-data`, `showcase`), `server/` (`core`, `prod`, `dev`), `web/` (one bundle per app × mode) | Production web bundles never `apps/runtime/*`; demo web bundles never `ui/http-client`; `apps/server/prod` never `showcase`/`demo-data`. Only `apps/` may depend on BFF `01-c-core` |

`./mill verifyDeps` (defined at the bottom of `build.mill`) enforces every rule above on main modules. Full module tree, dependency diagram, and web bundle table: **[docs/architecture/module-layout.md](docs/architecture/module-layout.md)**.

## Conventions, Preferred Style & Common Pitfalls

### Domain & Typelevel Backend
- **Context isolation:** Every `modules/<ctx>/01-c-core` depends only on `modules/shared` and cross-compiles to JVM + JS.
- **Opaque types & Money:** Validate IDs and value objects via cats `ValidatedNec` / `Validation[E, A]` (`.unsafe` only in tests/fixtures). `Money` wraps `BigDecimal` (`HALF_UP`) — never use `Double` for money.
- **Plain wiring & `Resource`:** Services return `IO[A]` or `EitherT[IO, E, A]` and wire via plain constructors (`*Live.make`, `<Ctx>Memory.service`, `<Ctx>Db.service`, `AppAssembly.assemble`). Use `IO.realTime` (not JVM-only `IO.realTimeInstant`) in cross-compiled code.
- **Never block a compute worker:** In cats-effect 3.6+, blocking inside plain `IO { … }` starves sockets registered on that worker's fs2-io poller and hangs servers/tests. Always wrap blocking calls (`Files.*`, process probes, JDBC/test HTTP clients) in `IO.blocking`.
- **Never nest or discard effects:** `.map(x => io)` produces `IO[IO[…]]` whose inner effect silently never runs — use `flatMap` (`-Wvalue-discard` is an error in backend & UI modules). `Ref.modify` returns `(newState, result)` (do not swap the tuple!). Mixed pure/effect branches need `IO.pure` / `IO.unit`.
- **JSON (`jsoniter-scala`) & Tapir `Schema`:** Import `JsonSupport.{*, given}` and give every enum, sealed trait, and opaque type its own `given` (prevents dealiasing opaque types past smart constructors). **Never derive a recursive `lazy given Schema[T] = Schema.derived`** in Tapir — Scala 3 deadlocks on first use; use a named `Schema.anyObject` for recursive types.
- **http4s Ember gotchas:** Use `withEntity(bytes)` (not `withBodyStream`) for known-size uploads so `Content-Length` is sent. On early refusal (`413`/`422`), drain unread request bytes via `ApiServer.consumingBody` so Ember does not reset the connection. Re-price checkout/quick-order items server-side; never trust client prices.
- **Persistence (Doobie):** Repository ports are `private[<ctx>]`. Transactional data is relational (`*Row` by column position with `doobie.generic.auto`, `SqlColumns`/`SharedColumns` `Meta` givens, SQL-side `search(*Filter)`); reserve JSONB (`SqlColumns.json[A]`) for config documents and frozen snapshots. Keep `02-o-memory` and `02-o-db` contract specs green; register new migrations in `MigrationSet`.
- **IDs, files & design docs:** Draw IDs from `IdSequence`. Stream artwork via staged uploads into `BlobStorage`; store `StoredFile` keys, never URLs. Design documents use mm relative to trim box and pt for fonts (never px), with `AssetId` refs.

### Laminar + cats-effect UI & Scala.js
- **Event handlers never await network I/O:** Handlers use `onClick.run(…)` / `runWith` (`Run.handle` executes the synchronous prefix via `syncStep` inside the DOM event and forks async work; nested `IO[IO[…]]` is rejected at compile time). Background loads observe state via `mpbuilder.ui.kit.task.Loaders` (`Resource`).
- **Laminar gotchas:** Build reactive regions with `signal.render` / `onMountInsert` (never reuse a bare `child <--` modifier across remounts — it renders empty). Import `scala.concurrent.duration.DurationInt`, **never** `scala.concurrent.duration.*` (its `span` shadows Laminar's `span`). Guard `Subscription.kill()` with `!sub.isKilled`. Base CSS makes `div`/`header`/`section` flex columns (set `flex-direction: row` explicitly).
- **UI kit & forms:** Use `ui/kit` components for buttons (`Button`, `IconButton`, `ButtonGroup`), form fields (`form`: `FormField`/`Rule`/`Form`, `TextField`, `PasswordField`, `SearchField`, `TextArea`, `NumberField` + `NumberBinding`, `SelectField`, `DateField`, `DateRangeField`, `FileDrop`, `FormLayout`, `ErrorSummary`, `Tooltip`), choices (`Checkbox`, `Switch`, `CheckboxGroup`, `RadioGroup`, `FilterPills`, `ComboBox`, `MultiSelect`), overlays & feedback (`Dialog`, `ConfirmDialog`, `Drawer`, `Popover`, `Menu` on `Overlay`; `Alert`, `ToastState` + `ToastStack`, `ProgressBar`, `Meter`, `Spinner`, `Skeleton`), and layout & data (`Card`, `Tabs`, `Accordion`, `Stepper`, `Breadcrumbs`, `Facts`, `Kpi`, `EmptyState`, `Badge`, `CountBadge`, `Avatar`, `DataTable`, `Pagination`, `SplitLayout`; semantic colours via `Tone`). Never write kit CSS classes (`mp-btn`, `mp-input`, `mp-card`, `mp-badge`, …) or bare checkboxes, radios, date or file inputs outside `ui/kit` (`./scripts/check-ui-kit-use.sh` fails in CI; if an option is missing, add it to the kit). Create `FormField` in form state (never inside `signal.render`) and keep fields outside regions that depend on their value: render on *which* thing is edited, never on what is typed. See [docs/architecture/ui-component-catalog.md](docs/architecture/ui-component-catalog.md).
- **UI purity & i18n:** `ui/kit` never imports `modules.*`; no `ui/*` main module depends on `apps.runtime.showcase`. Direct `org.scalajs.dom` access lives in `ui/browser`, `*Boot`, and `mpbuilder.editor.browser`. Keep EN & CS Fluent translations complete in the lowest owning UI library (`ui.e2e.test` enforces parity and single ownership).
- **Scala.js ES2015:** Never use Unicode-property regex (`\p{L}`, `\p{M}`), lookbehinds, or named groups in cross-compiled code.

### Testing
- Tests extend `mpbuilder.testkit.CESpec` (munit + cats-effect-testkit); manage `Resource` lifetimes with `.scoped`.
- **No `sleep`-based synchronization:** Await UI loads with `state.settled` / `configurator.settled` and concurrent backend work with latches/deferreds.

## Skills & Documentation

- **Skills** (canonical under `.agents/skills/`, symlinked at `.claude/skills/` — read before matching work):
  - [.agents/skills/feature-workflow/SKILL.md](.agents/skills/feature-workflow/SKILL.md) — risk-tiered (S/M/L) feature pipeline: spec-with-defaults confirmation, vertical slices, review loops, selective checks, and `.dev/backlog/` capture.
  - [.agents/skills/code-review/SKILL.md](.agents/skills/code-review/SKILL.md) — dual-axis (white-box + black-box) review checklist across spec, DDD/architecture, cats-effect/Laminar pitfalls, security, and test strength.
  - [.agents/skills/platform-and-adapters/SKILL.md](.agents/skills/platform-and-adapters/SKILL.md) — deciding where backend code belongs (`01-c-core` vs `02-*` vs `platform/*`).
  - [.agents/skills/scala-ddd-style/SKILL.md](.agents/skills/scala-ddd-style/SKILL.md) — Scala 3 / DDD / FP house rules (ADTs, opaque types, illegal states unrepresentable, pure transitions, review checklist).
  - [.agents/skills/cats-backend-and-persistence/SKILL.md](.agents/skills/cats-backend-and-persistence/SKILL.md) — cats-effect `IO`/`EitherT`, `IO.blocking`, jsoniter-scala, Tapir/http4s Ember, Doobie persistence, and contract tests.
  - [.agents/skills/laminar-cats-ui-development/SKILL.md](.agents/skills/laminar-cats-ui-development/SKILL.md) — Laminar + cats-effect idioms, `Run.handle`/`Loaders`, `CESpec` on jsdom, Scala.js gotchas, CSS/i18n ownership.
  - [.agents/skills/add-product-or-pricing/SKILL.md](.agents/skills/add-product-or-pricing/SKILL.md) — checklist for adding products, materials, finishes, compatibility rules, or pricing rules.
  - [.agents/skills/verify-and-pr/SKILL.md](.agents/skills/verify-and-pr/SKILL.md) — pre-commit / pre-PR verification workflow (`verifyDeps`, tests, scalafmt, Scala.js linking).
  - [.agents/skills/pr-description-style/SKILL.md](.agents/skills/pr-description-style/SKILL.md) — writing reviewer-first PR titles and descriptions (map & decisions, not diff inventory).
  - [.agents/skills/post-work-docs/SKILL.md](.agents/skills/post-work-docs/SKILL.md) — post-task changelog, troubleshooting, backlog, and doc updates.
- **Evergreen docs index:** **[docs/README.md](docs/README.md)**
  - [docs/architecture/module-layout.md](docs/architecture/module-layout.md) — full module map, dependency graph, `verifyDeps` rules, web bundles.
  - [docs/architecture/persistence-and-http-api.md](docs/architecture/persistence-and-http-api.md) — PostgreSQL/Doobie, Tapir/http4s, OpenAPI, uploads.
  - [docs/architecture/ui-design-system.md](docs/architecture/ui-design-system.md) — `ui/kit` tokens, themes, icons, loading UX.
  - [docs/architecture/ui-component-catalog.md](docs/architecture/ui-component-catalog.md) — `ui/kit` reusable component catalog, form/validation API, and waves.
  - [docs/guides/style-and-lessons-learned.md](docs/guides/style-and-lessons-learned.md) — preferred engineering style and recurring mistakes distilled from past sessions.
  - [docs/features/README.md](docs/features/README.md) — business & feature specs; module-local READMEs (`modules/{design,artwork,notifications}/README.md`); [HOW_TO_RUN.md](HOW_TO_RUN.md).
- **Volatile dev memory:** **[.dev/README.md](.dev/README.md)** — [.dev/backlog/](.dev/backlog/README.md) (opportunistic tech debt & cleanups — capture here instead of polluting feature PRs), [.dev/troubleshooting/](.dev/troubleshooting/README.md) (indexed build, cats-effect, Tapir/http4s, Laminar, Scala.js, pricing, and Docker issues), `.dev/changelog/`, `.dev/archive/`.
- **Stack alternatives:** This branch is `cats` (cats-effect + Laminar). Other stacks live on `develop` (Kyo), `zio` (ZIO + Laminar), `ox`, `typescript`, `rust`, `cats-native`, `kyo-native`; `alternatives/` is maintained on `develop` only.
