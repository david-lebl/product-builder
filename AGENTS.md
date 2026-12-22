# AGENTS.md

Guidance for AI assistants and developers working on the **TypeScript stack** of the print-shop platform (`CLAUDE.md` imports this file). The branch is one of the long-lived stack alternatives described in [alternatives/README.md](alternatives/README.md): same bounded contexts, BFF contracts, layering, URLs, error semantics, EN/CS copy and look as the Scala stacks — native TypeScript inside.

## Development stage: prefer breaking changes

Never deployed to production: change things at the root, update every call site, delete dead code, no compatibility shims. Keep everything typechecking, all tests green, EN & CS complete, layering intact and docs current.

## Stack

| Concern | Choice |
|---|---|
| Runtime / build | Node 24 (runs `.ts` directly by type stripping), pnpm workspaces, TypeScript 7 (native `tsc`, typecheck only), Vite 8, Vitest 5, Biome 2 |
| Domain | plain TypeScript: `Result<A, E>` + `async`/`await`, branded types, `_tag` unions, immutable data. No effect library |
| Schemas | Zod 4: one definition gives the type, the wire/JSONB decoder and the OpenAPI schema |
| Decimals | `decimal.js-light` configured like `MathContext.DECIMAL128` (`@mpb/shared` `dec`, `Money`) |
| HTTP | Fastify 5; one endpoint contract (`@mpb/api-kernel`) drives routes, typed client and OpenAPI |
| Database | PostgreSQL 17 via postgres.js tagged templates, plain SQL migrations |
| UI | SolidJS 1.9 (fine-grained signals), plain CSS strings, Fluent (`@fluent/bundle`) |
| Tests | Vitest; Testcontainers (Docker, or `TEST_DATABASE_URL`) for PostgreSQL; jsdom for UI |

## Commands

```bash
pnpm install
pnpm verify-deps            # layering rules + undeclared imports (CI runs it first)
pnpm typecheck              # both projects: isomorphic/browser code (no Node types) and Node code + tests
pnpm test                   # everything (Docker needed for *-db and apps/server suites)
pnpm vitest run modules/pricing          # one folder; --project node | ui
pnpm lint && pnpm format
pnpm dev:server             # in-memory API at :8080 (Swagger UI /docs)
pnpm dev:web                # Vite dev server for the web bundles
pnpm build:web [demo|prod]  # static sites → out/site, out/site-prod
pnpm build:server           # single-file production server → out/server
```

## Layout

Same four layers as the Scala stacks; every folder with a `package.json` is a workspace package `@mpb/<name>`, sources in `src/`, tests in `test/`. `scripts/verify-deps.ts` enforces the rules.

| Folder | Role | May depend on |
|---|---|---|
| `platform/{config,db,blob,mail}` | Node infrastructure | `modules/shared`, `platform/*` |
| `modules/shared` | primitives: `Result`, `Money`, ids, measurements, `EventBus`, `BlobStorage` port | nothing |
| `modules/<ctx>/01-c-core` (`@mpb/<ctx>-core`) | domain model, service, ports (`./ports` export) | `modules/shared` only |
| `modules/<ctx>/02-o-memory`, `02-o-db`, … | adapters | own context, `shared`, `platform/*` |
| `modules/{storefront,backoffice}/01-c-api` → `01-c-core` / `01-i-http-api` → `02-i-http` | BFF contract, implementation, HTTP contract, routes | see `verify-deps` |
| `ui/*` | Solid libraries, no entrypoints; `ui/kit` is domain-free | `ui/*`, cores, BFF `01-c-api` |
| `apps/runtime/*` | seed, demo data, wiring (`assembleApp`), in-memory showcase | anything |
| `apps/server/{core,prod,dev}`, `apps/web/*` | composition roots — the only place that picks adapters | prod never sees showcase/demo-data |
| `fixtures` (`@mpb/golden`) | golden values & HTTP exchanges recorded from the Scala stack (tests only) | |

## Domain conventions

