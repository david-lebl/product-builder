---
name: platform-and-adapters
description: >
  Architecture guide for placing backend code in the modular monolith:
  modules/<context>/01-c-core (pure domain & ports), modules/<context>/02-*
  (thin domain adapters), and platform (shared JVM infrastructure
  wrapping external libraries into ZIO APIs). Use when adding a new outbound
  integration, channel adapter, persistence layer, or platform client.
---

# Backend Layering: `01-c-core` vs `02-*` Adapters vs `platform`

Keep domain logic, domain-to-infrastructure translation, and third-party SDK wrappers in three distinct layers so bounded contexts stay cross-compiled, testable, and decoupled from vendor libraries.

## 1. `modules/<context>/01-c-core` — Pure Domain & Ports

- **Dependencies:** `modules.shared` only (zero cross-core dependencies, zero third-party SDKs). Cross-compiles to JVM and Scala.js.
- **Owns:**
  - Domain models, aggregates, value objects, invariants, and state machines (e.g. outbox retry policy, order intake lifecycle).
  - Inbound ports (module public API traits, e.g. `NotificationService`, `OrderService`) and outbound ports (e.g. `NotificationRenderer`, `NotificationSender`, `private[context]` repository traits).
  - Trivial dev/in-memory fallbacks that require no external libraries (e.g. `NotificationSender.logging`).
- **Never contains:**
  - Message copy, localized templates, HTML/SMS/WhatsApp markup, or formatting.
  - Third-party provider SDKs (Jakarta Mail, AWS/GCS SDKs, Twilio, WhatsApp Business API, HTTP clients, SQL drivers).
  - Environment variable parsing or filesystem/network I/O.

## 2. `modules/<context>/02-*` — Thin Domain Adapters

