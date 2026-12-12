# `modules/notifications` — Customer Notifications Outbox & Delivery

Channel-agnostic bounded context for transactional customer notifications (order lifecycle, payment confirmation, artwork review feedback, and passwordless OTP delivery).

For the complete business event catalog (which order/artwork transitions send messages, which are deliberately silent, and guest/account order links), see [docs/features/customer-notifications.md](../../docs/features/customer-notifications.md).

---

## Module Boundaries

Notifications follow the 3-layer separation documented in `.claude/skills/platform-and-adapters/SKILL.md`: pure domain & ports in `01-c-core`, thin domain adapters in `02-*`, and vendor/protocol wrappers in `platform`.

| Module | Platform | Role & Dependencies |
|---|---|---|
| `modules/notifications/01-c-core` | JVM + JS | Pure domain & ports (`modules/shared` only — zero templates, zero provider SDKs): `NotificationChannel`, `RecipientAddress`, `NotificationContent`, `RenderedMessage`, outbox `NotificationService`, `RetryPolicy`, `NotificationDispatcher`, `NotificationRenderer` & `NotificationSender` ports (+ `LoggingNotificationSender`). |
| `modules/notifications/02-o-templates` | JVM + JS | Outbound `NotificationRenderer` adapter: EN/CS `EmailNotificationRenderer`, compile-checked `EmailTemplates` (plain text + inline-styled HTML), and `BrandingSettings` (`shopName`, `storefrontUrl`). |
| `modules/notifications/02-i-events` | JVM + JS | Inbound `EventBus` ACL (`CustomerNotificationHandler` + `CustomerNotificationPolicy`): subscribes to `ordering` and `artwork` domain events and enqueues notifications via `NotificationService`. |
| `modules/notifications/02-o-db` | JVM | PostgreSQL outbox (`V1__notifications.sql`: `notifications.notifications` with channel, address, JSONB `payload`, and partial due-queue index) & `PostgresNotificationRepository`. |
| `modules/notifications/02-o-memory` | JVM + JS | In-memory (`AtomicRef`) outbox + `NotificationsMemory` constructors; reference adapter for `NotificationRepositoryContractSpec`. |
| `modules/notifications/02-o-email` | JVM | Thin `EmailNotificationSender` translating `OutboundNotification` onto `platform`'s `MailClient` (`mpbuilder.platform.mail`) and mapping `MailError` → `DeliveryError`. Zero Jakarta/Angus Mail imports in this module. |

---

## Channel-Agnostic Core & Outbox

- **Multi-channel model (`NotificationsApi.scala`)**:
  - `NotificationChannel` (`Email | Sms | WhatsApp`) and `RecipientAddress` (`Email(EmailAddress) | Sms(phone) | WhatsApp(phone)`).
  - `NotificationContent` captures typed, channel-agnostic domain facts (`OrderReceived`, `PaymentReceived`, `OrderAccepted`, `OrderOnHold`, `OrderResumed`, `ReadyForPickup`, `OrderDispatched`, `OrderCancelled`, `ArtworkChangesRequested`, `ArtworkRejected`, `LoginOtp`).
  - `NotificationRenderer` (composed via `NotificationRenderer.byChannel`) renders content into a channel-specific `RenderedMessage` (`Email(subject, text, html)` | `Sms(text)` | `WhatsApp(templateName, languageCode, parameters)`) frozen at enqueue time.
  - `NotificationSender` (composed via `NotificationSender.byChannel`) delivers `OutboundNotification`s; `NotificationSender.logging` (`LoggingNotificationSender`) provides a zero-dependency dev/demo fallback.
- **Outbox & retries (`NotificationsCore.scala`)**:
  - `NotificationService.enqueue(NotifyCmd)` renders the message and inserts it as `DeliveryStatus.Pending` using a deterministic `NotificationId` (e.g. `order/<orderId>/<eventKey>/email`) so duplicate event handling is idempotent.
  - `NotificationService.dispatchDue` (driven by `NotificationDispatcher`) sends due `Pending` rows and records `Sent`, schedules a retry with `RetryPolicy.default` (6 attempts: 1m, 5m, 15m, 1h, 4h), or marks `Failed` immediately on `DeliveryError(permanent = true)` or exhausted attempts.
  - The outbox table doubles as the per-order delivery log (`listForOrder`, `listRecent`).
  - Note: `LoginOtp` is delivered directly via `NotificationOtpDelivery` (wired in `apps/runtime/wiring`) and is not persisted in the outbox.