- **Types come from Zod schemas** with the same name: `export const Finish = z.object({…}); export type Finish = z.infer<typeof Finish>`. Branded types from `@mpb/shared` (`idType`, `stringType`, `intType`, `decimalType`) ARE schemas with `.of(raw)` (validating → `Result`) and `.unsafe(raw)` (trusted / fixtures). Internal types never crossing a boundary (repositories, commands inside a service) are plain `type`s.
- **Companion functions, not classes:** operations on a type live on its companion — `export const Finish = Object.assign(schema, { sides: (f: Finish) => … })` — or as plain functions. Values are plain JSON-able objects: `JSON.stringify` IS the encoder (decimals print as strings, `undefined` fields vanish). Never put `Map`, `Set`, `Date`, class instances or `null` in a domain value. Never mutate one; spread instead.
- **Sum types:** string enums (`z.enum`) when no case has data; otherwise `tagged(variant('Case', {…}), …)` → `{ _tag: 'Case', … }`, handled by exhaustive `switch (x._tag)` with `default: return absurd(x)`. `Case<U, 'Tag'>` picks a member.
- **Optional = absent:** Scala `Option` ↔ `field?: T` (`.optional()`). Lists `list(X)` (missing decodes to `[]`), maps `dict(V)` / `enumDict(K, V)` as plain objects, sets as arrays without duplicates. A Scala default value ↔ `.default(…)`.
- **Failures:** expected → `Result<A, E>` / `AsyncResult<A, E>` with a `_tag` union error (`if (!r.ok) return r`); defects (bugs, database down) → throw. Wrapper cases hold the inner error in `error` / `reason` / `cause` exactly as the golden files name it. Error texts: `XError.message(e)`, identical to the Scala texts.
- **Decimals:** never `number` for money, percentages, mm, areas, weights. `Money.add/sub/mul/div/rounded`, `d.plus(…)`; comparison `a.eq(b)`, `a.gt(b)` — `===` on decimals is a bug (use `deepEqual` for structures). Counts, pages, gsm, bytes are `number`.
- **Time:** `Instant` (ISO string, ms) and `LocalDate`; now = `Instant.now()`. Tests control it with `vi.useFakeTimers({ toFake: ['Date'], now })`.
- **Services** are factories returning a `type XService = {…}` of async methods: `createPricingService(deps)`. Repository ports live in `src/ports.ts` (package export `./ports`), used only by the context's own adapters. Repository methods return plain `Promise`s; there is no typed error for "database down".
- **Isomorphic code** (`modules/**` cores, memory adapters, `apps/runtime`, `ui`) uses no Node API: `crypto.randomUUID()`, `crypto.subtle`, `TextEncoder`.
- **Persistence:** relational tables via `sql\`…\`` with explicit row → domain decoding (`jsonb` columns through the Zod schema); multi-statement writes inside `db.tx`; search filters evaluated in SQL. Every repository change keeps the in-memory / PostgreSQL contract spec green (one spec run against both adapters).
- **HTTP:** add an endpoint to `StorefrontApi` / `BackofficeApi` (`01-i-http-api`); the handler, client and OpenAPI follow by type.

## UI conventions (SolidJS)

- State classes hold `Ref`s from `@mpb/ui-kit`: `const open = ref(false)` → `open()` (tracked read), `open.set(true)`, `open.update(f)`, `open.peek()`. Writing an equal value (deep) notifies nobody. Derived values are plain functions `() => …` or `derived(() => …)` (memo).
- Handlers call `run(() => state.save())` for async work: tracked by `idle()`, failures logged. Loads that depend on state go through `Loaders.latest(key, (value, signal) => …)`, which aborts/ignores superseded loads; tests await `loaders.settled()`.
- Components are functions with props; never destructure props; `<Show>`, `<For>`, `<Switch>` for structure. Styles: CSS strings in `*Theme.ts` + `style={{ … }}`; the kit's base CSS makes `div`/`header`/`section` flex **columns** — set `'flex-direction': 'row'` explicitly.
- Copy lives in `src/i18n/{en,cs}.ftl.ts` per library; a key belongs to the lowest library using it; `i18n.t('key', { arg })`. Missing keys render `‹key›` and fail tests.
- UI libraries talk only to the facade types (`StorefrontFacade`, `BackofficeFacade`); the app decides whether that is the in-memory showcase or the HTTP client.

## Style

Files kebab-case, one concept each, re-exported from `src/index.ts`; relative imports with the `.ts`/`.tsx` extension; no enums/namespaces/parameter properties (erasable syntax only). Comments explain *why*, briefly. Tests: `test/*.test.ts(x)` with `describe`/`it`.
