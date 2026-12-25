---
name: platform-and-adapters
description: >
  Architecture guide for placing backend code in the modular monolith:
  modules/<context>/01-c-core (pure domain & ports), modules/<context>/02-*
  (thin domain adapters), and platform (shared Node infrastructure wrapping
  external libraries). Use when adding a new outbound integration, channel
  adapter, persistence layer, or platform client.
---

# Backend Layering: `01-c-core` vs `02-*` Adapters vs `platform`

Keep domain logic, domain-to-infrastructure translation, and third-party SDK wrappers in three distinct layers so bounded contexts stay isomorphic (browser and Node), testable, and decoupled from vendor libraries. `pnpm verify-deps` enforces the dependency rules; full layout in `docs/architecture/module-layout.md`.

## 1. `modules/<context>/01-c-core` — Pure Domain & Ports

- **Dependencies:** `@mpb/shared` and `zod` only (no other core, no SDKs, no Node API).
- **Owns:**
  - Domain models (Zod schemas with companions), invariants and state machines (e.g. outbox retry policy, order intake lifecycle).
  - The public service type and its factory (`OrderService`, `createOrderService(deps)`) and public outbound ports (e.g. `NotificationRenderer`, `NotificationSender`, `PdfRenderer`), exported from `src/index.ts`.
  - Repository ports in `src/ports.ts` (package export `./ports`), used only by the context's own adapters and the composition roots.
  - Trivial fallbacks that need no external library (e.g. `NotificationSender.logging`).
- **Never contains:** message copy or markup, provider SDKs, SQL, environment variables, filesystem or network I/O.

## 2. `modules/<context>/02-*` — Thin Domain Adapters

Adapters live inside their owning context and translate between its domain types and a platform API (or another context's public API):

| Package | Role | Example |
|---|---|---|
| `02-o-db` | PostgreSQL repositories over `@mpb/platform-db` + `migrations/V*.sql` | `modules/ordering/02-o-db` |
| `02-o-memory` | Isomorphic in-memory repositories + `createMemory…Service(s)`; seed data as plain parameters; the reference adapter of the `02-o-db` contract test | `modules/ordering/02-o-memory` |
| `02-o-templates` | Copy, localization and markup implementing `NotificationRenderer` | `modules/notifications/02-o-templates` |
| `02-o-<channel>` | Thin delivery adapter onto a `platform/*` client | `modules/notifications/02-o-email` (→ `MailClient` of `@mpb/platform-mail`) |
| `02-i-events` | Inbound event ACL: other contexts' events → commands on this context | `modules/notifications/02-i-events` |
| `02-i-http` | HTTP handlers of a BFF's `01-i-http-api` contract, calling its facade | `modules/storefront/02-i-http` |

**Key rule for `02-o-<channel>`:** do not add a vendor SDK (`nodemailer`, a Twilio SDK) to the adapter's `package.json`. Depend on the matching `platform/<area>` package, program against its client type (e.g. `MailClient`), and map its error (`MailError`) to the port's error (`DeliveryError`). The adapter stays tiny and is tested with an in-memory fake client.

## 3. `platform/*` — Shared Node Infrastructure

- **Dependencies:** `@mpb/shared`, other `platform/*`, plus that package's own library (postgres.js, `nodemailer`, `@google-cloud/storage`). Each package pulls only its own SDK.
- **Owns** reusable, domain-agnostic wrappers:
  - `platform/config` — `EnvReader` combinators (`required`, `optional`, `withDefault`, `csv`, `oneOf`, `branch`, `struct`, `readEnv`) over Zod types.
  - `platform/db` — `Database` (`run`, `tx`, `attempt`), `DbConfig`, `DbError`, `migrationSet`, `postgresIdSequence`; `./testing`: `testDatabase`.
  - `platform/blob` — `createLocalFileBlobStorage`, `openGcsBlobStorage` / `GcsBlobConfig`.
  - `platform/mail` — `MailClient`, `MailMessage`, `MailError`, `createSmtpClient` / `SmtpConfig`, `createFileDropMailClient`, `createFilteredMailClient`.
  - Future clients (e.g. `platform/sms`) follow the same pattern.
- **Conventions for every platform client:**
  1. **Typed failures:** expected failures are an `AsyncResult<A, PlatformError>` with a small domain-agnostic error (e.g. `MailError` `{ message, permanent }` separating permanent rejections from transient ones). The database is the exception: SQL errors throw; `db.attempt` types unique violations.
  2. **Plain typed `*Config`** with a `show` that hides secrets. Configs know nothing about environment variables: the mapping lives in ONE place, `ConfigReaders` (`apps/server/prod/src/config-readers.ts`; dev-only settings in `apps/server/dev/src/dev-config.ts`).
  3. **Local-dev implementation** where useful (e.g. the file-drop mail client next to SMTP).
  4. **Tests in the package itself** for protocol handling and error classification (fake SMTP server, fake GCS, temp directory); environment parsing is tested in `apps/server/prod/test/config-readers.test.ts`.

## Decision Checklist

1. **Pure business state, rules, or a port?** → `modules/<context>/01-c-core`.
2. **Wraps a third-party library, protocol or external service (DB, SMTP, S3, SMS gateway)?** → `platform/<area>`.
3. **Translates between a context's domain types and a platform API, event bus, HTTP or message template?** → `modules/<context>/02-*`.
4. **A new HTTP operation?** → facade type in `01-c-api`, implementation in the BFF's `01-c-core`, endpoint in `01-i-http-api`; handler (`02-i-http`) and client (`ui/http-client`) follow by type.
5. **Wires contexts together (event handlers, cross-context bridges)?** → `apps/runtime/wiring` (`assembleApp`, once for every runtime). A context's constructor for one adapter family goes behind `ContextAdapters` (`createMemoryAdapters` in `apps/runtime/showcase`, `createPostgresAdapters` in `apps/server/prod`).
6. **Picks adapters and configuration for deployment?** → `apps/server/prod`.
7. **Demo/bootstrap data?** → `apps/runtime/seed` (bootstrap, production included) or `apps/runtime/demo-data` (demo runtimes only).