Adapters live inside their owning bounded context and implement or drive its ports. Each adapter stays focused on one concern and translates between domain types and a platform API (or another context's public API):

| Module pattern | Role | Example |
|---|---|---|
| `02-o-db` | PostgreSQL repository adapter over `platform.db` (`Database`, `SqlColumns`, `Migrations`) | `modules/ordering/02-o-db` |
| `02-o-memory` | Cross-compiled in-memory (`AtomicRef`) repositories + `<Ctx>Memory.service(...)`; depends ONLY on its own core, seed data as plain parameters; the reference adapter of the `02-o-db` contract spec | `modules/ordering/02-o-memory` |
| `02-o-templates` | Outbound copy, localization, and markup rendering implementing `NotificationRenderer` | `modules/notifications/02-o-templates` |
| `02-o-<channel>` | Thin delivery adapter translating domain outbound types onto a `platform/*` client | `modules/notifications/02-o-email` (`EmailNotificationSender` → `platform.mail`'s `MailClient`) |
| `02-i-events` | Inbound event ACL translating events from other contexts into commands on this context's inbound port | `modules/notifications/02-i-events` |
| `02-i-http` | Inbound HTTP routes binding `01-i-http-api` DTOs to a BFF facade | `modules/storefront/02-i-http` |

**Key rule for `02-o-<channel>`:** Do **not** pull vendor SDKs (e.g. `angus-mail`, Twilio SDK) directly into `02-o-<channel>`'s `mvnDeps`. Depend on the matching `platform.<area>` submodule (e.g. `build.platform.mail`) and program against its ZIO client trait (e.g. `MailClient`), mapping platform errors (`MailError`) to domain port errors (`DeliveryError`). That keeps `02-o-<channel>` tiny, trivially unit-testable with an in-memory fake client, and insulated from SDK changes.

## 3. `platform/*` — Shared JVM Infrastructure Submodules

- **Dependencies:** `modules.shared.jvm` (when needed) plus that submodule's JVM-only infrastructure library (Magnum + HikariCP + PostgreSQL JDBC, `angus-mail`, `google-cloud-storage`, `pdfbox`, future SMS/WhatsApp SDKs). Each submodule pulls only its own SDK.
- **Owns:** Reusable, domain-agnostic ZIO wrappers around external systems:
  - `platform/config` (`mpbuilder.platform.config`) — Composable env-var reader (`EnvReader`, `EnvParser` over ZIO `Config` primitives).
  - `platform/db` (`mpbuilder.platform.db`) — PostgreSQL pool (`Database`, `DbConfig`, `DbError`), schema migrations (`Migrations`), `PostgresIdSequence`, `SqlColumns`, `SqlWhere`, `PostgresTestSupport`.
  - `platform/blob` (`mpbuilder.platform.blob`) — Filesystem / object storage (`LocalFileBlobStorage`, `GcsBlobStorage` / `GcsBlobConfig`).
  - `platform/mail` (`mpbuilder.platform.mail`) — E-mail transport (`MailClient`, `MailMessage`, `Mailbox`, `MailError`, `SmtpClient`, `SmtpConfig`, `FileDropMailClient`, `FilteredMailClient`).
  - `platform/pdf` (`mpbuilder.platform.pdf`) — Manufacturing PDF engine primitives (`PdfBoxPrimitives`, `ChromiumProcessPrinter`, `GhostscriptProcessConverter`, `PdfRendererConfig`).
  - Future shared clients (e.g. `platform/sms`, `platform/whatsapp`) follow the same pattern.
- **Conventions for every platform client:**
  1. **Clean ZIO API:** Trait methods return `IO[PlatformError, A]` (or `UIO[A]` when infallible by contract, like `Database.run`), never raw Java exceptions or `Future`s; blocking Java calls go through `ZIO.attemptBlocking`.
  2. **Typed errors:** Classify transport failures into a small domain-agnostic error type (e.g. `MailError(message, permanent)` distinguishing 5xx permanent rejections from 4xx/network/auth transient failures, or `DbError`).
  3. **Plain typed `*Config`:** Provide a case class with defaults and a redacted `toString` for secrets. Platform and adapter configs know nothing about environment variables: the env-var → config mapping lives in ONE place, `mpbuilder.app.ConfigReaders` (`apps/server/prod`), built with `mpbuilder.platform.config.EnvReader` (typed via the `EnvParser` typeclass over ZIO `Config` primitives, error-accumulating `EnvReader.product[Config]`). Read credentials (`*_PASSWORD`, `*_TOKEN`, `*_KEY`, `*_USER`) from the environment only so secrets never appear in CLI flags or process lists.
  4. **Local-dev implementation:** Where useful, provide a zero-external-dependency local implementation alongside the production one (e.g. `FileDropMailClient` alongside `SmtpClient`).
  5. **Tests in `platform`:** Verify protocol handling, and error classification directly in `platform` (env parsing is tested in `apps/server/prod`'s `ConfigReadersSpec`) (e.g. fake local socket server for SMTP, temp directory for file-drop).

## Decision Checklist

When adding new code, ask:

1. **Is it pure business state, rules, or a port interface?** → `modules/<context>/01-c-core`.
2. **Does it wrap a third-party library, protocol, or external service (DB, SMTP, S3, SMS gateway)?** → `platform/<area>`.
3. **Does it translate between a bounded context's domain types and a platform API, event bus, HTTP wire format, or message template?** → `modules/<context>/02-*`.
4. **Does it wire contexts together (event handlers, cross-context bridges, BFF facades)?** → `apps/runtime/wiring` (`AppAssembly`, once for every runtime). A per-context constructor for one adapter family goes behind `ContextAdapters` (`MemoryAdapters` in `apps/runtime/showcase`, `PostgresAdapters` in `apps/server/prod`).
5. **Does it pick adapters, configs, and runtimes for deployment?** → `apps/server/prod` (composition root; `ConfigReaders`, `PostgresRuntime`).
6. **Is it demo/bootstrap data?** → `apps/runtime/seed` (bootstrap, production included) or `apps/runtime/demo-data` (demo runtimes only).