---

## `EventBus` ACL (`02-i-events`)

`CustomerNotificationHandler` is the only component that depends on both `notifications` and the publishing contexts (`ordering`, `artwork`):

- Registers a typed push handler on `EventBus` for `OrderPlaced | OrderStatusChanged | OrderPaymentStatusChanged | ArtworkChangesRequested | ArtworkRejected`.
- Domain events remain thin (IDs + state transition). The handler queries `OrderService` and `CheckoutOptionsService` for customer contact/language, line items, pickup/courier details, and bank transfer info, then calls `NotificationService.enqueue`.
- Registered once in `AppAssembly` (`apps/runtime/wiring`) with `DispatchMode`:
  - `DispatchMode.Inline` — dispatches immediately after enqueue (in-memory runtimes, tests, static browser demo).
  - `DispatchMode.Background` — leaves delivery to the server's background `NotificationDispatcher` fiber (`PostgresRuntime`).

---

## Local Dev Mail Setup

Mail transport is implemented in `platform/src/main/scala/mpbuilder/platform/mail/` (`MailClient`, `SmtpClient` / `SmtpConfig`, `FileDropMailClient`) and selected via `MAIL` in `apps/server/prod`'s `ConfigReaders`:

| `MAIL` value | Adapter / Client | Behavior |
|---|---|---|
| `log` (default) | `LoggingNotificationSender` | Logs every rendered notification at `WARN` level. |
| `file` | `EmailNotificationSender` → `FileDropMailClient` | Writes each e-mail as `.eml` + `.html` files into a local directory (default `tmp/mail/`) to inspect in a browser or mail client. |
| `smtp` | `EmailNotificationSender` → `SmtpClient` | Sends over SMTP (STARTTLS/TLS, optional auth). |

To test real SMTP delivery locally with **Mailpit**:

```bash
docker compose up -d mailpit
# Web UI: http://localhost:8025 (SMTP on localhost:1025)
MAIL=smtp SMTP_HOST=localhost SMTP_PORT=1025 ./mill apps.server.dev.run
```

---

## Key Paths

- Core API & ports: `modules/notifications/01-c-core/src/main/scala/mpbuilder/notifications/NotificationsApi.scala`
- Outbox service, retry policy & dispatcher: `modules/notifications/01-c-core/src/main/scala/mpbuilder/notifications/core/NotificationsCore.scala`
- EN/CS e-mail templates: `modules/notifications/02-o-templates/src/main/scala/mpbuilder/notifications/templates/EmailNotificationRenderer.scala`
- EventBus ACL: `modules/notifications/02-i-events/src/main/scala/mpbuilder/notifications/events/CustomerNotificationHandler.scala`
- PostgreSQL adapter & schema: `modules/notifications/02-o-db/src/main/scala/mpbuilder/notifications/db/PostgresNotificationRepository.scala`, `modules/notifications/02-o-db/src/main/resources/db/migration/notifications/V1__notifications.sql`
- E-mail delivery adapter: `modules/notifications/02-o-email/src/main/scala/mpbuilder/notifications/email/EmailNotificationSender.scala`
- Platform mail clients: `platform/src/main/scala/mpbuilder/platform/mail/`

---

## Testing

```bash
# Core outbox, retry & dispatcher specs
./mill 'modules.notifications.01-c-core.jvm.test'

# EN/CS template rendering & parity specs
./mill 'modules.notifications.02-o-templates.jvm.test'

# Thin EmailNotificationSender adapter specs
./mill 'modules.notifications.02-o-email.test'

# In-memory vs PostgreSQL outbox contract tests (requires Docker/Podman or TEST_DATABASE_URL)
./mill 'modules.notifications.02-o-db.test'
```
